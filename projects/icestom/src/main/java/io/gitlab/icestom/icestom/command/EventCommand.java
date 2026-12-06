package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.*;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.IceStomEvent;
import io.gitlab.icestom.icestom.event.Result;
import io.gitlab.icestom.icestom.event.lua.LuaEvent;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.stages.qualifying.QualifyingStage;
import io.gitlab.icestom.icestom.stages.race.RaceStage;
import io.gitlab.icestom.icestom.timetrial.lap.TimeTrialResult;
import io.gitlab.icestom.icestom.util.TextFormatter;
import io.gitlab.icestom.icestom.util.UsernameCache;
import net.hollowcube.luau.compiler.LuauCompileException;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.translation.Argument;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.CommandContext;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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
        addSubcommand(new EventAddCommand());
        addSubcommand(new EventAddAllCommand());
        addSubcommand(new EventRemoveCommand());
        addSubcommand(new EventRemoveOfflineCommand());
        addSubcommand(new EventBroadcastCommand());
        addSubcommand(new EventReadyCheckCommand());
        addSubcommand(new EventSpectateCommand());
        addSubcommand(new EventCountdownCommand());
        addSubcommand(new EventResultsCommand());
    }

    public static class EventRunCommand extends Command {
        public EventRunCommand() {
            super("run");

            setCondition(Permissions.require(Permissions.EVENT_RUN));

            var fileArgument = ArgumentType.String("file")
                    .setSuggestionCallback(EventCommand::suggestDefinitions);
            var entrantsArgument = ArgumentType.Word("entrants").from("auto", "signed", "reserves", "all", "online").setDefaultValue("auto");
            var orderArgument = ArgumentType.Word("order").from("signup", Seeding.RANDOM, Seeding.TIME_TRIAL).setDefaultValue("signup");

            addSyntax((sender, context) -> {
                String filename = context.get(fileArgument);
                String entrants = context.get(entrantsArgument);
                String order = context.get(orderArgument);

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

                    List<Player> players = entrants(filename, entrants);

                    if (!order.equals("signup")) {
                        String track = IceStom.getInstance().getEventManager().getTrack(filename);
                        players = Seeding.seed(players, Player::getUuid, order, track == null ? "" : track);
                    }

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
            }, fileArgument, entrantsArgument, orderArgument);
        }

        private static List<Player> entrants(String definition, String entrants) {
            EventManager events = IceStom.getInstance().getEventManager();
            List<Player> online = List.copyOf(IceStom.getInstance().getSpawnInstance().getPlayers());

            return switch (entrants) {
                case "signed" -> events.getSignedUpPlayers(definition, true, false);
                case "reserves" -> events.getSignedUpPlayers(definition, false, true);
                case "all" -> events.getSignedUpPlayers(definition, true, true);
                case "online" -> online;
                default -> {
                    List<Player> signedUp = events.getSignedUpPlayers(definition, true, true);
                    yield signedUp.isEmpty() ? online : signedUp;
                }
            };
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

            if (outcome != Signups.Outcome.SIGNED && outcome != Signups.Outcome.RESERVED) return;

            Component notice = Component.translatable(outcome == Signups.Outcome.SIGNED ? "event.broadcast.player_signed" : "event.broadcast.player_reserved",
                    Argument.component("player", Component.text(player.getUsername())),
                    Argument.component("definition", Component.text(definition))
            );

            for (Player online : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                if (Permissions.has(online, Permissions.EVENT_SIGNUPS)) online.sendMessage(notice);
            }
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

                @Nullable String track = IceStom.getInstance().getEventManager().getTrack(definition);
                List<UUID> drivers = track == null ? listing.drivers() : Seeding.seed(listing.drivers(), uuid -> uuid, Seeding.TIME_TRIAL, track);
                List<UUID> reserves = track == null ? listing.reserves() : Seeding.seed(listing.reserves(), uuid -> uuid, Seeding.TIME_TRIAL, track);

                names(drivers).thenAcceptBoth(names(reserves), (driverNames, reserveNames) -> {
                    sender.sendMessage(Component.translatable("command.event.signups.header",
                            Argument.component("definition", Component.text(definition)),
                            Argument.component("state", Component.translatable(
                                    listing.open() ? "command.event.signups.state_open" : "command.event.signups.state_closed"))
                    ));
                    section(sender, "drivers", drivers, driverNames, track);
                    section(sender, "reserves", reserves, reserveNames, track);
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

        private static void section(CommandSender sender, String key, List<UUID> players, List<String> names, @Nullable String track) {
            sender.sendMessage(Component.translatable("command.event.signups." + key,
                    Argument.component("count", Component.text(players.size()))
            ));

            for (int i = 0; i < players.size(); i++) {
                Component time = Component.empty();

                if (track != null) {
                    @Nullable TimeTrialResult best = IceStom.getInstance().getTimetrialDatabase().getBestAttempt(players.get(i), track);
                    time = Component.text(" - ").append(best == null ? Component.text("(-)") : TextFormatter.getTime(best.getTime()));
                }

                sender.sendMessage(Component.translatable("command.event.signups.entry",
                        Argument.component("position", Component.text(i + 1)),
                        Argument.component("player", Component.text(names.get(i))),
                        Argument.component("time", time)
                ));
            }
        }

        private static CompletableFuture<List<String>> names(List<UUID> players) {
            List<CompletableFuture<String>> names = players.stream()
                    .map(uuid -> UsernameCache.getUsername(uuid).thenApply(name -> name == null ? uuid.toString() : name))
                    .toList();

            return CompletableFuture.allOf(names.toArray(CompletableFuture[]::new))
                    .thenApply(_ -> names.stream().map(CompletableFuture::join).toList());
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

    private static @Nullable EventStage stage(CommandSender sender, CommandContext context) {
        IceStomEvent<EventParticipant> event = getEvent(sender, context.get("event"));

        return event == null ? null : getStage(sender, event, context.get("stage_name"));
    }

    private static Component stageName(CommandContext context) {
        return Component.text(context.<String>get("stage_name"));
    }

    private static List<EventParticipant> participants(EventStage stage) {
        return stage instanceof ParticipantStoreHolder holder ? List.copyOf(holder.getParticipants().getParticipants()) : List.of();
    }

    private static boolean hasStarted(EventStage stage) {
        return switch (stage) {
            case RaceStage race -> !race.isGridEditable();
            case QualifyingStage qualifying -> qualifying.getState() != QualifyingStage.QualifyingState.WAITING;
            default -> false;
        };
    }

    public static class EventAddCommand extends Command {
        public EventAddCommand() {
            super("add");

            setCondition(Permissions.require(Permissions.EVENT_ROSTER));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestActiveEvents);
            var stageArgument = ArgumentType.String("stage_name").setSuggestionCallback(EventCommand::suggestLoadedStages);
            var playerArgument = ArgumentType.Word("player");

            addSyntax((sender, context) -> {
                EventStage stage = stage(sender, context);
                if (stage == null) return;

                Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(context.get(playerArgument));

                if (target == null) {
                    sender.sendMessage(Component.translatable("command.event.player_not_found",
                            Argument.component("player", Component.text(context.get(playerArgument)))
                    ));
                    return;
                }

                boolean added = IceStom.getInstance().getEventManager().joinLate(stage, target);

                sender.sendMessage(Component.translatable(added ? "command.event.add.added" : "command.event.add.failed",
                        Argument.component("player", Component.text(target.getUsername())),
                        Argument.component("stage", stageName(context))
                ));
            }, eventArgument, stageArgument, playerArgument);
        }
    }

    public static class EventAddAllCommand extends Command {
        public EventAddAllCommand() {
            super("addall");

            setCondition(Permissions.require(Permissions.EVENT_ROSTER));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestActiveEvents);
            var stageArgument = ArgumentType.String("stage_name").setSuggestionCallback(EventCommand::suggestLoadedStages);

            addSyntax((sender, context) -> {
                EventStage stage = stage(sender, context);
                if (stage == null) return;

                EventManager events = IceStom.getInstance().getEventManager();

                long added = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                        .filter(player -> events.joinLate(stage, player))
                        .count();

                sender.sendMessage(Component.translatable("command.event.add.added_all",
                        Argument.component("count", Component.text(added)),
                        Argument.component("stage", stageName(context))
                ));
            }, eventArgument, stageArgument);
        }
    }

    public static class EventRemoveCommand extends Command {
        public EventRemoveCommand() {
            super("remove");

            setCondition(Permissions.require(Permissions.EVENT_ROSTER));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestActiveEvents);
            var stageArgument = ArgumentType.String("stage_name").setSuggestionCallback(EventCommand::suggestLoadedStages);
            var playerArgument = ArgumentType.Word("player");

            addSyntax((sender, context) -> {
                EventStage stage = stage(sender, context);
                if (stage == null) return;

                String playerName = context.get(playerArgument);

                @Nullable Player target = participants(stage).stream()
                        .map(EventParticipant::getCurrentPlayer)
                        .filter(player -> player.getUsername().equalsIgnoreCase(playerName))
                        .findFirst().orElse(null);

                boolean removed = target != null && IceStom.getInstance().getEventManager().remove(stage, target);

                sender.sendMessage(Component.translatable(removed ? "command.event.remove.removed" : "command.event.remove.failed",
                        Argument.component("player", Component.text(target != null ? target.getUsername() : playerName)),
                        Argument.component("stage", stageName(context))
                ));
            }, eventArgument, stageArgument, playerArgument);
        }
    }

    public static class EventRemoveOfflineCommand extends Command {
        public EventRemoveOfflineCommand() {
            super("removeoffline");

            setCondition(Permissions.require(Permissions.EVENT_ROSTER));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestActiveEvents);
            var stageArgument = ArgumentType.String("stage_name").setSuggestionCallback(EventCommand::suggestLoadedStages);

            addSyntax((sender, context) -> {
                EventStage stage = stage(sender, context);
                if (stage == null) return;

                if (hasStarted(stage)) {
                    sender.sendMessage(Component.translatable("command.event.remove.already_started",
                            Argument.component("stage", stageName(context))
                    ));
                    return;
                }

                EventManager events = IceStom.getInstance().getEventManager();

                long removed = participants(stage).stream()
                        .map(EventParticipant::getCurrentPlayer)
                        .filter(player -> !player.isOnline())
                        .filter(player -> events.remove(stage, player))
                        .count();

                sender.sendMessage(Component.translatable("command.event.remove.removed_offline",
                        Argument.component("count", Component.text(removed)),
                        Argument.component("stage", stageName(context))
                ));
            }, eventArgument, stageArgument);
        }
    }

    public static class EventBroadcastCommand extends Command {
        public EventBroadcastCommand() {
            super("broadcast");

            setCondition(Permissions.require(Permissions.EVENT_SIGNUPS));

            var kindArgument = ArgumentType.Word("kind").from("clicktosign", "clicktoreserve");
            var definitionArgument = ArgumentType.String("definition").setSuggestionCallback(EventCommand::suggestDefinitions);

            addSyntax((sender, context) -> {
                String definition = context.get(definitionArgument);
                EventManager events = IceStom.getInstance().getEventManager();

                if (!events.definitionExists(definition)) {
                    sender.sendMessage(Component.translatable("command.event.no_definition",
                            Argument.component("definition", Component.text(definition))
                    ));
                    return;
                }

                boolean reserve = context.get(kindArgument).equals("clicktoreserve");

                Set<UUID> skip = events.readSignups(all -> {
                    Signups sheet = all.getOrDefault(definition, new Signups());
                    Set<UUID> already = new HashSet<>(sheet.getDrivers());
                    if (reserve) already.addAll(sheet.getReserves());
                    return already;
                });

                Component message = Component.translatable(reserve ? "event.broadcast.click_to_reserve" : "event.broadcast.click_to_sign",
                                Argument.component("definition", Component.text(definition)))
                        .clickEvent(ClickEvent.runCommand("/event " + (reserve ? "reserve" : "sign") + " \"" + definition + "\""));

                for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                    if (skip.contains(player.getUuid())) continue;

                    player.sendMessage(Component.empty());
                    player.sendMessage(message);
                    player.sendMessage(Component.empty());
                }
            }, kindArgument, definitionArgument);
        }
    }

    public static class EventReadyCheckCommand extends Command {
        public EventReadyCheckCommand() {
            super("readycheck");

            setCondition(Permissions.require(Permissions.EVENT_READYCHECK));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestActiveEvents);
            var stageArgument = ArgumentType.String("stage_name").setSuggestionCallback(EventCommand::suggestLoadedStages);

            addSyntax((sender, _) -> {
                if (!(sender instanceof Player player) || !IceStom.getInstance().getEventManager().endReadyCheck(player)) {
                    sender.sendMessage(Component.translatable("command.event.readycheck.none"));
                }
            }, ArgumentType.Literal("end"));

            addSyntax((sender, context) -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.translatable("command.event.players_only"));
                    return;
                }

                if (!(stage(sender, context) instanceof ParticipantStoreHolder holder)) return;

                IceStom.getInstance().getEventManager().readyCheck(player, holder);
            }, eventArgument, stageArgument);
        }
    }

    public static class EventSpectateCommand extends Command {
        public EventSpectateCommand() {
            super("spectate");

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestActiveEvents);

            addSyntax((sender, context) -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.translatable("command.event.players_only"));
                    return;
                }

                IceStomEvent<EventParticipant> event = getEvent(sender, context.get(eventArgument));
                if (event == null) return;

                if (IceStom.getInstance().getEventManager().findParticipatingStage(player) != null) {
                    sender.sendMessage(Component.translatable("command.event.spectate.racing"));
                    return;
                }

                sender.sendMessage(Component.translatable(event.spectate(player) ? "command.event.spectate.spectating" : "command.event.spectate.nothing_running",
                        Argument.component("event", Component.text(event.getStageName()))
                ));
            }, eventArgument);
        }
    }

    public static class EventCountdownCommand extends Command {
        public EventCountdownCommand() {
            super("countdown");

            setCondition(Permissions.require(Permissions.EVENT_COUNTDOWN));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestActiveEvents);
            var secondsArgument = ArgumentType.Integer("seconds").min(1);
            var labelArgument = ArgumentType.StringArray("label").setDefaultValue(new String[]{"Time left"});

            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context.get(eventArgument));
                if (event == null) return;

                event.getCountdown().start(context.get(secondsArgument), String.join(" ", context.get(labelArgument)));
                sender.sendMessage(Component.translatable("command.event.countdown.started"));
            }, eventArgument, ArgumentType.Literal("start"), secondsArgument, labelArgument);

            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context.get(eventArgument));
                if (event == null) return;

                event.getCountdown().stop();
                sender.sendMessage(Component.translatable("command.event.countdown.stopped"));
            }, eventArgument, ArgumentType.Literal("stop"));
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

    public static class EventResultsCommand extends Command {
        public EventResultsCommand() {
            super("results");

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventResultsCommand::suggestEvents);
            var stageArgument = ArgumentType.String("stage_name").setSuggestionCallback(EventResultsCommand::suggestResults);
            var playerArgument = ArgumentType.Word("player");

            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context.get(eventArgument));
                if (event == null) return;

                if (event.getResults().isEmpty()) {
                    sender.sendMessage(Component.translatable("command.event.results.none", Argument.component("event", Component.text(event.getStageName()))));
                    return;
                }

                sender.sendMessage(Component.translatable("command.event.results.list", Argument.component("event", Component.text(event.getStageName()))));

                for (StageResults results : event.getResults()) {
                    sender.sendMessage(Component.translatable("command.event.results.entry", Argument.component("name", Component.text(results.name())))
                            .clickEvent(ClickEvent.runCommand("/event results " + event.getId() + " \"" + results.name() + "\"")));
                }
            }, eventArgument);

            addSyntax((sender, context) -> {
                StageResults results = getResults(sender, context.get(eventArgument), context.get(stageArgument));
                if (results != null) results.format().forEach(sender::sendMessage);
            }, eventArgument, stageArgument);

            addSyntax((sender, context) -> {
                StageResults results = getResults(sender, context.get(eventArgument), context.get(stageArgument));
                if (results == null) return;

                String username = context.get(playerArgument);
                Result<EventParticipant> result = results.find(username);

                if (result == null) {
                    sender.sendMessage(Component.translatable("command.event.results.player_not_found",
                            Argument.component("player", Component.text(username)),
                            Argument.component("name", Component.text(results.name()))
                    ));
                    return;
                }

                results.formatDriver(result).forEach(sender::sendMessage);
            }, eventArgument, stageArgument, playerArgument);
        }

        private static IceStomEvent<EventParticipant> getEvent(CommandSender sender, String eventIdStr) {
            IceStomEvent<EventParticipant> event = null;

            try {
                event = IceStom.getInstance().getEventManager().getEventWithResults(UUID.fromString(eventIdStr));
            } catch (IllegalArgumentException ignored) {}

            if (event == null) {
                sender.sendMessage(Component.translatable("command.event.results.event_not_found", Argument.component("event", Component.text(eventIdStr))));
            }

            return event;
        }

        private static StageResults getResults(CommandSender sender, String eventIdStr, String name) {
            IceStomEvent<EventParticipant> event = getEvent(sender, eventIdStr);
            if (event == null) return null;

            StageResults results = event.getResults(name);

            if (results == null) {
                sender.sendMessage(Component.translatable("command.event.results.not_found", Argument.component("name", Component.text(name))));
            }

            return results;
        }

        private static void suggestEvents(CommandSender sender, CommandContext context, Suggestion suggestion) {
            String input = suggestion.getInput().substring(Math.min(suggestion.getStart(), suggestion.getInput().length())).toLowerCase();

            EventManager manager = IceStom.getInstance().getEventManager();

            Stream.concat(manager.getActiveEvents().stream(), manager.getFinishedEvents().stream())
                    .filter(event -> event.getId().toString().startsWith(input))
                    .limit(20)
                    .forEach(event -> suggestion.addEntry(new SuggestionEntry(event.getId().toString(), Component.text(event.getStageName()))));
        }

        private static void suggestResults(CommandSender sender, CommandContext context, Suggestion suggestion) {
            IceStomEvent<EventParticipant> event;

            try {
                event = IceStom.getInstance().getEventManager().getEventWithResults(UUID.fromString(context.get("event")));
            } catch (IllegalArgumentException e) {
                return;
            }

            if (event == null) return;

            event.getResults().forEach(results -> suggestion.addEntry(new SuggestionEntry(results.name().contains(" ") ? "\"" + results.name() + "\"" : results.name())));
        }
    }
}
