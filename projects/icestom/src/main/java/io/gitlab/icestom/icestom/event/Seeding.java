package io.gitlab.icestom.icestom.event;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.timetrial.lap.TimeTrialResult;

import java.util.*;
import java.util.function.Function;

public final class Seeding {

    public static final String KEEP = "results";
    public static final String TIME_TRIAL = "time_trial";
    public static final String RANDOM = "random";

    private Seeding() {}

    public static <T> List<T> seed(List<T> items, Function<T, UUID> player, String mode, String trackId) {
        List<T> out = new ArrayList<>(items);

        switch (mode) {
            case KEEP -> {}
            case RANDOM -> Collections.shuffle(out);
            case TIME_TRIAL -> {
                Map<T, Long> times = new HashMap<>();

                for (T item : items) {
                    TimeTrialResult best = IceStom.getInstance().getTimetrialDatabase().getBestAttempt(player.apply(item), trackId);

                    if (best != null) times.put(item, best.getTime());
                }

                out.sort(Comparator.comparing(times::get, Comparator.nullsLast(Comparator.naturalOrder())));
            }
            default -> throw new IllegalArgumentException("Unknown seeding '" + mode + "'");
        }

        return out;
    }

    public static <T> List<T> reverse(List<T> items, int percent) {
        List<T> out = new ArrayList<>(items);
        int count = Math.clamp((long) items.size() * percent / 100, 0, items.size());

        Collections.reverse(out.subList(0, count));

        return out;
    }
}
