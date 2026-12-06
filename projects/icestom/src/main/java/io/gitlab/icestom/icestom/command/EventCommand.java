package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.*;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.IceStomEvent;
import io.gitlab.icestom.icestom.event.Result;
import io.gitlab.icestom.icestom.event.lua.LuaEvent;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.stages.race.RaceStage;
import io.gitlab.icestom.icestom.util.UsernameCache;
import net.hollowcube.luau.compiler.LuauCompileException;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.translation.Argument;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class EventCommand extends Command {

    private static final Logger log = LoggerFactory.getLogger(EventCommand.class);

    public EventCommand() {
        super("event");

        addSubcommand(new EventRunCommand());
        addSubcommand(new EventStageCommand());
        addSubcommand(new EventGridCommand());
        addSubcommand(new EventSignCommand("sign", false));
        addSubcommand(new EventSignCommand("reserve", true));
        addSubcommand(new EventSignupsCommand());
        addSubcommand(new EventQuitCommand());
        addSubcommand(new EventGhostCommand("ghost", true));
        addSubcommand(new EventGhostCommand("unghost", false));
        addSubcommand(new EventDisqualifyCommand());
    }

    public static class EventRunCommand extends Command {
        public EventRunCommand() {
            super("run");

            setCondition(Permissions.require(Permissions.EVENT_RUN));

            var fileArgument = ArgumentType.String("file")
                    .setSuggestionCallback(EventCommand::suggestDefinitions);

            addSyntax((sender, context) -> {
                String filename = context.get(fileArgument);

                long compileStart = System.currentTimeMillis();

                CompletableFuture.supplyAsync(() -> {
                    try {
                        LuaEvent<EventParticipant> event = IceStom.getInstance().getEventManager().loadLuauEvent(filename);

                        if (event == null) {
                            sender.sendMessage(Component.translatable("command.event.run.failed_to_find_event",
                                    Argument.component("filename", Component.text(filename))
                            ));
                        }

                        return event;
                    } catch (LuauCompileException e) {
                        sender.sendMessage(Component.translatable("command.event.run.failed_to_compile_file",
                                Argument.component("filename", Component.text(filename))
                        ));
                        log.error("Failed to compile {}", filename, e);
                        return null;
                    } catch (Exception e) {
                        sender.sendMessage(Component.translatable("command.event.run.failed_to_load_file",
                                Argument.component("filename", Component.text(filename))
                        ));
                        log.error("Failed to load {}", filename, e);
                        return null;
                    }
                }).thenAccept(event -> {
                    if (event == null) return;

                    sender.sendMessage(Component.translatable("command.event.run.compiled_in",
                            Argument.component("filename", Component.text(filename)),
                            Argument.component("time", Component.text(System.currentTimeMillis() - compileStart))
                    ));

                    List<Result<EventParticipant>> results = new ArrayList<>();

                    List<Player> signedUp = IceStom.getInstance().getEventManager().getSignedUpPlayers(filename);
                    Collection<Player> players = signedUp.isEmpty() ? IceStom.getInstance().getSpawnInstance().getPlayers() : signedUp;

                    for (Player player : players) {
                        if (player instanceof EventParticipant participant) {
                            results.add(new Result<>(participant));
                        }
                    }

                    event.begin(results).whenComplete((results1, throwable) -> {
                        if (throwable != null) {
                            Throwable cause = throwable;

                            throwable.printStackTrace();

                            if (cause instanceof CompletionException && cause.getCause() != null) {
                                cause = cause.getCause();
                            }

                            log.error(
                                    "Event {} failed",
                                    event.getClass().getName(),
                                    cause
                            );

                            sender.sendMessage(
                                    Component.translatable("command.event.run.exception")
                            );
                        }
                    }).thenRun(event::cleanup);
                });
            }, fileArgument);
        }
    }

    static void suggestDefinitions(CommandSender commandSender, CommandContext commandContext, Suggestion suggestion) {
        String rawInput = suggestion.getInput();
        int start = Math.min(suggestion.getStart(), rawInput.length());
        int end = Math.min(start + suggestion.getLength(), rawInput.length());
        String input = rawInput.substring(start, end).toLowerCase();

        IceStom.getInstance().getEventManager().getEventDefinitions()
                .stream()
                .filter(event -> input.isBlank() || event.toLowerCase().startsWith(input))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .limit(20)
                .forEach(track -> suggestion.addEntry(new SuggestionEntry(track)));
    }

    /**
     * /event stage <event>                           -> lists loaded stages for the active event
     * /event stage <event> <stage>                   -> reports state + transitions for the specified stage
     * /event stage <event> <stage> <transition>       -> runs the specified state transition on the stage
     */
    public static class EventStageCommand extends Command {

        private final net.minestom.server.command.builder.arguments.Argument<String> eventArgument;
        private final net.minestom.server.command.builder.arguments.Argument<String> stageArgument;

        public EventStageCommand() {
            super("stage");

            setCondition(Permissions.require(Permissions.EVENT_STAGE));

            eventArgument = ArgumentType.String("event")
                    .setSuggestionCallback(EventCommand::suggestActiveEvents);

            stageArgument = ArgumentType.String("stage_name")
                    .setSuggestionCallback(EventCommand::suggestLoadedStages);

            var transitionArgument = ArgumentType.String("transition")
                    .setSuggestionCallback(this::suggestTransitions);

            // 1. /event stage <event> -> list all loaded stages
            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context.get(eventArgument));
                if (event == null) return;

                List<EventStage> stages = event.getLoadedStages();
                if (stages.isEmpty()) {
                    sender.sendMessage(Component.translatable("command.event.stage.no_loaded_stages",
                            Argument.component("event", Component.text(event.getId().toString()))
                    ));
                    return;
                }

                String stageList = stages.stream()
                        .map(EventStage::getStageName)
                        .collect(Collectors.joining(", "));

                sender.sendMessage(Component.translatable("command.event.stage.list_stages",
                        Argument.component("event", Component.text(event.getId().toString())),
                        Argument.component("stages", Component.text(stageList))
                ));
            }, eventArgument);

            // 2. /event stage <event> <stage> -> inspect stage state + legal transitions
            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context.get(eventArgument));
                if (event == null) return;

                String stageName = context.get(stageArgument);
                EventStage stage = getStage(sender, event, stageName);
                if (stage == null) return;

                if (!(stage instanceof Stateful<?> stateful)) {
                    sender.sendMessage(Component.translatable("command.event.stage.not_stateful",
                            Argument.component("stage", Component.text(stageName))
                    ));
                    return;
                }

                Object currentState = stateful.getState();
                String transitions = stateful.getStageChanges().stream()
                        .filter(change -> change.before() == currentState)
                        .map(Stateful.StateChange::name)
                        .collect(Collectors.joining(", "));

                sender.sendMessage(Component.translatable("command.event.stage.info",
                        Argument.component("event", Component.text(event.getId().toString())),
                        Argument.component("stage", Component.text(stageName)),
                        Argument.component("state", Component.text(currentState.toString())),
                        Argument.component("transitions", Component.text(transitions.isEmpty() ? "none" : transitions))
                ));
            }, eventArgument, stageArgument);

            // 3. /event stage <event> <stage> <transition> -> execute a state change on the stage
            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context.get(eventArgument));
                if (event == null) return;

                String stageName = context.get(stageArgument);
                EventStage stage = getStage(sender, event, stageName);
                if (stage == null) return;

                if (!(stage instanceof Stateful<?> stateful)) {
                    sender.sendMessage(Component.translatable("command.event.stage.not_stateful",
                            Argument.component("stage", Component.text(stageName))
                    ));
                    return;
                }

                String transitionName = context.get(transitionArgument);
                Object currentState = stateful.getState();

                Stateful.StateChange<?> matchingChange = stateful.getStageChanges().stream()
                        .filter(change -> change.before() == currentState && change.name().equals(transitionName))
                        .findFirst()
                        .orElse(null);

                if (matchingChange == null) {
                    sender.sendMessage(Component.translatable("command.event.stage.invalid_transition",
                            Argument.component("stage", Component.text(stageName)),
                            Argument.component("transition", Component.text(transitionName))
                    ));
                    return;
                }

                matchingChange.run().run();

                sender.sendMessage(Component.translatable("command.event.stage.transitioned",
                        Argument.component("stage", Component.text(stageName)),
                        Argument.component("transition", Component.text(transitionName))
                ));
            }, eventArgument, stageArgument, transitionArgument);
        }

        private void suggestTransitions(CommandSender sender, CommandContext context, Suggestion suggestion) {
            String eventIdStr = context.get(eventArgument);
            String stageName = context.get(stageArgument);

            UUID uuid;
            try {
                uuid = UUID.fromString(eventIdStr);
            } catch (IllegalArgumentException e) {
                return;
            }

            IceStomEvent<EventParticipant> event = IceStom.getInstance().getEventManager().getActiveEvents().stream()
                    .filter(e -> e.getId().equals(uuid))
                    .findFirst()
                    .orElse(null);

            if (event == null) return;

            EventStage stage = event.getLoadedStages().stream()
                    .filter(s -> s.getStageName().equalsIgnoreCase(stageName))
                    .findFirst()
                    .orElse(null);

            if (!(stage instanceof Stateful<?> stateful)) return;

            String rawInput = suggestion.getInput();
            int start = Math.min(suggestion.getStart(), rawInput.length());
            int end = Math.min(start + suggestion.getLength(), rawInput.length());
            String input = rawInput.substring(start, end).toLowerCase();

            Object currentState = stateful.getState();
            stateful.getStageChanges().stream()
                    .filter(change -> change.before() == currentState)
                    .filter(change -> input.isBlank() || change.name().toLowerCase().startsWith(input))
                    .forEach(change -> suggestion.addEntry(new SuggestionEntry(
                            change.name(),
                            Component.text(change.before() + " -> " + change.after())
                    )));
        }
    }

    static IceStomEvent<EventParticipant> getEvent(CommandSender sender, String eventIdStr) {
        UUID uuid;
        try {
            uuid = UUID.fromString(eventIdStr);
        } catch (IllegalArgumentException e) {
            sender.sendMessage(Component.translatable("command.event.state.not_found",
                    Argument.component("event", Component.text(eventIdStr))
            ));
            return null;
        }

        IceStomEvent<EventParticipant> event = IceStom.getInstance().getEventManager().getActiveEvents().stream()
                .filter(e -> e.getId().equals(uuid))
                .findFirst()
                .orElse(null);

        if (event == null) {
            sender.sendMessage(Component.translatable("command.event.state.not_found",
                    Argument.component("event", Component.text(eventIdStr))
            ));
        }

        return event;
    }

    static EventStage getStage(CommandSender sender, IceStomEvent<EventParticipant> event, String stageName) {
        EventStage stage = event.getLoadedStages().stream()
                .filter(s -> s.getStageName().equalsIgnoreCase(stageName))
                .findFirst()
                .orElse(null);

        if (stage == null) {
            sender.sendMessage(Component.translatable("command.event.stage.not_found",
                    Argument.component("stage", Component.text(stageName))
            ));
        }

        return stage;
    }

    static void suggestActiveEvents(CommandSender sender, CommandContext context, Suggestion suggestion) {
        String rawInput = suggestion.getInput();
        int start = Math.min(suggestion.getStart(), rawInput.length());
        int end = Math.min(start + suggestion.getLength(), rawInput.length());
        String input = rawInput.substring(start, end).toLowerCase();

        IceStom.getInstance().getEventManager().getActiveEvents().stream()
                .filter(event -> input.isBlank() || event.getId().toString().toLowerCase().startsWith(input))
                .sorted((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getId().toString(), b.getId().toString()))
                .limit(20)
                .forEach(event -> suggestion.addEntry(new SuggestionEntry(event.getId().toString())));
    }

    static void suggestLoadedStages(CommandSender sender, CommandContext context, Suggestion suggestion) {
        String eventIdStr = context.get("event");
        UUID uuid;
        try {
            uuid = UUID.fromString(eventIdStr);
        } catch (IllegalArgumentException e) {
            return;
        }

        IceStomEvent<EventParticipant> event = IceStom.getInstance().getEventManager().getActiveEvents().stream()
                .filter(e -> e.getId().equals(uuid))
                .findFirst()
                .orElse(null);

        if (event == null) return;

        String rawInput = suggestion.getInput();
        int start = Math.min(suggestion.getStart(), rawInput.length());
        int end = Math.min(start + suggestion.getLength(), rawInput.length());
        String input = rawInput.substring(start, end).toLowerCase();

        event.getLoadedStages().stream()
                .filter(stage -> input.isBlank() || stage.getStageName().toLowerCase().startsWith(input))
                .forEach(stage -> {
                    String stateInfo = (stage instanceof Stateful<?> stateful)
                            ? stateful.getState().toString()
                            : "not stateful";

                    suggestion.addEntry(new SuggestionEntry(
                            stage.getStageName(),
                            Component.text("State: " + stateInfo)
                    ));
                });
    }

    public static class EventGridCommand extends Command {
        public EventGridCommand() {
            super("grid");

            setCondition(Permissions.require(Permissions.EVENT_GRID));

            var eventArgument = ArgumentType.String("event")
                    .setSuggestionCallback(EventCommand::suggestActiveEvents);
            var stageArgument = ArgumentType.String("stage_name")
                    .setSuggestionCallback(EventCommand::suggestLoadedStages);

            var percentArgument = ArgumentType.Integer("percent").between(1, 100).setDefaultValue(100);
            var orderArgument = ArgumentType.Word("order").from(Seeding.TIME_TRIAL, Seeding.RANDOM);
            var playerArgument = ArgumentType.Word("player");
            var positionArgument = ArgumentType.Integer("position").min(1);

            addSyntax((sender, context) -> editGrid(sender, context, "reversed",
                    race -> race.reverseGrid(context.get(percentArgument))
            ), eventArgument, stageArgument, ArgumentType.Literal("reverse"), percentArgument);

            addSyntax((sender, context) -> editGrid(sender, context, "sorted",
                    race -> race.sortGrid(context.get(orderArgument))
            ), eventArgument, stageArgument, ArgumentType.Literal("sort"), orderArgument);

            addSyntax((sender, context) -> {
                Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(context.get(playerArgument));

                editGrid(sender, context, "moved", race -> {
                    EventParticipant participant = target == null ? null : race.getParticipants().getParticipantFromPlayer(target.getUuid());

                    return participant != null && race.moveOnGrid(participant.getUuid(), context.get(positionArgument));
                });
            }, eventArgument, stageArgument, ArgumentType.Literal("move"), playerArgument, positionArgument);
        }

        private static void editGrid(CommandSender sender, CommandContext context, String done, Predicate<RaceStage> edit) {
            IceStomEvent<EventParticipant> event = getEvent(sender, context.get("event"));
            if (event == null) return;

            String stageName = context.get("stage_name");
            EventStage stage = getStage(sender, event, stageName);
            if (stage == null) return;

            String key;

            if (!(stage instanceof RaceStage race)) key = "not_race";
            else if (!race.isGridEditable()) key = "locked";
            else key = edit.test(race) ? done : "invalid_move";

            sender.sendMessage(Component.translatable("command.event.grid." + key,
                    Argument.component("stage", Component.text(stageName))
            ));
        }
    }

    public static class EventSignCommand extends Command {
        public EventSignCommand(String name, boolean reserve) {
            super(name);

            var definitionArgument = ArgumentType.String("definition")
                    .setSuggestionCallback(EventCommand::suggestDefinitions);
            var playerArgument = ArgumentType.Word("player");

            addSyntax((sender, context) -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.translatable("command.event.players_only"));
                    return;
                }

                sign(sender, context.get(definitionArgument), player, reserve, false);
            }, definitionArgument);

            addSyntax((sender, context) -> {
                if (!Permissions.has(sender, Permissions.EVENT_SIGNUPS)) {
                    sender.sendMessage(Component.translatable("command.event.not_allowed"));
                    return;
                }

                Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(context.get(playerArgument));

                if (target == null) {
                    sender.sendMessage(Component.translatable("command.event.player_not_found",
                            Argument.component("player", Component.text(context.get(playerArgument)))
                    ));
                    return;
                }

                sign(sender, context.get(definitionArgument), target, reserve, true);
            }, definitionArgument, playerArgument);
        }

        private static void sign(CommandSender sender, String definition, Player player, boolean reserve, boolean forSomeoneElse) {
            EventManager events = IceStom.getInstance().getEventManager();

            if (!events.definitionExists(definition)) {
                sender.sendMessage(Component.translatable("command.event.no_definition",
                        Argument.component("definition", Component.text(definition))
                ));
                return;
            }

            boolean staff = Permissions.has(sender, Permissions.EVENT_SIGNUPS);

            Signups.Outcome outcome = events.editSignups(definition, sheet -> reserve
                    ? sheet.toggleReserve(player.getUuid(), forSomeoneElse)
                    : sheet.toggleDriver(player.getUuid(), staff));

            sender.sendMessage(Component.translatable("command.event.sign." + outcome.name().toLowerCase(Locale.ROOT),
                    Argument.component("player", Component.text(player.getUsername())),
                    Argument.component("definition", Component.text(definition))
            ));
        }
    }

    public static class EventSignupsCommand extends Command {

        private record Listing(boolean open, List<UUID> drivers, List<UUID> reserves) {}

        public EventSignupsCommand() {
            super("signups");

            var definitionArgument = ArgumentType.String("definition")
                    .setSuggestionCallback(EventCommand::suggestDefinitions);
            var actionArgument = ArgumentType.Word("action").from("open", "close", "clear");

            addSyntax((sender, context) -> {
                String definition = context.get(definitionArgument);
                if (!exists(sender, definition)) return;

                Listing listing = IceStom.getInstance().getEventManager().readSignups(all -> {
                    Signups sheet = all.getOrDefault(definition, new Signups());
                    return new Listing(sheet.isOpen(), sheet.getDrivers(), sheet.getReserves());
                });

                names(listing.drivers()).thenAcceptBoth(names(listing.reserves()), (driverNames, reserveNames) -> {
                    sender.sendMessage(Component.translatable("command.event.signups.header",
                            Argument.component("definition", Component.text(definition)),
                            Argument.component("state", Component.translatable(
                                    listing.open() ? "command.event.signups.state_open" : "command.event.signups.state_closed"))
                    ));
                    sender.sendMessage(Component.translatable("command.event.signups.drivers",
                            Argument.component("count", Component.text(listing.drivers().size())),
                            Argument.component("players", Component.text(driverNames))
                    ));
                    sender.sendMessage(Component.translatable("command.event.signups.reserves",
                            Argument.component("count", Component.text(listing.reserves().size())),
                            Argument.component("players", Component.text(reserveNames))
                    ));
                });
            }, definitionArgument);

            addSyntax((sender, context) -> {
                if (!Permissions.has(sender, Permissions.EVENT_SIGNUPS)) {
                    sender.sendMessage(Component.translatable("command.event.not_allowed"));
                    return;
                }

                String definition = context.get(definitionArgument);
                if (!exists(sender, definition)) return;

                String action = context.get(actionArgument);

                IceStom.getInstance().getEventManager().editSignups(definition, sheet -> {
                    switch (action) {
                        case "open" -> sheet.setOpen(true);
                        case "close" -> sheet.setOpen(false);
                        default -> sheet.clear();
                    }
                    return null;
                });

                sender.sendMessage(Component.translatable("command.event.signups." + action,
                        Argument.component("definition", Component.text(definition))
                ));
            }, definitionArgument, actionArgument);
        }

        private static boolean exists(CommandSender sender, String definition) {
            if (IceStom.getInstance().getEventManager().definitionExists(definition)) return true;

            sender.sendMessage(Component.translatable("command.event.no_definition",
                    Argument.component("definition", Component.text(definition))
            ));
            return false;
        }

        private static CompletableFuture<String> names(List<UUID> players) {
            if (players.isEmpty()) return CompletableFuture.completedFuture("-");

            List<CompletableFuture<String>> names = players.stream()
                    .map(uuid -> UsernameCache.getUsername(uuid).thenApply(name -> name == null ? uuid.toString() : name))
                    .toList();

            return CompletableFuture.allOf(names.toArray(CompletableFuture[]::new))
                    .thenApply(_ -> names.stream().map(CompletableFuture::join).collect(Collectors.joining(", ")));
        }
    }

    public static class EventGhostCommand extends Command {
        public EventGhostCommand(String name, boolean ghost) {
            super(name);

            setCondition(Permissions.require(Permissions.EVENT_GHOST));

            var playerArgument = ArgumentType.Word("player");

            addSyntax((sender, context) -> {
                String playerName = context.get(playerArgument);
                Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(playerName);

                EventParticipant participant = target != null && target.getInstance() instanceof RaceStage race
                        ? race.getParticipants().getParticipantFromActivePlayer(target)
                        : null;

                if (participant == null) {
                    sender.sendMessage(Component.translatable("command.event.ghost.not_racing",
                            Argument.component("player", Component.text(playerName))
                    ));
                    return;
                }

                ((RaceStage) target.getInstance()).setGhosted(participant.getUuid(), ghost);

                sender.sendMessage(Component.translatable(ghost ? "command.event.ghost.ghosted" : "command.event.ghost.unghosted",
                        Argument.component("player", Component.text(target.getUsername()))
                ));

                if (target != sender) {
                    target.sendMessage(Component.translatable(ghost ? "command.event.ghost.you_are_ghosted" : "command.event.ghost.you_are_unghosted"));
                }
            }, playerArgument);
        }
    }

    public static class EventDisqualifyCommand extends Command {
        public EventDisqualifyCommand() {
            super("disqualify", "dsq");

            setCondition(Permissions.require(Permissions.EVENT_DISQUALIFY));

            var playerArgument = ArgumentType.Word("player");

            addSyntax((sender, context) -> {
                String playerName = context.get(playerArgument);

                for (IceStomEvent<EventParticipant> event : IceStom.getInstance().getEventManager().getActiveEvents()) {
                    for (EventStage stage : event.getLoadedStages()) {
                        if (!(stage instanceof RaceStage race)) continue;

                        for (EventParticipant participant : race.getParticipants().getParticipants()) {
                            Player player = participant.getCurrentPlayer();

                            if (!player.getUsername().equalsIgnoreCase(playerName) || !race.disqualify(participant.getUuid())) continue;

                            sender.sendMessage(Component.translatable("command.event.disqualify.disqualified",
                                    Argument.component("player", Component.text(player.getUsername()))
                            ));

                            if (player != sender && player.isOnline()) {
                                player.sendMessage(Component.translatable("command.event.disqualify.you_are_disqualified"));
                            }
                            return;
                        }
                    }
                }

                sender.sendMessage(Component.translatable("command.event.disqualify.not_racing",
                        Argument.component("player", Component.text(playerName))
                ));
            }, playerArgument);
        }
    }

    public static class EventQuitCommand extends Command {
        public EventQuitCommand() {
            super("quit");

            setDefaultExecutor((sender, _) -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.translatable("command.event.players_only"));
                    return;
                }

                String stageName = player.getInstance() instanceof EventStage stage ? stage.getStageName() : "";

                if (!IceStom.getInstance().getEventManager().quit(player)) {
                    sender.sendMessage(Component.translatable("command.event.quit.not_in_stage"));
                    return;
                }

                sender.sendMessage(Component.translatable("command.event.quit.left",
                        Argument.component("stage", Component.text(stageName))
                ));
            });
        }
    }
}
