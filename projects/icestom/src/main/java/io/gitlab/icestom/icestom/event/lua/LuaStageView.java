package io.gitlab.icestom.icestom.event.lua;

import io.gitlab.icestom.icestom.event.EventSpectator;
import io.gitlab.icestom.icestom.event.StageView;
import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaWeakProxy;

import java.util.List;

public class LuaStageView extends LuaWeakProxy<StageView> {

    private final LuaEvent<?> event;

    protected LuaStageView(StageView view, LuaEvent<?> event) {
        super(view);
        this.event = event;
    }

    @LuaMethod("begin")
    public void begin(List<EventSpectator> spectators) {
        unwrap().begin(spectators);
    }

    @LuaMethod("stop")
    public List<EventSpectator> stop() {
        return unwrap().cleanup();
    }
}
