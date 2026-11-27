package io.gitlab.icestom.icestom.event;

import net.minestom.server.entity.Player;

public interface Quittable {
    boolean quit(Player player);
}
