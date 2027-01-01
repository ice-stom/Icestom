package io.gitlab.icestom.icestom.instance;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

public interface Spawn extends Transferable, Resettable {
    Pos spawnLocation(Player player);

    default void resetPlayer(Player player) {
        player.teleport(spawnLocation(player));
    }

    @Override
    default void acceptTransfer(Player player) {
        player.setRespawnPoint(spawnLocation(player));
        resetPlayer(player);
    }

    @Override
    default void release(Player player) {
    }
}
