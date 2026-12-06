package io.gitlab.icestom.icestom.event.lua;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.event.IceStomEvent;
import io.gitlab.icestom.icestom.event.Result;
import io.gitlab.icestom.lua.LuaMethod;

import java.util.List;

public class LuaStage {

    private final IceStomEvent<?> event;
    private final EventStage stage;

    LuaStage(IceStomEvent<?> event, EventStage stage) {
        this.event = event;
        this.stage = stage;
    }

    @LuaMethod("get_key")
    public String getKey() {
        return IceStom.getInstance().getStageRegistry().getKey(getClass()).toString();
    }

    @LuaMethod("begin")
    public LuaStageFuture begin(List<Result<EventParticipant>> results) {
        return new LuaStageFuture(event.beginStage(stage, results));
    }
}
