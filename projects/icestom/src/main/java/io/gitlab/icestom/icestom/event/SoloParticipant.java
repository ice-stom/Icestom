package io.gitlab.icestom.icestom.event;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class SoloParticipant implements EventParticipant {

    private final UUID player;
    private final Component name;

    private final Map<Key, Object> stats = new HashMap<>();

    // TODO: offline constructor?

    public SoloParticipant(Player player) {
        this.player = player.getUuid();
        this.name = player.getName();
    }

    @Override
    public UUID getUuid() {
        return player;
    }

    @Override
    public Component getName() {
        return name;
    }

    @Override
    public Player getCurrentPlayer() {
        return MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(player);
    }

    @Override
    public List<UUID> getPlayers() {
        return List.of(player);
    }

    @Override
    public void recordStat(Key key, Object value) {
        stats.put(key, value);
    }
}
