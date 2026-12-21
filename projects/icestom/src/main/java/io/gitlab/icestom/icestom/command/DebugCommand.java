package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.command.helper.Permissions;
import io.gitlab.icestom.icestom.instance.TrackInstance;
import io.gitlab.icestom.icestom.timetrial.TimeTrialManager;
import io.gitlab.icestom.icestom.track.Track;
import io.gitlab.icestom.icestom.track.TrackLoad;
import io.gitlab.icestom.icestom.track.library.CompletableResource;
import io.gitlab.icestom.icestom.track.library.TrackLibrary;
import io.gitlab.icestom.icestom.track.library.source.TrackSource;
import io.gitlab.icestom.icestom.ui.event.GenericErrorMessageEvent;
import io.gitlab.icestom.icestom.util.IntrinsicId;
import io.gitlab.icestom.icestom.util.ResourceManager;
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

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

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

        private static final NamedTextColor HEAD = NamedTextColor.GOLD;
        private static final NamedTextColor BODY = NamedTextColor.GRAY;

        public ChunksCommand() {
            super("chunks");

            setDefaultExecutor((sender, _) -> summary(sender));

            addSubcommand(sub("instances", this::instances));
            addSubcommand(sub("tracks", s -> show(s, "Tracks", lib().getTracks(),
                    r -> r, (t, line) -> {})));
            addSubcommand(sub("maps", s -> show(s, "Maps", lib().getMaps(),
                    r -> r, (map, line) -> line
                            .append(" instance=").append(shortUuid(map.getUuid()))
                            .append(" chunks=").append(map.getChunks().size())
                            .append(" entities=").append(map.getEntities().size()))));
            addSubcommand(sub("lua", s -> show(s, "Lua FS", lib().getLuaFileSystems(),
                    r -> r, (opt, line) -> line.append(opt.isPresent() ? " present" : " empty"))));
            addSubcommand(sub("orphans", this::orphans));
        }

        private static TrackLibrary lib() {
            return IceStom.getInstance().getTrackLibrary();
        }

        private static Command sub(String name, Consumer<CommandSender> action) {
            Command c = new Command(name);
            c.setDefaultExecutor((sender, _) -> action.accept(sender));
            return c;
        }

        private static String shortUuid(UUID u) {
            String s = u.toString();
            return s.substring(s.length() - 6);
        }

        private static String status(CompletableFuture<?> f) {
            if (!f.isDone()) return "pending";
            if (f.isCompletedExceptionally()) return "FAILED";
            return "ready";
        }

        private <R extends ResourceManager.ResourceLike, V> void show(
                CommandSender sender, String title,
                ResourceManager<IntrinsicId, R> mgr,
                Function<R, CompletableFuture<V>> future,
                BiConsumer<V, StringBuilder> extra
        ) {
            var snap = mgr.snapshot();
            sender.sendMessage(Component.text(title + " (" + snap.size() + "):", HEAD));

            snap.entrySet().stream()
                    .sorted(Comparator.comparing(e -> e.getKey().id()))
                    .forEach(e -> {
                        IntrinsicId id = e.getKey();
                        var info = e.getValue();
                        CompletableFuture<V> f = future.apply(info.resource());

                        StringBuilder line = new StringBuilder(" - %s [%s] refs=%d %s".formatted(
                                id.shortName(),
                                id.isUnique() ? "unique" : "intrinsic",
                                info.refs(),
                                status(f)));

                        if (f.isDone() && !f.isCompletedExceptionally()) {
                            V value = f.getNow(null);
                            if (value != null) extra.accept(value, line);
                        }
                        sender.sendMessage(Component.text(line.toString(), BODY));
                    });
        }

        private void instances(CommandSender sender) {
            Set<UUID> mapInstances = mapInstanceUuids();
            var instances = MinecraftServer.getInstanceManager().getInstances();

            sender.sendMessage(Component.text("Instances (" + instances.size() + "):", HEAD));
            int totalChunks = 0, totalEntities = 0;
            for (Instance i : instances) {
                totalChunks += i.getChunks().size();
                totalEntities += i.getEntities().size();
                sender.sendMessage(Component.text(" - %s #%s chunks=%d entities=%d players=%d owner=%s".formatted(
                        i.getClass().getSimpleName(), shortUuid(i.getUuid()),
                        i.getChunks().size(), i.getEntities().size(), i.getPlayers().size(),
                        mapInstances.contains(i.getUuid()) ? "map" : "NONE"), BODY));
            }
            sender.sendMessage(Component.text("Totals: chunks=%d entities=%d".formatted(
                    totalChunks, totalEntities), HEAD));
        }

        private void orphans(CommandSender sender) {
            Set<UUID> owned = mapInstanceUuids();
            int n = 0;
            for (Instance i : MinecraftServer.getInstanceManager().getInstances()) {
                if (owned.contains(i.getUuid())) continue;
                n++;
                sender.sendMessage(Component.text(" - %s #%s chunks=%d entities=%d".formatted(
                        i.getClass().getSimpleName(), shortUuid(i.getUuid()),
                        i.getChunks().size(), i.getEntities().size()), BODY));
            }
            sender.sendMessage(Component.text("Unowned instances: " + n, HEAD));
        }

        private Set<UUID> mapInstanceUuids() {
            Set<UUID> out = new HashSet<>();
            lib().getMaps().snapshot().values().forEach(info -> {
                var f = info.resource();
                if (f.isDone() && !f.isCompletedExceptionally() && f.getNow(null) != null)
                    out.add(f.getNow(null).getUuid());
            });
            return out;
        }

        private void summary(CommandSender sender) {
            var tracks = lib().getTracks().snapshot();
            var maps = lib().getMaps().snapshot();
            var lua = lib().getLuaFileSystems().snapshot();
            var instances = MinecraftServer.getInstanceManager().getInstances();

            int mapChunks = 0, mapEntities = 0;
            for (UUID u : mapInstanceUuids()) {
                Instance i = MinecraftServer.getInstanceManager().getInstance(u);
                if (i == null) continue;
                mapChunks += i.getChunks().size();
                mapEntities += i.getEntities().size();
            }
            int totalRefs = Stream.of(tracks, maps, lua)
                    .flatMap(m -> m.values().stream()).mapToInt(ResourceManager.Info::refs).sum();

            sender.sendMessage(Component.text("IceStom resources:", HEAD));
            sender.sendMessage(Component.text(" tracks=%d  maps=%d  lua=%d  total refs=%d".formatted(
                    tracks.size(), maps.size(), lua.size(), totalRefs), BODY));
            sender.sendMessage(Component.text(" instances=%d  map chunks=%d  map entities=%d".formatted(
                    instances.size(), mapChunks, mapEntities), BODY));
            sender.sendMessage(Component.text("Subcommands: instances, tracks, maps, lua, orphans", NamedTextColor.DARK_GRAY));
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

        private static final NamedTextColor HEAD = NamedTextColor.GOLD;
        private static final NamedTextColor BODY = NamedTextColor.GRAY;

        public LibraryCommand() {
            super("library");

            TrackLibrary library = IceStom.getInstance().getTrackLibrary();

            setDefaultExecutor((sender, context) -> sendUsage(sender));

            var filter = ArgumentType.String("filter").setDefaultValue("");

            addSyntax((s, c) -> showSources(s, library), ArgumentType.Literal("sources"));
            addSyntax((s, c) -> showAll(s, library), ArgumentType.Literal("all"));

            addSyntax((s, c) -> showManager(s, "Tracks", library.getTracks(), c.get(filter)),
                    ArgumentType.Literal("tracks"), filter);
            addSyntax((s, c) -> showManager(s, "Maps", library.getMaps(), c.get(filter)),
                    ArgumentType.Literal("maps"), filter);
            addSyntax((s, c) -> showManager(s, "Lua filesystems", library.getLuaFileSystems(), c.get(filter)),
                    ArgumentType.Literal("lua"), filter);
        }

        private void sendUsage(CommandSender sender) {
            sender.sendMessage(Component.text(
                    "Usage: /library <sources|tracks|maps|lua|all> [filter]", NamedTextColor.RED));
        }

        private void showSources(CommandSender sender, TrackLibrary library) {
            Map<String, TrackSource> sources = library.getSources();

            if (sources.isEmpty()) {
                sender.sendMessage(Component.text("No sources registered.", NamedTextColor.YELLOW));
                return;
            }

            sender.sendMessage(Component.text("Sources (" + sources.size() + "):", HEAD));
            new TreeMap<>(sources).forEach((id, source) -> sender.sendMessage(
                    Component.text(" - " + id + " -> " + source.getClass().getSimpleName(), BODY)));
        }

        private void showAll(CommandSender sender, TrackLibrary library) {
            showSources(sender, library);
            showManager(sender, "Tracks", library.getTracks(), "");
            showManager(sender, "Maps", library.getMaps(), "");
            showManager(sender, "Lua filesystems", library.getLuaFileSystems(), "");
        }

        private <R extends ResourceManager.ResourceLike> void showManager(
                CommandSender sender, String title, ResourceManager<IntrinsicId, R> mgr, String filter
        ) {
            var snap = mgr.snapshot();
            String f = filter.toLowerCase();

            var rows = snap.entrySet().stream()
                    .filter(e -> f.isEmpty() || e.getKey().id().toLowerCase().contains(f))
                    .sorted(Comparator.comparing(e -> e.getKey().id()))
                    .toList();

            if (rows.isEmpty()) {
                sender.sendMessage(Component.text(
                        "No " + title.toLowerCase() + " loaded" + (f.isEmpty() ? "." : " matching '" + filter + "'."),
                        NamedTextColor.YELLOW));
                return;
            }

            int refs = rows.stream().mapToInt(e -> e.getValue().refs()).sum();
            sender.sendMessage(Component.text("%s (%d, %d refs total):".formatted(
                    title, rows.size(), refs), HEAD));

            for (var e : rows) {
                IntrinsicId id = e.getKey();
                R resource = e.getValue().resource();

                sender.sendMessage(Component.text(" - %s [%s] refs=%d %s [%s]".formatted(
                        id.shortName(),
                        id.isUnique() ? "unique" : "intrinsic",
                        e.getValue().refs(),
                        status(resource),
                        resource.getClass().getSimpleName()), BODY));
            }
        }

        private static String status(Object resource) {
            if (resource instanceof CompletableResource<?> cr) {
                if (!cr.isDone()) return "pending";
                return cr.isCompletedExceptionally() ? "FAILED" : "ready";
            }
            return "n/a";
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
