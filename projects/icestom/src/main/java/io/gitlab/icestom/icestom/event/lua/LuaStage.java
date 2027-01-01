package io.gitlab.icestom.icestom.event.lua;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.EventParticipant;
import io.gitlab.icestom.icestom.event.EventSpectator;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaWeakProxy;
import io.gitlab.icestom.lua.LuaWrapper;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;

public class LuaStage extends LuaWeakProxy<EventStage> {

    private final LuaEvent<?> event;

    protected LuaStage(EventStage instance, LuaEvent<?> event) {
        super(instance);

        this.event = event;
    }

    @LuaMethod("get_key")
    public String getKey() {
        return IceStom.getInstance().getStageRegistry().getKey(unwrap().getClass()).toString();
    }

    @LuaMethod("begin")
    public LuaStageFuture begin(List<EventParticipant> participants, List<EventSpectator> spectators, Map<String, Object> props) {
        return new LuaStageFuture(event, event.beginStage(unwrap(), new EventStage.WorkSet(participants, spectators, props)));
    }

    @LuaMethod("destroy")
    public void destroy() {
        unwrap().cleanup();
        // TODO: drop this from event?
    }
}