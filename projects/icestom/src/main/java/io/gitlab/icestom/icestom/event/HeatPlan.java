package io.gitlab.icestom.icestom.event;

import io.gitlab.icestom.icestom.event.stage.InvalidStageArgumentsException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

public record HeatPlan(int size, int count, String split, boolean lastFirst, int promote) {

    public static final String FILL = "fill";
    public static final String EVEN = "even";
    public static final String ZIPPER = "zipper";

    public static final String FIRST_TO_LAST = "first_to_last";
    public static final String LAST_TO_FIRST = "last_to_first";

    public HeatPlan {
        if (size < 0) throw new InvalidStageArgumentsException("'heat_size' is < 0");
        if (count < 0) throw new InvalidStageArgumentsException("'heats' is < 0");
        if (promote < 0) throw new InvalidStageArgumentsException("'promote' is < 0");
        if (!List.of(FILL, EVEN, ZIPPER).contains(split)) throw new InvalidStageArgumentsException("Unknown 'heat_split' '" + split + "'");

        if (split.equals(FILL) && size > 0 && promote >= size) {
            throw new InvalidStageArgumentsException("'promote' must be smaller than 'heat_size'");
        }
    }

    public static HeatPlan of(Map<String, Object> options) {
        if (!(options.getOrDefault("heat_split", FILL) instanceof String split)) throw new InvalidStageArgumentsException("'heat_split' isn't a string");
        if (!(options.getOrDefault("heat_order", FIRST_TO_LAST) instanceof String order)) throw new InvalidStageArgumentsException("'heat_order' isn't a string");
        if (!order.equals(FIRST_TO_LAST) && !order.equals(LAST_TO_FIRST)) throw new InvalidStageArgumentsException("Unknown 'heat_order' '" + order + "'");

        return new HeatPlan(number(options, "heat_size"), number(options, "heats"), split, order.equals(LAST_TO_FIRST), number(options, "promote"));
    }

    private static int number(Map<String, Object> options, String key) {
        if (!(options.getOrDefault(key, 0d) instanceof Number value)) throw new InvalidStageArgumentsException("'" + key + "' isn't a number");

        return value.intValue();
    }

    public <T> List<List<T>> assign(List<T> seeded) {
        int n = seeded.size();
        int heats = heatCount(n);

        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < heats; i++) out.add(new ArrayList<>());

        if (split.equals(ZIPPER)) {
            for (int i = 0; i < n; i++) out.get(i % heats).add(seeded.get(i));
            return out;
        }

        boolean fill = split.equals(FILL) && size > 0;

        for (int i = 0, from = 0; i < heats; i++) {
            int take = i == heats - 1 ? n - from
                    : fill ? Math.min(seats(i, heats), n - from)
                    : Math.ceilDiv(n - from, heats - i);

            out.get(i).addAll(seeded.subList(from, from + take));
            from += take;
        }

        return out;
    }

    private int heatCount(int drivers) {
        if (count > 0) return count;
        if (size == 0) return 1;
        if (!split.equals(FILL)) return Math.max(1, Math.ceilDiv(drivers, size));

        int heats = 1;
        while (heats * size - promote * (heats - 1) < drivers) heats++;

        return heats;
    }

    private int seats(int heat, int heats) {
        return promote > 0 && heat != runOrder(heats).getFirst() ? size - promote : size;
    }

    public List<Integer> runOrder(int heats) {
        List<Integer> order = IntStream.range(0, heats).boxed().toList();

        return lastFirst ? order.reversed() : order;
    }

    public List<Integer> rankOrder(int heats) {
        return promote > 0 ? runOrder(heats).reversed() : IntStream.range(0, heats).boxed().toList();
    }
}
