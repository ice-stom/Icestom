package io.gitlab.icestom.tracklua.userdata;

import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaWrapper;
import io.gitlab.icestom.stomtrack.TrackRegion;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NonNull;

import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

public class RegionWrapper extends LuaWrapper<TrackRegion> {
    private final List<String> tags;

    public RegionWrapper(@NotNull TrackRegion instance, List<String> tags) {
        super(instance::clone);
        this.tags = List.copyOf(tags);
    }

    @LuaMethod("tags")
    public List<String> getTags() {
        return tags;
    }
}
