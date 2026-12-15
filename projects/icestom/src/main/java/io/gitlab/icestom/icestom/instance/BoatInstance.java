package io.gitlab.icestom.icestom.instance;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.database.preference.PreferenceKey;
import io.gitlab.icestom.icestom.entity.Boat;
import io.gitlab.icestom.icestom.entity.GridBoatHolder;
import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import io.gitlab.icestom.icestom.entity.Rod;
import net.kyori.adventure.key.Key;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.SharedInstance;
import net.minestom.server.network.packet.client.play.ClientTeleportConfirmPacket;
import net.minestom.server.world.DimensionType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public abstract class BoatInstance extends SharedInstance {

    private static final Logger log = LoggerFactory.getLogger(BoatInstance.class);
    private final Map<Player, Boat> boats = new HashMap<>();
    private final Map<Boat, Rod> rods = new HashMap<>();

    public static final PreferenceKey<Key> BOAT_TYPE = IceStom.getInstance().getPreferenceRegistry().register(new PreferenceKey<>(
            Key.key(IceStom.NAMESPACE, "boat_type"),
            Key.class,
            Key.key("oak_boat")
    ));

    public static final PreferenceKey<Boolean> RODS = IceStom.getInstance().getPreferenceRegistry().register(new PreferenceKey<>(
            Key.key(IceStom.NAMESPACE, "rods"),
            Boolean.class,
            true
    ));

    public BoatInstance(UUID uuid, InstanceContainer instanceContainer) {
        super(uuid, instanceContainer);
        eventNode().addListener(PlayerSpawnEvent.class, e -> refreshRods());
    }

    public @Nullable Boat getBoat(Player player) {
        return boats.get(player);
    }

    public @Nullable Boat removeBoat(Player player) {
        @Nullable Boat boat = boats.remove(player);

        if (boat != null) {
            Pos position = player.getPosition();

            Boat boat1 = removeBoat(player, boat);

            player.teleport(position.withY(Math.ceil(position.y())).withDirection(position.direction()));
            player.setVelocity(Vec.ZERO);

            return boat1;
        }

        return null;
    }

    private void spawnRod(Player owner, Boat boat, Pos pos) {
        Rod rod = new Rod(boat);
        rod.setAutoViewable(false);
        rods.put(boat, rod);

        rod.setInstance(this, pos).thenRun(() -> {
            if (!rod.isRemoved()) syncRod(owner, rod);
        });
    }

    private void syncRod(Player owner, Rod rod) {
        for (Player viewer : getPlayers()) {
            if (viewer == owner) continue;

            if (((IceStomPlayer) viewer).preference(RODS)) {
                rod.addViewer(viewer);
            } else {
                rod.removeViewer(viewer);
            }
        }
    }

    public void refreshRods() {
        boats.forEach((owner, boat) -> {
            Rod rod = rods.get(boat);
            if (rod != null && rod.getInstance() != null) syncRod(owner, rod);
        });
    }

    public Boat removeBoat(Player player, @NotNull Boat boat) {

        Entity vehicle = player.getVehicle();
        if (vehicle != null) vehicle.removePassenger(player);

        Rod rod = rods.remove(boat);

        if (rod != null) rod.remove(true);

        if (boat.getVehicle() instanceof GridBoatHolder gridBoatHolder) {
            gridBoatHolder.remove();
        }

        for (Entity passenger : boat.getPassengers()) {
            if (passenger instanceof Player) {
                boat.removePassenger(passenger);
            }
        }

        boat.getPassengers().forEach(entity -> {
            if (!(entity instanceof Player)) {
                entity.remove();
            }
        });
        boat.remove();

        boats.remove(player, boat);

        return boat;
    }

    @SuppressWarnings("UnstableApiUsage")
    public CompletableFuture<Boat> createBoat(Player player, Pos pos) {
        removeBoat(player);

        Key key = ((IceStomPlayer) player).preference(BOAT_TYPE);

        Boat boat;
        try {
            boat = IceStom.getInstance().getBoatProvider().apply(key);
        } catch (Exception exception) {
            log.error("Failed to create boat with {} (creating {})", IceStom.getInstance().getBoatProvider(), key);
            throw exception;
        }

        boats.put(player, boat);

        if (player.getInstance() == this) {
            CompletableFuture<Boat> future = new CompletableFuture<>();

            EventListener<@NotNull PlayerPacketEvent> listener = EventListener.builder(PlayerPacketEvent.class)
                    .filter(e -> e.getPlayer() == player && e.getPacket() instanceof ClientTeleportConfirmPacket)
                    .handler(_ -> {
                        if (boat.isRemoved()) return;

                        boat.setInstance(this, pos);
                        boat.addPassenger(player);
                        boat.addViewer(player);

                        spawnRod(player, boat, pos);

                        future.complete(boat);
                    })
                    .expireCount(1)
                    .build();

            eventNode().addListener(listener);

            return future;
        } else {
            boat.setInstance(this, pos);
            boat.addPassenger(player);

            spawnRod(player, boat, pos);
        }

        player.teleport(pos.withPitch(player.getPosition().pitch()));

        return CompletableFuture.completedFuture(boat);
    }
}
