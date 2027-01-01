package io.gitlab.icestom.icestom.event;

import io.gitlab.icestom.icestom.IceStom;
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

public abstract class IceStomEvent<Participant extends EventParticipant> {
    private final UUID id = UUID.randomUUID();

    private final List<EventStage> stages = new ArrayList<>();
    private final List<StageView> views = new ArrayList<>();

    protected final CompletableFuture<CompletableFuture<EventStage.WorkSet>> futureWorkSetFuture = new CompletableFuture<>();

    public IceStomEvent() {}

    protected void addStage(EventStage stage) {
        stages.add(stage);
    }

    protected void addView(StageView view) { views.add(view); }

    public Set<Player> getPlayers() {
        return stages.stream()
                .flatMap(stage -> stage.getPlayers().stream())
                .collect(Collectors.toSet());
    }

    public UUID getId() {
        return id;
    }

    public boolean isRunning() {
        return futureWorkSetFuture.isDone();
    }

    public void cleanup() {
        futureWorkSetFuture.join().completeExceptionally(new EventCancelledException());

        stages.forEach(stage -> {
            SpawnInstance spawnInstance = IceStom.getInstance().getSpawnInstance();

            stage.getPlayers().forEach(player -> {
                player.setInstance((Instance) spawnInstance);
            });

            stage.cleanup();
        });

        views.forEach(stageView -> {
            SpawnInstance spawnInstance = IceStom.getInstance().getSpawnInstance();

            stageView.getPlayers().forEach(player -> {
                player.setInstance((Instance) spawnInstance);
            });

            stageView.cleanup();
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
