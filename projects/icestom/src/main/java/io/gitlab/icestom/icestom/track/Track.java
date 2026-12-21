package io.gitlab.icestom.icestom.track;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.track.colliders.CrossCollider;
import io.github.openboatutils.protocol.channels.OBUSettingsPacket;
import io.gitlab.icestom.icestom.track.colliders.InsideCollider;
import io.gitlab.icestom.icestom.track.converter.*;
import io.gitlab.icestom.icestom.track.library.CompletableResource;
import io.gitlab.icestom.icestom.track.library.TrackLibrary;
import io.gitlab.icestom.icestom.track.library.VirtualTrackInstance;
import io.gitlab.icestom.icestom.track.library.source.TrackSource;
import io.gitlab.icestom.icestom.util.IntrinsicId;
import io.gitlab.icestom.icestom.util.ResourceManager;
import io.gitlab.icestom.stomtrack.EnvironmentFile;
import io.gitlab.icestom.stomtrack.TrackFile;
import io.gitlab.icestom.tracklua.LuaFileSystem;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.registry.DynamicRegistry;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.world.DimensionType;
import org.intellij.lang.annotations.Subst;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

public class Track {

    private static final Logger log = LoggerFactory.getLogger(Track.class);

    private final String id;
    private final Component name;
    private final boolean looped;
    private final Pos spawnLocation;
    private final Map<CrossCollider, Integer> checkpoints;
    private final List<Pos> gridLocations;
    private final Map<String, String> tags;
    private final List<OBUSettingsPacket> openBoatUtilsPackets;
    private final Map<InsideCollider, Set<String>> regions;
    private final Map<CrossCollider, Set<String>> triggers;
    private final Map<String, Pos> locations;

    private final Map<Integer, List<CrossCollider>> checkpoint_lookup = new HashMap<>();

    private final TrackFile trackFile;

    private final Supplier<ResourceManager<IntrinsicId, CompletableResource<VirtualTrackInstance>>.Ticket> mapTicketSupplier;
    private @Nullable ResourceManager<IntrinsicId, CompletableResource<VirtualTrackInstance>>.Ticket mapTicket = null;

    private final Supplier<ResourceManager<IntrinsicId, CompletableResource<Optional<LuaFileSystem>>>.Ticket> luaTicketSupplier;
    private @Nullable ResourceManager<IntrinsicId, CompletableResource<Optional<LuaFileSystem>>>.Ticket luaTicket = null;

    private final int wrapIndex;

    Track(
            TrackFile trackFile,
            Supplier<ResourceManager<IntrinsicId, CompletableResource<VirtualTrackInstance>>.Ticket> mapTicketSupplier,
            Supplier<ResourceManager<IntrinsicId, CompletableResource<Optional<LuaFileSystem>>>.Ticket> luaTicketSupplier
    ) {
        this.trackFile = trackFile;

        this.mapTicketSupplier = mapTicketSupplier;
        this.luaTicketSupplier = luaTicketSupplier;

        this.id = trackFile.getId();
        this.name = trackFile.getName();
        this.looped = trackFile.isLooped();
        this.tags = trackFile.getTags();
        this.spawnLocation = PositionConverter.fromLocation(trackFile.getSpawnLocation());
        this.checkpoints = CheckpointConverter.fromCheckpointDef(trackFile.getCheckpoints());
        this.gridLocations = trackFile.getGrid().stream().map(PositionConverter::fromLocation).toList();
        this.openBoatUtilsPackets = trackFile.getOpenBoatUtils();
        this.regions = RegionConverter.fromRegionDef(trackFile.getRegions());
        this.triggers = TriggerConverter.fromTriggerDef(trackFile.getTriggers());
        this.locations = LocationConverter.fromLocationDef(trackFile.getLocations());

        for (Map.Entry<CrossCollider, Integer> entry : checkpoints.entrySet()) {
            CrossCollider checkpoint = entry.getKey();
            int index = entry.getValue();

            List<CrossCollider> checkpoints = checkpoint_lookup.computeIfAbsent(index, _ -> new ArrayList<>());

            checkpoints.add(checkpoint);
        }

        wrapIndex = checkpoints.values().stream().max(Integer::compareTo).orElse(-1) + 1;
    }

    public static CompletableResource<Track> eventually(
            ResourceManager<TrackLibrary.LoadTarget, TrackSource.LoadContext>.Ticket ticket,
            Supplier<ResourceManager<IntrinsicId, CompletableResource<VirtualTrackInstance>>.Ticket> mapTicketSupplier,
            Supplier<ResourceManager<IntrinsicId, CompletableResource<Optional<LuaFileSystem>>>.Ticket> luaTicketSupplier
    ) {
        final TrackLibrary.LoadTarget target = ticket.id();

        CompletableResource<Track> resource = new CompletableResource<>();

        target.source().loadTrackFile(ticket.resource(), target.target()).thenApply(trackFile -> new Track(
                trackFile,
                mapTicketSupplier,
                luaTicketSupplier
        )).thenAccept(resource::complete);

        return resource;
    }

    public int getHighestCheckpoint() {
        return wrapIndex;
    }

    public int wrapCheckpointIndex(int checkpoint) {
        return checkpoint % wrapIndex;
    }

    public boolean isLastCheckpoint(int checkpoint) {
        int idx = wrapCheckpointIndex(looped ? checkpoint : checkpoint + 1);
        return idx == 0;
    }

    public TrackFile getSource() {
        return trackFile;
    }

    public @Subst(IceStom.NAMESPACE) @NonNull String getId() { return id; }

    public @NonNull Component getName() { return name; }

    public boolean isLooped() { return looped; }

    public @NonNull Pos getSpawnLocation() { return spawnLocation; }

    public @NonNull Map<CrossCollider, Integer> getCheckpoints() { return checkpoints; }

    public @NonNull List<Pos> getGridLocations() {
        return gridLocations;
    }

    public @NonNull List<OBUSettingsPacket> getOpenBoatUtilsPackets() {
        return openBoatUtilsPackets;
    }

    public @NonNull List<CrossCollider> getCheckpoints(int index) {
        return checkpoint_lookup.getOrDefault(index, List.of());
    }

    public Map<String, String> getTags() { return tags; }

    public Map<InsideCollider, Set<String>> getRegions() { return regions; }

    public Map<CrossCollider, Set<String>> getTriggers() { return triggers; }

    public Map<String, Pos> getLocations() { return locations; }

    public CompletableFuture<VirtualTrackInstance> getMap() {
        if (mapTicket == null) {
            mapTicket = mapTicketSupplier.get();
        }

        return mapTicket.resource();
    }

    public CompletableFuture<Optional<LuaFileSystem>> getLuaFileSystem() {
        if (luaTicket == null) {
            luaTicket = luaTicketSupplier.get();
        }

        return luaTicket.resource();
    }

    public static RegistryKey<DimensionType> getDimensionKey(EnvironmentFile environmentFile) {

        DynamicRegistry<DimensionType> registry = MinecraftServer.getDimensionTypeRegistry();

        @Subst("d00000000") String value = "d" + Objects.hash(
                environmentFile.getAmbientLight(),
                environmentFile.getNetherLight(),
                environmentFile.getMinY(),
                environmentFile.getHeight(),
                environmentFile.getSkybox(),
                environmentFile.getVersion()
        );

        Key key = Key.key(IceStom.NAMESPACE, value);

        @Nullable RegistryKey<DimensionType> pre_existing = registry.getKey(key);

        if (pre_existing != null) return pre_existing;

        DimensionType.Builder builder = DimensionType.builder();

        builder.minY(environmentFile.getMinY());
        builder.height(environmentFile.getHeight());
        builder.logicalHeight(environmentFile.getHeight());
        builder.skybox(switch (environmentFile.getSkybox()) {
            case OVERWORLD -> DimensionType.Skybox.OVERWORLD;
            case END -> DimensionType.Skybox.END;
            case NONE -> DimensionType.Skybox.NONE;
        });
        builder.ambientLight(environmentFile.getAmbientLight());
        builder.cardinalLight(environmentFile.getNetherLight() ? DimensionType.CardinalLight.NETHER : DimensionType.CardinalLight.DEFAULT);

        try {
            return MinecraftServer.getDimensionTypeRegistry()
                    .register(key, builder.build());
        } catch (UnsupportedOperationException e) {
            log.warn("Couldn't find a suitable dimension type candidate for target. (maybe preload failed?)");
            return DimensionType.OVERWORLD;
        }
    }
}
