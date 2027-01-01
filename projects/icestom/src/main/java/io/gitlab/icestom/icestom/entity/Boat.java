package io.gitlab.icestom.icestom.entity;

import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.Chunk;
import net.minestom.server.network.packet.client.play.ClientVehicleMovePacket;
import net.minestom.server.network.packet.server.play.EntityHeadLookPacket;
import net.minestom.server.network.packet.server.play.EntityRotationPacket;
import net.minestom.server.utils.PacketViewableUtils;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class Boat extends Entity {

    public Boat(Key type) {
        if (!type.namespace().equals(Key.MINECRAFT_NAMESPACE)) {
            /* Should probably check that it is actually a boat but oh well, this should catch anyone failing to rewrite the key in a custom handler */
            throw new RuntimeException("Invalid boat type " + type);
        }

        EntityType entityType = EntityType.fromKey(type);

        if (entityType == null) {
            throw new RuntimeException("Unknown boat type " + type);
        }

        super(entityType);

        hasPhysics = false;
    }

    @Override
    @SuppressWarnings("UnstableApiUsage")
    public void updateNewViewer(@NotNull Player player) {
        super.updateNewViewer(player);
        player.sendPacket(this.getPassengersPacket());
    }

    @Override
    public void remove() {
        getPassengers().forEach(this::removePassenger);

        sendPacketToViewers(this.getPassengersPacket());

        super.remove();
    }

    @Override
    protected void movementTick() {}
}
