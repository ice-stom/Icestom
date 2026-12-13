package io.gitlab.icestom.icestom.event;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.event.EventResultsEvent;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.instance.PlayerHolder;
import io.gitlab.icestom.icestom.instance.SpawnInstance;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

public abstract class IceStomEvent<Participant extends EventParticipant> implements EventStage {
    private final UUID id = UUID.randomUUID();

    private final String name;

    private final List<EventStage> stages = new ArrayList<>();

    private final EventCountdown countdown = new EventCountdown(this);

    private final List<StageResults> results = new CopyOnWriteArrayList<>();

    private final List<EventParticipant> pendingEntrants = new CopyOnWriteArrayList<>();

    protected final CompletableFuture<CompletableFuture<List<Result<EventParticipant>>>> futureResultsFuture = new CompletableFuture<>();

    public IceStomEvent(String name) {
        this.name = name;
    }

    protected void addStage(EventStage stage) {
        stages.add(stage);
    }

    @Override
    public Set<Player> getPlayers() {
        return stages.stream()
                .flatMap(stage -> stage.getPlayers().stream())
                .collect(Collectors.toSet());
    }

    @Override
    public void consume(Player player) {}

    @Override
    public void drop(Player player) {}

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public boolean isRunning() {
        return futureResultsFuture.isDone();
    }

    @Override
    public void cleanup() {
        countdown.stop();
        futureResultsFuture.join().completeExceptionally(new EventCancelledException());

        stages.forEach(stage -> {
            SpawnInstance spawnInstance = IceStom.getInstance().getSpawnInstance();

            stage.getPlayers().forEach(player -> {
                stage.drop(player);
                spawnInstance.consume(player);
            });

            stage.cleanup();
        });

        stages.clear();
    }

    public List<EventStage> getLoadedStages() {
        return stages;
    }

    public EventCountdown getCountdown() {
        return countdown;
    }

    public static boolean hasEnded(EventStage stage) {
        return stage instanceof Stateful<?> stateful && stateful.isEnded();
    }

    public @Nullable EventStage getCurrentStage() {
        for (EventStage stage : stages.reversed()) {
            if (stage instanceof Instance instance && instance.isRegistered() && !hasEnded(stage)) return stage;
        }

        return null;
    }

    public boolean queueEntrant(EventParticipant participant) {
        return !isQueued(participant.getUuid()) && pendingEntrants.add(participant);
    }

    public List<EventParticipant> getQueuedEntrants() {
        return List.copyOf(pendingEntrants);
    }

    public boolean dequeueEntrant(UUID participant) {
        return pendingEntrants.removeIf(pending -> pending.getUuid().equals(participant));
    }

    public boolean isQueued(UUID participant) {
        return pendingEntrants.stream().anyMatch(pending -> pending.getUuid().equals(participant));
    }

    protected List<Result<EventParticipant>> withPendingEntrants(List<Result<EventParticipant>> results) {
        if (pendingEntrants.isEmpty()) return results;

        List<Result<EventParticipant>> merged = new ArrayList<>(results);

        for (EventParticipant pending : List.copyOf(pendingEntrants)) {
            pendingEntrants.remove(pending);

            boolean entered = merged.stream().anyMatch(result -> result.getParticipant().getUuid().equals(pending.getUuid()));
            if (!entered) merged.add(new Result<>(pending));
        }

        return merged;
    }

    public CompletableFuture<List<Result<EventParticipant>>> beginStage(EventStage stage, List<Result<EventParticipant>> results) {
        if (stage instanceof LateJoinable) results = withPendingEntrants(results);

        CompletableFuture<List<Result<EventParticipant>>> future = stage.begin(results)
                .thenApply(finished -> {
                    if (stage.recordsResults()) recordResults(new StageResults(stage.getStageName(), finished, false));
                    return finished;
                });

        for (EventStage previous : stages) {
            if (previous == stage || !hasEnded(previous)) continue;

            for (Player player : Set.copyOf(previous.getPlayers())) {
                boolean entered = stage instanceof ParticipantStoreHolder holder && holder.getParticipants().isPlayerParticipating(player.getUuid());

                if (!entered) moveTo(stage, previous, player);
            }
        }

        return future;
    }

    public List<StageResults> getResults() {
        return results;
    }

    public @Nullable StageResults getResults(String name) {
        return results.stream().filter(stageResults -> stageResults.name().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    protected void recordResults(StageResults stageResults) {
        results.add(stageResults);

        MinecraftServer.getGlobalEventHandler().call(new EventResultsEvent(this, stageResults));

        if (!stageResults.isFinal() && !stageResults.hasLaps()) return;

        List<Component> lines = stageResults.format();
        for (Player player : getPlayers()) lines.forEach(player::sendMessage);
    }

    public boolean spectate(Player player) {
        @Nullable EventStage stage = getCurrentStage();

        if (stage == null || player.getInstance() == stage) return false;

        moveTo(stage, player.getInstance() instanceof PlayerHolder holder ? holder : null, player);
        return true;
    }

    private static void moveTo(EventStage stage, @Nullable PlayerHolder from, Player player) {
        if (from != null) from.drop(player);
        stage.consume(player);
    }

    public static class EventCancelledException extends RuntimeException {
        public EventCancelledException() {
            super("Event cancelled");
        }
    }
}
