package io.gitlab.icestom.tracklua.userdata;

import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaWrapper;
import io.gitlab.icestom.stomtrack.TrackTrigger;

import java.util.List;
import java.util.function.Supplier;

public class TriggerWrapper extends LuaWrapper<TrackTrigger> {
    private final List<String> tags;

    public TriggerWrapper(TrackTrigger trigger, List<String> tags) {
        super(trigger::clone);
        this.tags = tags;
    }

    @LuaMethod("tags")
    public List<String> getTags() {
        return tags;
    }
}
