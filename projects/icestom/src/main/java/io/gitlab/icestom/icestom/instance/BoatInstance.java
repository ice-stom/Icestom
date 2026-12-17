package io.gitlab.icestom.icestom.instance;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.database.preference.PlayerPreferenceUpdatedEvent;
import io.gitlab.icestom.icestom.database.preference.PreferenceKey;
import io.gitlab.icestom.icestom.entity.Boat;
import io.gitlab.icestom.icestom.entity.GridBoatHolder;
import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import net.kyori.adventure.key.Key;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.SharedInstance;
import net.minestom.server.network.packet.client.play.ClientTeleportConfirmPacket;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;

public abstract class BoatInstance extends SharedInstance implements Transferable {

    private static final Logger log = LoggerFactory.getLogger(BoatInstance.class);

    private final Map<Player, Boat> boats = new HashMap<>();
    private final WeakHashMap<Boat, Player> boat_lookups = new WeakHashMap<>();

    private final WeakHashMap<Player, Boolean> lonely_override = new WeakHashMap<>();

    public static final PreferenceKey<Key> BOAT_TYPE = IceStom.getInstance().getPreferenceRegistry().register(new PreferenceKey<>(
            Key.key(IceStom.NAMESPACE, "boat_type"),
            Key.class,
            Key.key("oak_boat")
    ));

    public static final PreferenceKey<Boolean> LONELY = IceStom.getInstance().getPreferenceRegistry().register(new PreferenceKey<>(
            Key.key(IceStom.NAMESPACE, "lonely"),
            Boolean.class,
            false
    ));

    public BoatInstance(UUID uuid, InstanceContainer instanceContainer) {
        super(uuid, instanceContainer);

        eventNode().addListener(PlayerDisconnectEvent.class, event -> removeBoat(event.getPlayer()));

        eventNode().addListener(PlayerPreferenceUpdatedEvent.class, event -> {
            if (event.getKey() != LONELY) return;

            _internalUpdateLonely(event.getPlayer());
        });
    }

    @Override
    public void release(Player player) {
        removeBoat(player);
    }

    protected void unlockLonely(Player player) {
        lonely_override.remove(player);
    }

    protected void lockLonely(Player player, boolean lonely) {
        lonely_override.put(player, lonely);
    }

    protected @Nullable Boolean isLonelyLocked(Player player) {
        return lonely_override.get(player);
    }

    private boolean _internalIsLonely(Player player) {
        Boolean override = lonely_override.get(player);

        if (override != null) return override;

        return ((IceStomPlayer) player).preference(LONELY);
    }

    private void _internalUpdateLonely(Player player) {
        boolean lonely = _internalIsLonely(player);

        player.updateViewerRule(lonely ? entity -> !isSomeoneElses(player, entity) : null);
    }

    private boolean isSomeoneElses(Player viewer, Entity entity) {
        if (entity instanceof Player) return entity != viewer;
        if (entity instanceof Boat boat) return boat != getBoat(viewer);

        return false;
    }

    public @Nullable Boat getBoat(Player player) {
        return boats.get(player);
    }

    public @Nullable Boat removeBoat(Player player) {
        @Nullable Boat boat = boats.remove(player);

        if (boat != null) return removeBoat(boat);

        return null;
    }

    public Boat removeBoat(@NotNull Boat boat) {
        if (boat.getVehicle() instanceof GridBoatHolder gridBoatHolder) {
            gridBoatHolder.remove();
        }

        boat.remove();

        Player owner = boat_lookups.remove(boat);
        if (owner != null) boats.remove(owner, boat);

        return boat;
    }

    @SuppressWarnings("UnstableApiUsage")
    public CompletableFuture<Boat> createBoat(Player player, Pos pos) {
        removeBoat(player);

        _internalUpdateLonely(player);

        Key key = ((IceStomPlayer) player).preference(BOAT_TYPE);

        Boat boat;
        try {
            boat = IceStom.getInstance().getBoatProvider().apply(key);
        } catch (Exception exception) {
            log.error("Failed to create boat with {} (creating {})", IceStom.getInstance().getBoatProvider(), key);
            throw exception;
        }

        boats.put(player, boat);
        boat_lookups.put(boat, player);

        if (player.getInstance() == this) {
            CompletableFuture<Boat> future = new CompletableFuture<>();

            EventListener<@NotNull PlayerPacketEvent> listener = EventListener.builder(PlayerPacketEvent.class)
                    .filter(e -> e.getPlayer() == player && e.getPacket() instanceof ClientTeleportConfirmPacket)
                    .handler(_ -> {
                        if (boat.isRemoved()) return;

                        boat.setInstance(this, pos);
                        boat.addPassenger(player);
                        boat.addViewer(player);

                        future.complete(boat);
                    })
                    .expireCount(1)
                    .build();

            eventNode().addListener(listener);

            return future;
        } else {
            boat.setInstance(this, pos);
            boat.addPassenger(player);
        }

        player.teleport(pos.withPitch(player.getPosition().pitch()));

        return CompletableFuture.completedFuture(boat);
    }
}
