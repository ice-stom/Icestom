package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.command.helper.Permissions;
import io.gitlab.icestom.icestom.instance.TrackInstance;
import io.gitlab.icestom.icestom.timetrial.TimeTrialManager;
import io.gitlab.icestom.icestom.track.Track;
import io.gitlab.icestom.icestom.track.TrackLoad;
import io.gitlab.icestom.icestom.track.library.TrackLibrary;
import io.gitlab.icestom.icestom.track.library.source.TrackSource;
import io.gitlab.icestom.icestom.ui.event.GenericErrorMessageEvent;
import io.gitlab.icestom.icestom.util.TextFormatter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.LightingChunk;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;

public class DebugCommand extends Command {
    public DebugCommand() {
        super("debug");

        setCondition(Permissions.require("icestom.command.debug", false));

        addSubcommand(new LetMeOutCommand());
        addSubcommand(new ToGrid());
        addSubcommand(new EscapeGrid());
        addSubcommand(new InstanceList());
        addSubcommand(new Block());
        addSubcommand(new Relight());
        addSubcommand(new Logo());
        addSubcommand(new LibraryCommand());
        addSubcommand(new TimeTrialManagerCommand());
        addSubcommand(new ChunksCommand());
    }

    public static class ChunksCommand extends Command {
        public ChunksCommand() {
            super("chunks");

            TrackLibrary library = IceStom.getInstance().getTrackLibrary();

            setDefaultExecutor((sender, _) -> {
                sender.sendMessage(Component.text("Registered instances:", NamedTextColor.GOLD));
                for (Instance instance : MinecraftServer.getInstanceManager().getInstances()) {
                    sender.sendMessage(Component.text(" - %s %s chunks=%d entities=%d".formatted(
                            instance.getClass().getSimpleName(), instance.getUuid(),
                            instance.getChunks().size(), instance.getEntities().size()
                    ), NamedTextColor.GRAY));
                }

                Map<UUID, TrackLoad> loads = library.getTrackLoads();
                Map<UUID, Integer> refs = library.getRefCounts();

                sender.sendMessage(Component.text("Track maps (" + loads.size() + "):", NamedTextColor.GOLD));
                int totalChunks = 0;
                for (var entry : loads.entrySet()) {
                    var map = entry.getValue().map();
                    int chunks = map.getChunks().size();
                    totalChunks += chunks;
                    sender.sendMessage(Component.text(" - %s chunks=%d entities=%d refs=%d".formatted(
                            map.getUuid(), chunks, map.getEntities().size(),
                            refs.getOrDefault(entry.getKey(), 0)
                    ), NamedTextColor.GRAY));
                }
                sender.sendMessage(Component.text("Total map chunks: " + totalChunks, NamedTextColor.GOLD));
            });
        }
    }

    public static class TimeTrialManagerCommand extends Command {

        public TimeTrialManagerCommand() {
            super("ttmanager");

            var ticketsArg = ArgumentType.Literal("tickets");

            TimeTrialManager timeTrialManager = IceStom.getInstance().getTimeTrialManager();

            setDefaultExecutor((sender, context) -> sendUsage(sender));

            addSyntax((sender, context) -> showTickets(sender, timeTrialManager), ticketsArg);
        }

        private void sendUsage(CommandSender sender) {
            sender.sendMessage(Component.text("Usage: /debug ttmanager tickets", NamedTextColor.RED));

        }

        private void showTickets(CommandSender sender, TimeTrialManager timeTrialManager) {
            Map<String, Integer> refCounts = timeTrialManager.getTtRefs();

            if (refCounts.isEmpty()) {
                sender.sendMessage(Component.text("No tickets.", NamedTextColor.YELLOW));
                return;
            }

            sender.sendMessage(Component.text("Loaded tracks (" + refCounts.size() + "):", NamedTextColor.GOLD));
            refCounts.forEach((instanceId, track) -> {
                int refs = refCounts.getOrDefault(instanceId, 0);
                sender.sendMessage(Component.text(
                        " - " + instanceId + " [" + track.getClass().getSimpleName() + "] refs=" + refs,
                        NamedTextColor.GRAY
                ));
            });
        }
    }

    public static class LibraryCommand extends Command {

        public LibraryCommand() {
            super("library");

            TrackLibrary library = IceStom.getInstance().getTrackLibrary();

            setDefaultExecutor((sender, context) -> sendUsage(sender));

            var sourcesArg = ArgumentType.Literal("sources");
            var tracksArg = ArgumentType.Literal("tracks");

            addSyntax((sender, context) -> showSources(sender, library), sourcesArg);
            addSyntax((sender, context) -> showTracks(sender, library), tracksArg);
        }

        private void sendUsage(CommandSender sender) {
            sender.sendMessage(Component.text("Usage: /debug library <sources|tracks>", NamedTextColor.RED));
        }

        private void showSources(CommandSender sender, TrackLibrary library) {
            Map<String, TrackSource> sources = library.getSources();

            if (sources.isEmpty()) {
                sender.sendMessage(Component.text("No sources registered.", NamedTextColor.YELLOW));
                return;
            }

            sender.sendMessage(Component.text("Sources (" + sources.size() + "):", NamedTextColor.GOLD));
            sources.forEach((id, source) -> sender.sendMessage(
                    Component.text(" - " + id + " -> " + source.getClass().getSimpleName(), NamedTextColor.GRAY)
            ));
        }

        private void showTracks(CommandSender sender, TrackLibrary library) {
            Map<UUID, TrackLoad> loadedTracks = library.getTrackLoads();
            Map<UUID, Integer> refCounts = library.getRefCounts();

            if (loadedTracks.isEmpty()) {
                sender.sendMessage(Component.text("No tracks currently loaded.", NamedTextColor.YELLOW));
                return;
            }

            sender.sendMessage(Component.text("Loaded tracks (" + loadedTracks.size() + "):", NamedTextColor.GOLD));
            loadedTracks.forEach((instanceId, track) -> {
                int refs = refCounts.getOrDefault(instanceId, 0);
                sender.sendMessage(Component.text(
                        " - " + instanceId + " [" + track.getClass().getSimpleName() + "] refs=" + refs,
                        NamedTextColor.GRAY
                ));
            });
        }
    }

    public static class LetMeOutCommand extends Command {
        public LetMeOutCommand() {
            super("letmeout");

            setDefaultExecutor((commandSender, _) -> {
                if (!(commandSender instanceof Player player)) return;

                @Nullable Entity vehicle = player.getVehicle();

                if (vehicle != null) {
                    vehicle.removePassenger(player);
                }
            });
        }
    }

    public static class ToGrid extends Command {
        public ToGrid() {
            super("togrid");

            var index = ArgumentType.Integer("track");

            addSyntax((commandSender, commandContext) -> {
                int grid_no = commandContext.get(index);

                if (!(commandSender instanceof Player player)) return;

                if (player.getInstance() instanceof TrackInstance trackInstance) {

                    Track track = trackInstance.getTrack();

                    if (grid_no >= track.getGridLocations().size()) {
                        MinecraftServer.getGlobalEventHandler().call(new GenericErrorMessageEvent(player, Component.translatable("message.race.no_grid_with_index")));
                        return;
                    }
                    player.teleport(trackInstance.getTrack().getGridLocations().get(grid_no));
                }

            }, index);
        }
    }

    public static class EscapeGrid extends Command {
        public EscapeGrid() {
            super("escape_grid");

            setDefaultExecutor((commandSender, _) -> {
                if (!(commandSender instanceof Player player)) return;

                @Nullable Entity vehicle = player.getVehicle();

                if (vehicle != null) {
                    @Nullable Entity holder = vehicle.getVehicle();

                    if (holder != null) holder.removePassenger(vehicle);
                }
            });
        }
    }

    public static class InstanceList extends Command {
        public InstanceList() {
            super("instancelist");

            setDefaultExecutor((commandSender, _) -> {
                Component text = Component.text("Instances:");

                for (Instance instance : MinecraftServer.getInstanceManager().getInstances()) {
                    text = text.append(Component.text("\n - " + instance.getClass().getSimpleName()));
                }

                if (commandSender instanceof Player player) {
                    text = text.append(Component.text("\n\nYou're in " + player.getInstance().getClass().getSimpleName()));
                }

                commandSender.sendMessage(text);
            });
        }
    }

    public static class Block extends Command {
        public Block() {
            super("block");

            setDefaultExecutor((commandSender, _) -> {
                if (!(commandSender instanceof Player player)) return;

                player.sendMessage(Component.text(player.getInstance().getBlock(player.getPosition()).key().toString()));
            });
        }
    }

    public static class Relight extends Command {
        public Relight() {
            super("relight");

            setDefaultExecutor((commandSender, _) -> {
                if (!(commandSender instanceof Player player)) return;

                player.getInstance().setChunkSupplier(LightingChunk::new);
                LightingChunk.relight(player.getInstance(), player.getInstance().getChunks());
            });
        }
    }

    public static class Logo extends Command {
        public Logo() {
            super("logo");

            setDefaultExecutor((commandSender, _) -> {
                if (!(commandSender instanceof Player player)) return;

                for (int y = 0; y < 9; y++) {
                    player.sendMessage(TextFormatter.getIcestomLogoRow(y));
                }
            });
        }
    }
}
