package io.gitlab.icestom.icestom.entity;

import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.network.packet.client.play.ClientVehicleMovePacket;
import net.minestom.server.network.packet.server.play.EntityHeadLookPacket;
import net.minestom.server.network.packet.server.play.EntityRotationPacket;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class Boat extends Entity {

    private static final Logger log = LoggerFactory.getLogger(Boat.class);
    private final Map<Integer, Pos> lastSentView = new HashMap<>();

    static {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerPacketEvent.class, event -> {
            if (!(event.getPacket() instanceof ClientVehicleMovePacket packet)) return;

            Player player = event.getPlayer();

            if (player.getVehicle() instanceof Boat boat && boat.getPassengers().getFirst() == player) {
                boat.refreshPosition(packet.position(), false, true);
            }
        });
    }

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

    @Override
    public void tick(long time) {
        super.tick(time);

        lastSentView.keySet().removeIf(id -> getPassengers().stream().noneMatch(p -> p.getEntityId() == id));

        for (Entity passenger : getPassengers()) {
            if (!(passenger instanceof Player player)) continue;

            Pos view = player.getPosition();
            Pos last = lastSentView.put(player.getEntityId(), view);
            if (last != null && last.sameView(view)) continue;

            player.sendPacketsToViewers(
                    new EntityHeadLookPacket(player.getEntityId(), view.yaw()),
                    new EntityRotationPacket(player.getEntityId(), view.yaw(), view.pitch(), player.isOnGround())
            );
        }
    }
}
