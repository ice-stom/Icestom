package io.gitlab.icestom.tracklua.userdata;

import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaWeakProxy;
import io.gitlab.icestom.stomtrack.TrackFile;
import io.gitlab.icestom.stomtrack.type.Location;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

public class TrackDataProxy extends LuaWeakProxy<TrackFile> {

    protected TrackDataProxy(TrackFile trackFile) {
        super(trackFile);
    }

    @LuaMethod("id")
    public @NotNull String getId() {
        return unwrap().getId();
    }

    @LuaMethod("looped")
    public boolean isLooped() {
        return unwrap().isLooped();
    }

    @LuaMethod("spawn_location")
    public @NotNull LocationWrapper getSpawnLocation() {
        return new LocationWrapper(unwrap().getSpawnLocation());
    }

    @LuaMethod("grid")
    public @NotNull List<LocationWrapper> getGrid() {
        return unwrap().getGrid().stream().map(LocationWrapper::new).toList();
    };

    @LuaMethod("location")
    public @Nullable LocationWrapper getLocation(String name) {
        Location location = unwrap().getLocations().get(name);
        return location == null ? null : new LocationWrapper(location);
    }

    @LuaMethod("tags")
    public @NotNull Map<String, String> getTags() {
        return unwrap().getTags();
    }
}
