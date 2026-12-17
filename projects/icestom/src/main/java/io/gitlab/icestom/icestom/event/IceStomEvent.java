package io.gitlab.icestom.icestom.event;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.instance.SpawnInstance;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

public abstract class IceStomEvent<Participant extends EventParticipant> implements EventStage {
    private final UUID id = UUID.randomUUID();

    private final List<EventStage> stages = new ArrayList<>();

    protected final CompletableFuture<CompletableFuture<List<Result<EventParticipant>>>> futureResultsFuture = new CompletableFuture<>();

    public IceStomEvent() {}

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
    public void acceptTransfer(Player player) {}

    @Override
    public void release(Player player) {}

    public UUID getId() {
        return id;
    }

    public boolean isRunning() {
        return futureResultsFuture.isDone();
    }

    @Override
    public void cleanup() {
        futureResultsFuture.join().completeExceptionally(new EventCancelledException());

        stages.forEach(stage -> {
            SpawnInstance spawnInstance = IceStom.getInstance().getSpawnInstance();

            stage.getPlayers().forEach(player -> {
                player.setInstance((Instance) spawnInstance);
            });

            stage.cleanup();
        });
    }

    public List<EventStage> getLoadedStages() {
        return stages;
    }

    public static class EventCancelledException extends RuntimeException {
        public EventCancelledException() {
            super("Event cancelled");
        }
    }
}
