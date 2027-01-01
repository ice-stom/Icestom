package io.gitlab.icestom.icestom.event.lua;

import io.gitlab.icestom.icestom.event.EventParticipant;
import io.gitlab.icestom.icestom.event.EventSpectator;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaTuple;
import io.gitlab.icestom.lua.LuaTupleReturn;

import java.util.concurrent.CompletableFuture;

public class LuaStageFuture {

    private final CompletableFuture<EventStage.WorkSet> future;

    private final LuaEvent<?> event;

    LuaStageFuture(LuaEvent<?> event, CompletableFuture<EventStage.WorkSet> future) {
        this.event = event;
        this.future = future;
    }

    @LuaMethod
    @LuaTupleReturn("({ EventParticipant }, { EventSpectator }, { [string]: any })")
    public LuaTuple join() {
        EventStage.WorkSet set = event.await(future);

        return LuaTuple.of(
                LuaTuple.typedList(EventParticipant.class, set.participants()),
                LuaTuple.typedList(EventSpectator.class, set.spectators()),
                set.props()
        );
    }
}