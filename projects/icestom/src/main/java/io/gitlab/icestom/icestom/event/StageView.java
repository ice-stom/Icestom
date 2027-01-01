package io.gitlab.icestom.icestom.event;

import io.gitlab.icestom.icestom.event.stage.EventStage;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.SharedInstance;
import net.minestom.server.network.ConnectionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class StageView extends SharedInstance {

    private final List<EventSpectator> spectators = new ArrayList<>();

    private boolean stopped = false;

    public StageView(EventStage[] stages) {
        InstanceContainer parent = null;

        for (EventStage eventStage : stages) {
            Instance instance = eventStage.getTransferDestination();
            if (!(instance instanceof SharedInstance shared)) throw new IllegalArgumentException("StageView can only be made on shared instances.");
            if (parent != null && parent != shared.getInstanceContainer()) throw new IllegalArgumentException("StageView stages must be sharing the same instance containter.");
            if (parent == null) parent = shared.getInstanceContainer();
        }

        if (parent == null) {
            throw new IllegalArgumentException("StageView be made of at least one stage");
        }

        super(UUID.randomUUID(), parent);
    }

    public void begin(List<EventSpectator> spectatorList) {
        MinecraftServer.getInstanceManager()
                .registerSharedInstance(this);

        ConnectionManager connectionManager = MinecraftServer.getConnectionManager();
        for (EventSpectator spectator : spectatorList) {
            spectators.add(spectator);

            Player player = connectionManager.getOnlinePlayerByUuid(spectator.getPlayer());

            if (player == null) continue;

            player.setInstance(this);
        }
    }

    @Override
    public void tick(long time) {
        super.tick(time);

        if (getPlayers().isEmpty() && stopped) {
            MinecraftServer.getInstanceManager()
                    .unregisterInstance(this);
        }
    }

    public List<EventSpectator> cleanup() {
        stopped = true;

        return spectators;
    }
}
