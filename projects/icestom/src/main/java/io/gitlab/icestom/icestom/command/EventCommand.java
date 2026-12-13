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
import net.minestom.server.command.builder.CommandExecutor;
import net.minestom.server.command.builder.CommandSyntax;
import net.minestom.server.command.builder.arguments.ArgumentLiteral;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.Suggestion;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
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
        addSubcommand(new EventSelectCommand());
        addSubcommand(new EventListCommand());
        addSubcommand(new EventCloneCommand());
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

                if (IceStom.getInstance().getEventManager().getActiveEvent(EventManager.eventName(filename)) != null) {
                    sender.sendMessage(Component.translatable("command.event.run.already_running",
                            Argument.component("event", Component.text(EventManager.eventName(filename)))
                    ));
                    return;
                }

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

                    if (sender instanceof Player player) {
                        IceStom.getInstance().getEventManager().selectEvent(player.getUuid(), event.getName());
                        sender.sendMessage(Component.translatable("command.event.select.selected", Argument.component("event", Component.text(event.getName()))));
                    }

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
        public EventStageCommand() {
            super("stage");

            setCondition(Permissions.require(Permissions.EVENT_STAGE));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestEventsAndStages);
            var stageArgument = ArgumentType.String("stage_name").setSuggestionCallback(EventCommand::suggestLoadedStages);
            var transitionArgument = ArgumentType.String("transition").setSuggestionCallback(EventStageCommand::suggestTransitions);

            setDefaultExecutor((sender, context) -> run(sender, context));
            // 1. /event stage <event> -> list all loaded stages
            addSyntax(EventStageCommand::run, eventArgument);
            // 2. /event stage <event> <stage> -> inspect stage state + legal transitions
            addSyntax(EventStageCommand::run, eventArgument, stageArgument);
            // 3. /event stage <event> <stage> <transition> -> execute a state change on the stage
            addSyntax(EventStageCommand::run, eventArgument, stageArgument, transitionArgument);
        }

        private static void run(CommandSender sender, CommandContext context) {
            Selection selection = select(sender, context, false, "event", "stage_name", "transition");
            if (selection == null) return;

            IceStomEvent<EventParticipant> event = selection.event();

            if (selection.args().isEmpty()) {
                List<EventStage> stages = event.getLoadedStages();
                if (stages.isEmpty()) {
                    sender.sendMessage(Component.translatable("command.event.stage.no_loaded_stages",
                            Argument.component("event", Component.text(event.getName()))
                    ));
                    return;
                }

                sender.sendMessage(Component.translatable("command.event.stage.list_stages",
                        Argument.component("event", Component.text(event.getName())),
                        Argument.component("stages", Component.text(stages.stream().map(EventStage::getStageName).collect(Collectors.joining(", "))))
                ));
                return;
            }

            if (selection.args().size() > 2) {
                sender.sendMessage(Component.translatable("command.event.state.not_found", Argument.component("event", Component.text(selection.args().getFirst()))));
                return;
            }

            String stageName = selection.args().getFirst();
            EventStage stage = getStage(sender, event, stageName);
            if (stage == null) return;

            if (!(stage instanceof Stateful<?> stateful)) {
                sender.sendMessage(Component.translatable("command.event.stage.not_stateful",
                        Argument.component("stage", Component.text(stageName))
                ));
                return;
            }

            Object currentState = stateful.getState();

            if (selection.args().size() == 1) {
                String transitions = stateful.getStageChanges().stream()
                        .filter(change -> change.before() == currentState)
                        .map(Stateful.StateChange::name)
                        .collect(Collectors.joining(", "));

                sender.sendMessage(Component.translatable("command.event.stage.info",
                        Argument.component("event", Component.text(event.getName())),
                        Argument.component("stage", Component.text(stageName)),
                        Argument.component("state", Component.text(currentState.toString())),
                        Argument.component("transitions", Component.text(transitions.isEmpty() ? "none" : transitions))
                ));
                return;
            }

            String transitionName = selection.args().get(1);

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
        }

        private static void suggestTransitions(CommandSender sender, CommandContext context, Suggestion suggestion) {
            IceStomEvent<EventParticipant> event = resolveQuietly(sender, context);
            if (event == null) return;

            String stageName = context.get("stage_name");

            EventStage stage = event.getLoadedStages().stream()
                    .filter(s -> s.getStageName().equalsIgnoreCase(stageName))
                    .findFirst()
                    .orElse(null);

            if (!(stage instanceof Stateful<?> stateful)) return;

            String input = input(suggestion);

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

    public static abstract class EventSubcommand extends Command {
        protected EventSubcommand(String name) {
            super(name);
        }

        @Override
        public Collection<CommandSyntax> addSyntax(CommandExecutor executor, net.minestom.server.command.builder.arguments.Argument<?>... args) {
            List<CommandSyntax> syntaxes = new ArrayList<>(super.addSyntax(executor, args));

            if (args.length == 0 || !args[0].getId().equals("event")) return syntaxes;

            if (args.length == 1) {
                setDefaultExecutor(executor);
            } else if (args[1] instanceof ArgumentLiteral) {
                syntaxes.addAll(super.addSyntax(executor, Arrays.copyOfRange(args, 1, args.length)));
            } else {
                String shifted = args[1].getId();

                net.minestom.server.command.builder.arguments.Argument<?>[] shortened = new net.minestom.server.command.builder.arguments.Argument<?>[args.length - 1];
                shortened[0] = args[0];
                System.arraycopy(args, 2, shortened, 1, args.length - 2);

                syntaxes.addAll(super.addSyntax((sender, context) -> {
                    context.setArg(shifted, context.get("event"), context.getRaw("event"));
                    context.setArg("event", null, null);
                    executor.apply(sender, context);
                }, shortened));
            }

            return syntaxes;
        }
    }

    record Selection(IceStomEvent<EventParticipant> event, List<String> args) {}

    static @Nullable Selection select(CommandSender sender, CommandContext context, boolean includeFinished, String... names) {
        List<String> values = new ArrayList<>();
        for (String name : names) {
            String value = context.get(name);
            if (value != null) values.add(value);
        }

        EventManager manager = IceStom.getInstance().getEventManager();

        if (!values.isEmpty()) {
            IceStomEvent<EventParticipant> named = manager.findEvent(values.getFirst(), includeFinished);
            if (named != null) return new Selection(named, values.subList(1, values.size()));
        }

        IceStomEvent<EventParticipant> selected = selectedEvent(sender, includeFinished);

        if (selected == null) {
            sender.sendMessage(values.isEmpty()
                    ? Component.translatable("command.event.select.none")
                    : Component.translatable("command.event.state.not_found", Argument.component("event", Component.text(values.getFirst()))));
            return null;
        }

        return new Selection(selected, values);
    }

    static @Nullable IceStomEvent<EventParticipant> selectedEvent(CommandSender sender, boolean includeFinished) {
        if (!(sender instanceof Player player)) return null;

        EventManager manager = IceStom.getInstance().getEventManager();
        String name = manager.getSelectedEvent(player.getUuid());

        return name == null ? null : manager.findEvent(name, includeFinished);
    }

    static @Nullable IceStomEvent<EventParticipant> resolveQuietly(CommandSender sender, CommandContext context) {
        String name = context.get("event");
        IceStomEvent<EventParticipant> named = name == null ? null : IceStom.getInstance().getEventManager().findEvent(name, true);

        return named != null ? named : selectedEvent(sender, true);
    }

    static String input(Suggestion suggestion) {
        String rawInput = suggestion.getInput();
        int start = Math.min(suggestion.getStart(), rawInput.length());
        int end = Math.min(start + suggestion.getLength(), rawInput.length());
        return rawInput.substring(start, end).toLowerCase();
    }

    static IceStomEvent<EventParticipant> getEvent(CommandSender sender, CommandContext context) {
        String name = context.get("event");

        if (name == null) {
            IceStomEvent<EventParticipant> selected = selectedEvent(sender, false);
            if (selected == null) sender.sendMessage(Component.translatable("command.event.select.none"));
            return selected;
        }

        IceStomEvent<EventParticipant> event = IceStom.getInstance().getEventManager().findEvent(name, false);

        if (event == null) {
            sender.sendMessage(Component.translatable("command.event.state.not_found",
                    Argument.component("event", Component.text(name))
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
        String input = input(suggestion);

        IceStom.getInstance().getEventManager().getActiveEvents().stream()
                .filter(event -> event.getName().toLowerCase().startsWith(input))
                .sorted((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getName(), b.getName()))
                .limit(20)
                .forEach(event -> suggestion.addEntry(new SuggestionEntry(event.getName(), Component.text(event.getStageName()))));
    }

    static void suggestEventsAndStages(CommandSender sender, CommandContext context, Suggestion suggestion) {
        suggestActiveEvents(sender, context, suggestion);
        suggestLoadedStages(sender, context, suggestion);
    }

    static void suggestLoadedStages(CommandSender sender, CommandContext context, Suggestion suggestion) {
        IceStomEvent<EventParticipant> event = resolveQuietly(sender, context);
        if (event == null) return;

        String input = input(suggestion);

        event.getLoadedStages().stream()
                .filter(stage -> stage.getStageName().toLowerCase().startsWith(input))
                .forEach(stage -> {
                    String stateInfo = (stage instanceof Stateful<?> stateful)
                            ? stateful.getState().toString()
                            : "not stateful";

                    suggestion.addEntry(new SuggestionEntry(
                            quote(stage.getStageName()),
                            Component.text("State: " + stateInfo)
                    ));
                });
    }

    static String quote(String value) {
        return value.contains(" ") ? "\"" + value + "\"" : value;
    }

    public static class EventGridCommand extends EventSubcommand {
        public EventGridCommand() {
            super("grid");

            setCondition(Permissions.require(Permissions.EVENT_GRID));

            var eventArgument = ArgumentType.String("event")
                    .setSuggestionCallback(EventCommand::suggestEventsAndStages);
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
            IceStomEvent<EventParticipant> event = getEvent(sender, context);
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
        IceStomEvent<EventParticipant> event = getEvent(sender, context);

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

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestEventsAndStages);
            var stageArgument = ArgumentType.String("stage_name").setSuggestionCallback(EventCommand::suggestLoadedStages);
            var playerArgument = ArgumentType.Word("player");

            addSyntax(EventAddCommand::run, eventArgument);
            addSyntax(EventAddCommand::run, eventArgument, stageArgument);
            addSyntax(EventAddCommand::run, eventArgument, stageArgument, playerArgument);
        }

        private static void run(CommandSender sender, CommandContext context) {
            Selection selection = select(sender, context, false, "event", "stage_name", "player");
            if (selection == null) return;

            List<String> args = selection.args();

            if (args.isEmpty() || args.size() > 2) {
                sender.sendMessage(Component.translatable("command.event.add.usage"));
                return;
            }

            String username = args.getLast();
            Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(username);

            if (target == null) {
                sender.sendMessage(Component.translatable("command.event.player_not_found",
                        Argument.component("player", Component.text(username))
                ));
                return;
            }

            EventManager events = IceStom.getInstance().getEventManager();
            Component player = Component.text(target.getUsername());

            if (args.size() == 2) {
                EventStage stage = getStage(sender, selection.event(), args.getFirst());
                if (stage == null) return;

                sender.sendMessage(Component.translatable(events.joinLate(stage, target) ? "command.event.add.added" : "command.event.add.failed",
                        Argument.component("player", player),
                        Argument.component("stage", Component.text(stage.getStageName()))
                ));
                return;
            }

            @Nullable EventStage added = events.addToEvent(selection.event(), target);

            if (added == null) {
                sender.sendMessage(Component.translatable("command.event.add.failed",
                        Argument.component("player", player),
                        Argument.component("stage", Component.text(selection.event().getName()))
                ));
            } else if (added == selection.event()) {
                sender.sendMessage(Component.translatable("command.event.add.queued",
                        Argument.component("player", player),
                        Argument.component("event", Component.text(selection.event().getName()))
                ));
            } else {
                sender.sendMessage(Component.translatable("command.event.add.added",
                        Argument.component("player", player),
                        Argument.component("stage", Component.text(added.getStageName()))
                ));
            }
        }
    }

    public static class EventAddAllCommand extends EventSubcommand {
        public EventAddAllCommand() {
            super("addall");

            setCondition(Permissions.require(Permissions.EVENT_ROSTER));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestEventsAndStages);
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

    public static class EventRemoveCommand extends EventSubcommand {
        public EventRemoveCommand() {
            super("remove");

            setCondition(Permissions.require(Permissions.EVENT_ROSTER));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestEventsAndStages);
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

    public static class EventRemoveOfflineCommand extends EventSubcommand {
        public EventRemoveOfflineCommand() {
            super("removeoffline");

            setCondition(Permissions.require(Permissions.EVENT_ROSTER));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestEventsAndStages);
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

    public static class EventReadyCheckCommand extends EventSubcommand {
        public EventReadyCheckCommand() {
            super("readycheck");

            setCondition(Permissions.require(Permissions.EVENT_READYCHECK));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestEventsAndStages);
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

    public static class EventSpectateCommand extends EventSubcommand {
        public EventSpectateCommand() {
            super("spectate");

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestActiveEvents);

            addSyntax((sender, context) -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.translatable("command.event.players_only"));
                    return;
                }

                IceStomEvent<EventParticipant> event = getEvent(sender, context);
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

    public static class EventCountdownCommand extends EventSubcommand {
        public EventCountdownCommand() {
            super("countdown");

            setCondition(Permissions.require(Permissions.EVENT_COUNTDOWN));

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestActiveEvents);
            var secondsArgument = ArgumentType.Integer("seconds").min(1);
            var labelArgument = ArgumentType.StringArray("label").setDefaultValue(new String[]{"Time left"});

            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context);
                if (event == null) return;

                event.getCountdown().start(context.get(secondsArgument), String.join(" ", context.get(labelArgument)));
                sender.sendMessage(Component.translatable("command.event.countdown.started"));
            }, eventArgument, ArgumentType.Literal("start"), secondsArgument, labelArgument);

            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context);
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

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventResultsCommand::suggestEventsAndResults);
            var stageArgument = ArgumentType.String("stage_name").setSuggestionCallback(EventResultsCommand::suggestResults);
            var playerArgument = ArgumentType.Word("player");

            setDefaultExecutor(EventResultsCommand::run);
            addSyntax(EventResultsCommand::run, eventArgument);
            addSyntax(EventResultsCommand::run, eventArgument, stageArgument);
            addSyntax(EventResultsCommand::run, eventArgument, stageArgument, playerArgument);
        }

        private static void run(CommandSender sender, CommandContext context) {
            Selection selection = select(sender, context, true, "event", "stage_name", "player");
            if (selection == null) return;

            IceStomEvent<EventParticipant> event = selection.event();
            List<String> args = selection.args();

            if (args.isEmpty()) {
                if (event.getResults().isEmpty()) {
                    sender.sendMessage(Component.translatable("command.event.results.none", Argument.component("event", Component.text(event.getStageName()))));
                    return;
                }

                sender.sendMessage(Component.translatable("command.event.results.list", Argument.component("event", Component.text(event.getStageName()))));

                for (StageResults results : event.getResults()) {
                    sender.sendMessage(Component.translatable("command.event.results.entry", Argument.component("name", Component.text(results.name())))
                            .clickEvent(ClickEvent.runCommand("/event results " + event.getId() + " " + quote(results.name()))));
                }
                return;
            }

            StageResults results = event.getResults(args.getFirst());

            if (results == null) {
                sender.sendMessage(Component.translatable("command.event.results.not_found", Argument.component("name", Component.text(args.getFirst()))));
                return;
            }

            if (args.size() == 1) {
                results.format().forEach(sender::sendMessage);
                return;
            }

            String username = args.get(1);
            Result<EventParticipant> result = args.size() == 2 ? results.find(username) : null;

            if (result == null) {
                sender.sendMessage(Component.translatable("command.event.results.player_not_found",
                        Argument.component("player", Component.text(username)),
                        Argument.component("name", Component.text(results.name()))
                ));
                return;
            }

            results.formatDriver(result).forEach(sender::sendMessage);
        }

        private static void suggestEventsAndResults(CommandSender sender, CommandContext context, Suggestion suggestion) {
            String input = input(suggestion);
            EventManager manager = IceStom.getInstance().getEventManager();

            Stream.concat(manager.getActiveEvents().stream(), manager.getFinishedEvents().stream())
                    .map(IceStomEvent::getName)
                    .distinct()
                    .filter(name -> name.toLowerCase().startsWith(input))
                    .limit(20)
                    .forEach(name -> suggestion.addEntry(new SuggestionEntry(name)));

            suggestResults(sender, context, suggestion);
        }

        private static void suggestResults(CommandSender sender, CommandContext context, Suggestion suggestion) {
            IceStomEvent<EventParticipant> event = resolveQuietly(sender, context);
            if (event == null) return;

            String input = input(suggestion);

            event.getResults().stream()
                    .map(StageResults::name)
                    .filter(name -> name.toLowerCase().startsWith(input))
                    .forEach(name -> suggestion.addEntry(new SuggestionEntry(quote(name))));
        }
    }

    public static class EventSelectCommand extends Command {
        public EventSelectCommand() {
            super("select");

            var eventArgument = ArgumentType.String("event").setSuggestionCallback(EventCommand::suggestActiveEvents);

            addSyntax((sender, context) -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.translatable("command.event.players_only"));
                    return;
                }

                IceStomEvent<EventParticipant> event = getEvent(sender, context);
                if (event == null) return;

                IceStom.getInstance().getEventManager().selectEvent(player.getUuid(), event.getName());
                sender.sendMessage(Component.translatable("command.event.select.selected", Argument.component("event", Component.text(event.getName()))));
            }, eventArgument);
        }
    }

    public static class EventListCommand extends Command {
        public EventListCommand() {
            super("list");

            setDefaultExecutor((sender, _) -> {
                List<IceStomEvent<EventParticipant>> events = IceStom.getInstance().getEventManager().getActiveEvents().stream()
                        .sorted((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getName(), b.getName()))
                        .toList();

                if (events.isEmpty()) {
                    sender.sendMessage(Component.translatable("command.event.list.none"));
                    return;
                }

                IceStomEvent<EventParticipant> selected = selectedEvent(sender, false);

                sender.sendMessage(Component.translatable("command.event.list.header"));

                for (IceStomEvent<EventParticipant> event : events) {
                    EventStage current = event.getCurrentStage();

                    sender.sendMessage(Component.translatable(event == selected ? "command.event.list.entry_selected" : "command.event.list.entry",
                                    Argument.component("event", Component.text(event.getName())),
                                    Argument.component("name", Component.text(event.getStageName())),
                                    Argument.component("stage", Component.text(current == null ? "-" : current.getStageName()))
                            )
                            .clickEvent(ClickEvent.runCommand("/event select " + event.getName())));
                }
            });
        }
    }

    public static class EventCloneCommand extends Command {
        public EventCloneCommand() {
            super("clone");

            setCondition(Permissions.require(Permissions.EVENT_CREATE));

            var sourceArgument = ArgumentType.String("definition").setSuggestionCallback(EventCommand::suggestDefinitions);
            var nameArgument = ArgumentType.Word("name");

            addSyntax((sender, context) -> {
                String source = context.get(sourceArgument);
                EventManager events = IceStom.getInstance().getEventManager();

                if (!events.definitionExists(source)) {
                    sender.sendMessage(Component.translatable("command.event.no_definition",
                            Argument.component("definition", Component.text(source))
                    ));
                    return;
                }

                String name = EventManager.eventName(context.get(nameArgument));
                String target = name + source.substring(EventManager.eventName(source).length());

                boolean cloned;
                try {
                    cloned = events.cloneDefinition(source, target);
                } catch (IllegalArgumentException e) {
                    sender.sendMessage(Component.translatable("command.event.clone.invalid_name", Argument.component("name", Component.text(name))));
                    return;
                } catch (IOException e) {
                    log.error("Failed to clone {} to {}", source, target, e);
                    cloned = false;
                }

                sender.sendMessage(Component.translatable(cloned ? "command.event.clone.cloned" : "command.event.clone.failed",
                        Argument.component("definition", Component.text(source)),
                        Argument.component("name", Component.text(target))
                ));
            }, sourceArgument, nameArgument);
        }
    }
}
