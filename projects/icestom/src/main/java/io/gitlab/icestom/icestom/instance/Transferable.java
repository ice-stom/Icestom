package io.gitlab.icestom.icestom.instance;

import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

public interface Transferable extends PlayerHolder {
    void acceptTransfer(Player player);

    Instance getTransferDestination();
}
