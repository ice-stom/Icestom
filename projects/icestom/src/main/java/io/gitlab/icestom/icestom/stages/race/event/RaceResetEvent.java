package io.gitlab.icestom.icestom.stages.race.event;

import io.gitlab.icestom.icestom.stages.race.RaceStage;
import org.jetbrains.annotations.NotNull;

public class RaceResetEvent implements RaceEvent {

    private final @NotNull RaceStage instance;

    public RaceResetEvent(@NotNull RaceStage instance) {
        this.instance = instance;
    }

    @Override
    public @NotNull RaceStage getInstance() {
        return instance;
    }
}
