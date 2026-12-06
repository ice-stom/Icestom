package io.gitlab.icestom.icestom.stages.qualifying.event;

import io.gitlab.icestom.icestom.stages.qualifying.QualifyingStage;
import io.gitlab.icestom.icestom.timetrial.event.TimeTrialInstanceEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public record QualifyingLapCompletedEvent(
        @NotNull QualifyingStage instance,
        QualifyingStage.Qualifier qualifier,
        long time,
        @Nullable Long previousFastest,
        boolean finished
) implements TimeTrialInstanceEvent {

    @Override
    public @NotNull QualifyingStage getInstance() {
        return instance;
    }

    public boolean isFastestLap() {
        return previousFastest == null || time < previousFastest;
    }
}
