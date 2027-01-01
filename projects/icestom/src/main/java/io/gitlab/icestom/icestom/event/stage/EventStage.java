package io.gitlab.icestom.icestom.event.stage;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.EventParticipant;
import io.gitlab.icestom.icestom.event.EventSpectator;
import io.gitlab.icestom.icestom.instance.Transferable;
import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionManager;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface EventStage extends Transferable {

    String getStageName();

    CompletableFuture<WorkSet> begin(WorkSet workSet);

    void cleanup();

    default void teleportParticipants(WorkSetView workSetView) {
        ConnectionManager connectionManager = MinecraftServer.getConnectionManager();

        Instance instance = getTransferDestination();

        for (EventSpectator spectator : workSetView.spectators()) {
            Player player = connectionManager.getOnlinePlayerByUuid(spectator.getPlayer());

            if (player == null) continue;

            scheduleTeleport(player, instance);
        }

        for (EventParticipant participant : workSetView.participants()) {
            for (UUID uuid : participant.getPlayers()) {
                Player player = connectionManager.getOnlinePlayerByUuid(uuid);

                if (player == null) continue;

                scheduleTeleport(player, instance);
            }
        }
    }

    private static void scheduleTeleport(Player player, Instance instance) {
        StageTeleportQueue.enqueue(player, instance);
    }

    static @NotNull CompletableFuture<? extends EventStage> makeStage(Key type, Map<String, Object> options) {
        var constructor = IceStom.getInstance().getStageRegistry().getConstructor(type);
        if (constructor == null) {
            return CompletableFuture.failedFuture(new StageNotFoundException("Failed to find stage with type " + type));
        }
        return constructor.apply(options);
    }

    interface WorkSetView {
        List<EventParticipant> participants();
        List<EventSpectator> spectators();
        Map<String, Object> props();
    }

    record WorkSet(
            List<EventParticipant> participants,
            List<EventSpectator> spectators,
            Map<String, Object> props
    ) implements WorkSetView {
            public WorkSet(WorkSetView view) {
                this(
                        List.copyOf(view.participants()),
                        List.copyOf(view.spectators()),
                        Map.copyOf(view.props())
                );
            }
    }
}
