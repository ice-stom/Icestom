package io.gitlab.icestom.tracklua.userdata;

import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaWeakProxy;
import io.gitlab.icestom.tracklua.LuaTrackHandle;

public class TrackProxy extends LuaWeakProxy<LuaTrackHandle> {

    public TrackProxy(LuaTrackHandle luaTrackHandle) {
        super(luaTrackHandle);
    }

    @LuaMethod("data")
    public TrackDataProxy getData() {
        return new TrackDataProxy(unwrap().getTrackFile());
    }

    @LuaMethod("world")
    public WorldProxy getWorld() {
        return new WorldProxy(unwrap().getWorld());
    }

    @LuaMethod("subscribe_trigger")
    public void subscribeTrigger(String tag) {
        unwrap().subscribeTrigger(tag);
    }

    @LuaMethod("subscribe_region")
    public void subscribeRegion(String tag) {
        unwrap().subscribeRegion(tag);
    }

    @LuaMethod("unsubscribe_trigger")
    public void unsubscribeTrigger(String tag) {
        unwrap().unsubscribeTrigger(tag);
    }

    @LuaMethod("unsubscribe_region")
    public void unsubscribeRegion(String tag) {
        unwrap().unsubscribeRegion(tag);
    }
}
