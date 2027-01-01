package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.command.helper.FuzzyFinder;
import io.gitlab.icestom.icestom.command.helper.Permissions;
import io.gitlab.icestom.icestom.event.EventManager;
import io.gitlab.icestom.icestom.event.EventParticipant;
import io.gitlab.icestom.icestom.event.IceStomEvent;
import io.gitlab.icestom.icestom.event.SoloParticipant;
import io.gitlab.icestom.icestom.event.lua.LuaEvent;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.event.state.Stateful;
import io.gitlab.icestom.icestom.stages.race.RaceStage;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.NoSuchFileException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class EventCommand extends Command {

    private static final Logger log = LoggerFactory.getLogger(EventCommand.class);

    public EventCommand() {
        super("event");

        addSubcommand(new EventInstanceCommand());
        addSubcommand(new EventInputCommand());
        addSubcommand(new EventStartCommand());
        addSubcommand(new EventCancelCommand());
        addSubcommand(new EventListCommand());
        addSubcommand(new EventStageCommand());
        addSubcommand(new EventGridCommand());
        addSubcommand(new EventQuitCommand());
        addSubcommand(new EventGhostCommand("ghost", true));
        addSubcommand(new EventGhostCommand("unghost", false));
    }

    /** /event instance <file> -> loads a new instance of an event without starting it */
    public static class EventInstanceCommand extends Command {
        public EventInstanceCommand() {
            super("instance");

            setCondition(Permissions.require("icestom.event.run", false));

            var fileArgument = ArgumentType.String("file")
                    .setSuggestionCallback(EventCommand::suggestDefinitions);

            addSyntax((sender, context) -> {
                String filename = context.get(fileArgument);
                long compileStart = System.currentTimeMillis();

                CompletableFuture.runAsync(() -> {
                    try {
                        EventManager.EventInstance instance = IceStom.getInstance().getEventManager().createInstance(filename);

                        sender.sendMessage(Component.translatable("command.event.run.compiled_in",
                                Argument.component("filename", Component.text(filename)),
                                Argument.component("time", Component.text(System.currentTimeMillis() - compileStart))
                        ));

                        String inputs = instance.event().getInputs().keySet().stream()
                                .sorted()
                                .collect(Collectors.joining(", "));

                        sender.sendMessage(Component.translatable("command.event.instance.created",
                                Argument.component("instance", idComponent(instance.id())),
                                Argument.component("inputs", Component.text(inputs.isEmpty() ? "none" : inputs))
                        ));
                    } catch (NoSuchFileException e) {
                        sender.sendMessage(Component.translatable("command.event.run.failed_to_find_event",
                                Argument.component("filename", Component.text(filename))
                        ));
                    } catch (LuauCompileException e) {
                        sender.sendMessage(Component.translatable("command.event.run.failed_to_compile_file",
                                Argument.component("filename", Component.text(filename))
                        ));
                        log.error("Failed to compile {}", filename, e);
                    } catch (Exception e) {
                        sender.sendMessage(Component.translatable("command.event.run.failed_to_load_file",
                                Argument.component("filename", Component.text(filename))
                        ));
                        log.error("Failed to load {}", filename, e);
                    }
                });
            }, fileArgument);
        }
    }

    /** /event input <event> <input> <value> -> sets an input on an instance which hasn't started */
    public static class EventInputCommand extends Command {
        public EventInputCommand() {
            super("input");

            setCondition(Permissions.require("icestom.event.run", false));

            var eventArgument = ArgumentType.String("instance")
                    .setSuggestionCallback(EventCommand::suggestActiveEvents);
            var inputArgument = ArgumentType.Word("input");
            var valueArgument = ArgumentType.StringArray("value");

            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context.get(eventArgument));
                if (event == null) return;

                String name = context.get(inputArgument);
                String value = String.join(" ", context.get(valueArgument));

                try {
                    IceStom.getInstance().getEventManager().setInputs(event.getId(), Map.of(name, value));
                } catch (IllegalArgumentException | IllegalStateException | NoSuchElementException e) {
                    sender.sendMessage(Component.translatable("command.event.input.failed",
                            Argument.component("reason", Component.text(e.getMessage()))
                    ));
                    return;
                }

                sender.sendMessage(Component.translatable("command.event.input.set",
                        Argument.component("input", Component.text(name)),
                        Argument.component("value", Component.text(value))
                ));
            }, eventArgument, inputArgument, valueArgument);
        }
    }

    /** /event start <event> -> starts an instance with everyone at spawn */
    public static class EventStartCommand extends Command {
        public EventStartCommand() {
            super("start");

            setCondition(Permissions.require("icestom.event.run", false));

            var eventArgument = ArgumentType.String("instance")
                    .setSuggestionCallback(EventCommand::suggestActiveEvents);

            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context.get(eventArgument));
                if (event == null) return;

                //TODO: signup
                List<EventParticipant> participants = new ArrayList<>();

                for (Player player : IceStom.getInstance().getSpawnInstance().getPlayers()) {
                    participants.add(new SoloParticipant(player));
                }

                CompletableFuture<EventStage.WorkSet> result;
                try {
                    result = IceStom.getInstance().getEventManager().startInstance(event.getId(), participants);
                } catch (IllegalStateException | NoSuchElementException e) {
                    sender.sendMessage(Component.translatable("command.event.start.failed",
                            Argument.component("reason", Component.text(e.getMessage()))
                    ));
                    return;
                }

                sender.sendMessage(Component.translatable("command.event.start.started",
                        Argument.component("instance", idComponent(event.getId()))
                ));

                result.whenComplete((ignored, throwable) -> {
                    if (throwable == null) return;

                    Throwable cause = throwable instanceof CompletionException && throwable.getCause() != null
                            ? throwable.getCause()
                            : throwable;

                    if (cause instanceof IceStomEvent.EventCancelledException) return;

                    log.error("Event {} failed", event.getId(), cause);
                    sender.sendMessage(Component.translatable("command.event.run.exception"));
                });
            }, eventArgument);
        }
    }

    /** /event cancel <event> */
    public static class EventCancelCommand extends Command {
        public EventCancelCommand() {
            super("cancel");

            setCondition(Permissions.require("icestom.event.run", false));

            var eventArgument = ArgumentType.String("instance")
                    .setSuggestionCallback(EventCommand::suggestActiveEvents);

            addSyntax((sender, context) -> {
                IceStomEvent<EventParticipant> event = getEvent(sender, context.get(eventArgument));
                if (event == null) return;

                IceStom.getInstance().getEventManager().cancelInstance(event.getId());

                sender.sendMessage(Component.translatable("command.event.cancel.cancelled",
                        Argument.component("instance", Component.text(event.getId().toString()))
                ));
            }, eventArgument);
        }
    }

    /** /event list -> every instance, started or not */
    public static class EventListCommand extends Command {
        public EventListCommand() {
            super("list");

            setCondition(Permissions.require("icestom.event.run", false));

            setDefaultExecutor((sender, _) -> {
                List<IceStomEvent<EventParticipant>> events = IceStom.getInstance().getEventManager().getActiveEvents();

                if (events.isEmpty()) {
                    sender.sendMessage(Component.translatable("command.event.list.empty"));
                    return;
                }

                for (IceStomEvent<EventParticipant> event : events) {
                    sender.sendMessage(Component.translatable("command.event.list.entry",
                            Argument.component("instance", idComponent(event.getId())),
                            Argument.component("name", Component.text(displayName(event))),
                            Argument.component("status", Component.text(
                                    event instanceof LuaEvent<?> lua && !lua.isStarted() ? "not started" : "started"
                            ))
                    ));
                }
            });
        }
    }

    private static Component idComponent(UUID id) {
        return Component.text(id.toString())
                .clickEvent(ClickEvent.copyToClipboard(id.toString()));
    }

    private static String displayName(IceStomEvent<EventParticipant> event) {
        return event instanceof LuaEvent<?> lua ? lua.getDescription() : "unknown";
    }

    static void suggestDefinitions(CommandSender commandSender, CommandContext commandContext, Suggestion suggestion) {
        String rawInput = suggestion.getInput();
        int start = Math.min(suggestion.getStart(), rawInput.length());
        int end = Math.min(start + suggestion.getLength(), rawInput.length());
        String input = rawInput.substring(start, end).toLowerCase();

        FuzzyFinder.fzf(IceStom.getInstance().getEventManager().getEventDefinitions()
                .stream()
                .filter(event -> input.isBlank() || event.toLowerCase().startsWith(input))
                .sorted(String.CASE_INSENSITIVE_ORDER), input, 20).forEach(s -> {
            suggestion.addEntry(new SuggestionEntry(s));
        });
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

            setCondition(Permissions.require("icestom.event.stage", false));

            eventArgument = ArgumentType.String("instance")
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
                String transitions = stateful.getTransitions().stream()
                        .filter(change -> change.before() == currentState)
                        .map(Stateful.Transition::name)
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

                Stateful.Transition<?> matchingChange = stateful.getTransitions().stream()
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

                matchingChange.doTransition().run();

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

            IceStomEvent<EventParticipant> event = IceStom.getInstance().getEventManager().getActiveEvent(uuid);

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
            stateful.getTransitions().stream()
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

        IceStomEvent<EventParticipant> event = IceStom.getInstance().getEventManager().getActiveEvent(uuid);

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
                .forEach(event -> suggestion.addEntry(new SuggestionEntry(
                        event.getId().toString(),
                        Component.text(displayName(event))
                )));
    }

    static void suggestLoadedStages(CommandSender sender, CommandContext context, Suggestion suggestion) {
        String eventIdStr = context.get("instance");
        UUID uuid;
        try {
            uuid = UUID.fromString(eventIdStr);
        } catch (IllegalArgumentException e) {
            return;
        }

        IceStomEvent<EventParticipant> event = IceStom.getInstance().getEventManager().getActiveEvent(uuid);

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

            setCondition(Permissions.require("icestom.event.grid", false));

            var eventArgument = ArgumentType.String("instance")
                    .setSuggestionCallback(EventCommand::suggestActiveEvents);
            var stageArgument = ArgumentType.String("stage_name")
                    .setSuggestionCallback(EventCommand::suggestLoadedStages);

            var playerArgument = ArgumentType.Word("player");
            var positionArgument = ArgumentType.Integer("position").min(1);

            addSyntax((sender, context) -> {
                Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(context.get(playerArgument));

                editGrid(sender, context, "moved", race -> {
                    EventParticipant participant = target == null ? null : race.getWorkSet().getParticipantFromPlayer(target.getUuid());

                    return participant != null && race.moveOnGrid(participant.getUuid(), context.get(positionArgument));
                });
            }, eventArgument, stageArgument, ArgumentType.Literal("move"), playerArgument, positionArgument);
        }

        private static void editGrid(CommandSender sender, CommandContext context, String done, Predicate<RaceStage> edit) {
            IceStomEvent<EventParticipant> event = getEvent(sender, context.get("instance"));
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

    public static class EventGhostCommand extends Command {
        public EventGhostCommand(String name, boolean ghost) {
            super(name);

            setCondition(Permissions.require("icestom.event.ghost", false));

            var playerArgument = ArgumentType.Word("player");

            addSyntax((sender, context) -> {
                String playerName = context.get(playerArgument);
                Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(playerName);

                EventParticipant participant = target != null && target.getInstance() instanceof RaceStage race
                        ? race.getWorkSet().getParticipantFromActivePlayer(target)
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

    public static class EventQuitCommand extends Command {
        public EventQuitCommand() {
            super("quit");

            setCondition(Permissions.require("icestom.event.quit", true));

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