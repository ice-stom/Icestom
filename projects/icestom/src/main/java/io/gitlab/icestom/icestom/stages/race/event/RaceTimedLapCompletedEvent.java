package io.gitlab.icestom.icestom.stages.race.event;

import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.stages.race.RaceStage;
import io.gitlab.icestom.icestom.timetrial.event.TimedLapResultSourceEvent;
import io.gitlab.icestom.icestom.timetrial.lap.TimedLap;
import io.gitlab.icestom.icestom.timetrial.lap.TimedLapResult;
import io.gitlab.icestom.icestom.timetrial.lap.TimedLapResultSource;
import org.jetbrains.annotations.NotNull;

public class RaceTimedLapCompletedEvent implements RaceEvent, TimedLapResultSourceEvent, RaceParticipantEvent {

    private final EventParticipant eventParticipant;
    private final TimedLap lap;
    private final RaceStage instance;
    private final boolean fastestLap;

    public RaceTimedLapCompletedEvent(EventParticipant eventParticipant, TimedLap timedLap, RaceStage instance, boolean fastestLap) {
        this.eventParticipant = eventParticipant;
        this.lap = timedLap;
        this.instance = instance;
        this.fastestLap = fastestLap;
    }

    public boolean isFastestLap() {
        return fastestLap;
    }

    @Override
    public EventParticipant getParticipant() {
        return eventParticipant;
    }

    @Override
    public TimedLap getLap() { return lap; }

    @Override
    public @NotNull RaceStage getInstance() {
        return instance;
    }

    @Override
    public TimedLapResultSource getResult() {
        return TimedLapResult.freeze(lap);
    }
}
