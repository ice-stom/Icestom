package io.gitlab.icestom.icestom.event;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import net.kyori.adventure.key.Key;

import java.util.HashMap;
import java.util.Map;

public class Result<Participant extends EventParticipant> {
    public static final Key COMPLETED_LAPS = Key.key(IceStom.NAMESPACE, "completed_laps");
    public static final Key COMPLETED_PITS = Key.key(IceStom.NAMESPACE, "completed_pits");
    public static final Key LAP_TIMES = Key.key(IceStom.NAMESPACE, "lap_times");
    public static final Key PIT_LAPS = Key.key(IceStom.NAMESPACE, "pit_laps");
    public static final Key START_POSITION = Key.key(IceStom.NAMESPACE, "start_position");
    public static final Key FINISHED = Key.key(IceStom.NAMESPACE, "finished");
    public static final Key DISQUALIFIED = Key.key(IceStom.NAMESPACE, "disqualified");
    public static final Key FINISH_TIME = Key.key(IceStom.NAMESPACE, "finish_time");
    public static final Key QUALIFYING_TIME = Key.key(IceStom.NAMESPACE, "qualifying_time");
    private final Participant participant;

    private final Map<Key, Object> fields = new HashMap<>();

    public Result(Participant participant) {
        this.participant = participant;
    }

    public Participant getParticipant() {
        return participant;
    }

    public void set(Key key, Object value) {
        fields.put(key, value);
    }

    public Object get(Key key) {
        return fields.get(key);
    }
}
