package io.gitlab.icestom.icestom.instance.proxy;

import io.gitlab.icestom.icestom.instance.TrackInstance;
import io.gitlab.icestom.icestom.track.converter.PositionConverter;
import io.gitlab.icestom.stomtrack.TrackFile;
import io.gitlab.icestom.stomtrack.type.Location;
import io.gitlab.icestom.tracklua.LuaFileSystem;
import io.gitlab.icestom.tracklua.TrackLuaHandle;
import io.gitlab.icestom.tracklua.WorldLuaHandle;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.UUID;

public class LuaTrackImpl implements TrackLuaHandle {

    private final WeakReference<TrackInstance> trackRef;
    private final WeakReference<LuaFileSystem> luaFileSystemRef;

    public LuaTrackImpl(TrackInstance trackInstance, LuaFileSystem luaFileSystemRef) {
        this.trackRef = new WeakReference<>(trackInstance);
        this.luaFileSystemRef = new WeakReference<>(luaFileSystemRef);
    }

    static <T> T unref(WeakReference<T> weak) {
        T v = weak.get();

        if (v == null) {
            throw new RuntimeException("Track has been cleaned up");
        }

        return v;
    }

    @Override
    public void teleportPlayer(UUID player, Location location) {
        TrackInstance trackInstance = unref(trackRef);

        Player instance = trackInstance.getPlayerByUuid(player);

        if (instance != null) instance.teleport(PositionConverter.fromLocation(location));
    }

    @Override
    public List<UUID> getPlayers() {
        TrackInstance trackInstance = unref(trackRef);

        return trackInstance.getPlayers().stream().map(Entity::getUuid).toList();
    }

    public WorldLuaHandle getWorld() {
        TrackInstance trackInstance = unref(trackRef);

        return new LuaMutableTrackInstance(trackInstance);
    }

    // TODO: replace these 4 with something that stops tracklua from messing with the upstream IS implementations

    @Override
    public void subscribeTrigger(String tag) {
        TrackInstance trackInstance = unref(trackRef);

        trackInstance.subscribeTriggerId(tag);
    }

    @Override
    public void subscribeRegion(String tag) {
        TrackInstance trackInstance = unref(trackRef);

        trackInstance.subscribeRegionId(tag);
    }

    @Override
    public void unsubscribeTrigger(String tag) {
        TrackInstance trackInstance = unref(trackRef);

        trackInstance.unsubscribeTriggerId(tag);
    }

    @Override
    public void unsubscribeRegion(String tag) {
        TrackInstance trackInstance = unref(trackRef);

        trackInstance.unsubscribeRegionId(tag);
    }

    @Override
    public TrackFile getTrackFile() {
        TrackInstance trackInstance = unref(trackRef);

        return trackInstance.getTrack().getSource();
    }

    @Override
    public LuaFileSystem getFileSystem() {
        return unref(luaFileSystemRef);
    }
}
