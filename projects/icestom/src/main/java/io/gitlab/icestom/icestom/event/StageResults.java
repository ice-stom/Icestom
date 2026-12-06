package io.gitlab.icestom.icestom.event;

import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.util.TextFormatter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.translation.Argument;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public record StageResults(String name, List<Result<EventParticipant>> results, boolean isFinal) {

    public @Nullable Result<EventParticipant> find(String username) {
        return results.stream()
                .filter(result -> result.getParticipant().getCurrentPlayer().getUsername().equalsIgnoreCase(username))
                .findFirst()
                .orElse(null);
    }

    public boolean hasLaps() {
        return results.stream().anyMatch(result -> result.get(Result.COMPLETED_LAPS) != null);
    }

    public List<Component> format() {
        List<Component> lines = new ArrayList<>();

        lines.add(Component.translatable(isFinal ? "event.results.final" : "event.results.stage", Argument.component("name", Component.text(name))));

        @Nullable Result<EventParticipant> fastest = null;
        long fastestTime = Long.MAX_VALUE;

        for (Result<EventParticipant> result : results) {
            @Nullable Long best = bestLap(result);

            if (best != null && best < fastestTime) {
                fastest = result;
                fastestTime = best;
            }
        }

        if (fastest != null) {
            lines.add(Component.translatable("event.results.fastest_lap",
                    Argument.component("time", TextFormatter.getTime(fastestTime)),
                    Argument.component("player", fastest.getParticipant().getName())
            ));
        }

        for (int i = 0; i < results.size(); i++) lines.add(row(i + 1, results.get(i)));

        return lines;
    }

    public List<Component> formatDriver(Result<EventParticipant> result) {
        List<Component> lines = new ArrayList<>();

        lines.add(Component.translatable("event.results.driver.title",
                Argument.component("player", result.getParticipant().getName()),
                Argument.component("name", Component.text(name))
        ));
        lines.add(Component.translatable("event.results.driver.position", Argument.component("position", Component.text(results.indexOf(result) + 1))));

        if (result.get(Result.START_POSITION) instanceof Integer start) {
            lines.add(Component.translatable("event.results.driver.start_position", Argument.component("position", Component.text(start))));
        }

        @Nullable Long best = bestLap(result);
        if (best != null) lines.add(Component.translatable("event.results.driver.fastest_lap", Argument.component("time", TextFormatter.getTime(best))));

        List<Long> laps = lapTimes(result);
        List<?> pitLaps = result.get(Result.PIT_LAPS) instanceof List<?> list ? list : List.of();

        for (int lap = 1; lap <= laps.size(); lap++) {
            long time = laps.get(lap - 1);

            lines.add(Component.translatable("event.results.driver.lap",
                    Argument.component("lap", Component.text(lap)),
                    Argument.component("time", TextFormatter.getTime(time)),
                    Argument.component("fastest", Component.text(best != null && time == best ? " (F)" : "")),
                    Argument.component("pit", Component.text(pitLaps.contains(lap) ? " (P)" : ""))
            ));
        }

        return lines;
    }

    private static Component row(int position, Result<EventParticipant> result) {
        Component player = result.getParticipant().getName();

        if (result.get(Result.FINISH_TIME) instanceof Long time) {
            return Component.translatable("event.results.row.race",
                    Argument.component("position", Component.text(position)),
                    Argument.component("player", player),
                    Argument.component("laps", Component.text(lapTimes(result).size())),
                    Argument.component("time", TextFormatter.getTime(time))
            );
        }

        if (result.get(Result.FINISHED) != null) {
            return Component.translatable("event.results.row.unfinished",
                    Argument.component("position", Component.text(position)),
                    Argument.component("player", player),
                    Argument.component("status", Component.text(Boolean.TRUE.equals(result.get(Result.DISQUALIFIED)) ? "DSQ" : "DNF"))
            );
        }

        if (result.get(Result.COMPLETED_LAPS) != null) {
            return Component.translatable("event.results.row.qualifying",
                    Argument.component("position", Component.text(position)),
                    Argument.component("player", player),
                    Argument.component("time", result.get(Result.QUALIFYING_TIME) instanceof Long time ? TextFormatter.getTime(time) : Component.text("-"))
            );
        }

        return Component.translatable("event.results.row.plain",
                Argument.component("position", Component.text(position)),
                Argument.component("player", player)
        );
    }

    private static List<Long> lapTimes(Result<EventParticipant> result) {
        if (!(result.get(Result.LAP_TIMES) instanceof List<?> list)) return List.of();

        return list.stream().map(Long.class::cast).toList();
    }

    private static @Nullable Long bestLap(Result<EventParticipant> result) {
        return lapTimes(result).stream().min(Long::compare).orElse(null);
    }
}
