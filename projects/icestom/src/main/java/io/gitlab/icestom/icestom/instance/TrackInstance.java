package io.gitlab.icestom.icestom.instance;

import com.google.protobuf.ByteString;
import io.github.openboatutils.protocol.OBUPacket;
import io.github.openboatutils.protocol.channels.OBUContextPacket;
import io.github.openboatutils.protocol.channels.OBUSettingsPacket;
import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.config.IceStomConfig;
import io.gitlab.icestom.icestom.entity.Boat;
import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import io.gitlab.icestom.icestom.instance.proxy.LuaTrackImpl;
import io.gitlab.icestom.icestom.track.PlayerMovement;
import io.gitlab.icestom.icestom.track.Track;
import io.gitlab.icestom.icestom.track.colliders.CrossCollider;
import io.gitlab.icestom.icestom.track.colliders.InsideCollider;
import io.gitlab.icestom.icestom.track.event.TrackRegionEnterEvent;
import io.gitlab.icestom.icestom.track.event.TrackTriggerPassEvent;
import io.gitlab.icestom.icestom.track.library.TrackLibrary;
import io.gitlab.icestom.icestom.ui.event.GenericErrorMessageEvent;
import io.gitlab.icestom.icestom.util.BatchQueue;
import io.gitlab.icestom.protocol.ISChannel;
import io.gitlab.icestom.protocol.packets.track.ClientboundTrack;
import io.gitlab.icestom.protocol.packets.track.clientbound.ServerTrack;
import io.gitlab.icestom.stomtrack.TrackLoader;
import io.gitlab.icestom.stomtrack.impl.MutableTrackFile;
import io.gitlab.icestom.tracklua.LuaFileSystem;
import io.gitlab.icestom.tracklua.TrackLua;
import io.gitlab.icestom.tracklua.userdata.LuaEventProxy;
import net.hollowcube.luau.compiler.LuauCompileException;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.instance.InstanceRegisterEvent;
import net.minestom.server.event.instance.InstanceUnregisterEvent;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.network.packet.client.play.ClientVehicleMovePacket;
import net.minestom.server.network.packet.server.common.PluginMessagePacket;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static io.gitlab.icestom.icestom.intergrations.OpenBoatUtilsManager.writePacket;
import static io.gitlab.icestom.icestom.util.DisplayEntityConverter.*;

@SuppressWarnings("UnstableApiUsage")
public abstract class TrackInstance extends BoatInstance implements SpawnLocation {

    private static final Logger log = LoggerFactory.getLogger(TrackInstance.class);

    private static final Key MOD_FEATURE_TRACK = Key.key(IceStom.NAMESPACE, "track");

    protected final Track track;
    private final TrackLibrary.Ticket ticket;

    private final BatchQueue<TickLocation> movementBatchQueue = new BatchQueue<>();
    private final Map<UUID, Integer> ticks = new ConcurrentHashMap<>();

    private final Set<String> subscribedRegions = new HashSet<>();
    private final Set<String> subscribedTriggers = new HashSet<>();

    private Map<InsideCollider, Set<String>> watchingRegions = Map.of();
    private Map<CrossCollider, Set<String>> watchingTriggers = Map.of();

    protected final @Nullable TrackLua lua;

    protected TrackInstance(TrackLibrary.Ticket ticket, Track track) {
        super(UUID.randomUUID(), track.getMap());

        this.ticket = ticket;
        this.track = track;

        TrackLua trackLua = null;
        if (IceStomConfig.getConfig().icestom.experimental_enable_tracklua) {
            LuaFileSystem fs = track.getLuaFileSystem();

            if (fs != null) {
                try {
                    trackLua = new TrackLua(new LuaTrackImpl(this));
                } catch (LuauCompileException | IOException e) {
                    log.error("Failed to load track lua!", e);
                }
            }
        }

        lua = trackLua;

        eventNode().addListener(InstanceUnregisterEvent.class, _ -> {
            if (lua != null) lua.close();
        });

        eventNode().addListener(PlayerBlockBreakEvent.class, event -> event.setCancelled(true));
        eventNode().addListener(PlayerBlockPlaceEvent.class, event -> event.setCancelled(true));

        final AtomicReference<Runnable> listener = new AtomicReference<>();

        eventNode().addListener(InstanceUnregisterEvent.class, event -> {
            Runnable runnable = listener.get();
            if (runnable != null) {
                runnable.run();
                listener.set(null);
            }
        });

        eventNode().addListener(InstanceRegisterEvent.class, event -> {
            listener.set(track.getMap().onNewDisplayEntity(nbt -> {
                String id = nbt.getString("id");

                Entity entity = switch (id) {
                    case "minecraft:block_display" -> loadBlockDisplay(nbt);
                    case "minecraft:item_display" -> loadItemDisplay(nbt);
                    case "minecraft:text_display" -> loadTextDisplay(nbt);
                    default -> null;
                };

                if (entity == null) return;

                ListBinaryTag pos = nbt.getList("Pos");

                double x = pos.getDouble(0);
                double y = pos.getDouble(1);
                double z = pos.getDouble(2);

                entity.setInstance(this, new Pos(x, y, z));
            }));
        });

        eventNode().addListener(PlayerPacketEvent.class, event -> {
            final Player player = event.getPlayer();

            if (!shouldTrackPlayer(player)) return;
            if(!(player.getVehicle() instanceof Boat)) return;
            if (!(event.getPacket() instanceof ClientVehicleMovePacket(Pos position, boolean onGround))) return;

            final UUID uuid = player.getUuid();

            int tick = ticks.merge(uuid, 1, Integer::sum);

            movementBatchQueue.add(new TickLocation(
                    player.getUuid(),
                    tick,
                    position.asVec(),
                    position.yaw()
            ));
        });
    }

    @Override
    public @NonNull String getDimensionName() {
        return getInstanceContainer().getDimensionName();
    }

    public long getPlayerTick(UUID player) {
        return ticks.getOrDefault(player, 0);
    }

    protected void advancePlayerTick(UUID player, int by) {
        ticks.merge(player, by, Integer::sum);
    }

    protected void resetPlayerTicks() {
        ticks.clear();
    }

    @Override
    public void tick(long time) {
        super.tick(time);

        if (lua != null && !lua.isFinished()) {
            lua.queueEvent(new LuaEventProxy.TickEventProxy(time));
            lua.bump();
        }

        if (!movementBatchQueue.isEmpty()) {
            List<TickLocation> movements = movementBatchQueue.drain();

            handleMovements(movements);
        }
    }

    @Override
    public void resetPlayer(Player player) {
        SpawnLocation.super.resetPlayer(player);

        if (!track.getOpenBoatUtilsPackets().isEmpty()) {
            if (((IceStomPlayer) player).getOpenBoatUtilsVersion() == null) {
                MinecraftServer.getGlobalEventHandler().call(new GenericErrorMessageEvent(player, Component.translatable("message.timetrial.requires_open_boat_utils")));
                drop(player);
                IceStom.getInstance().getSpawnInstance().consume(player);
            } else {
                try {
                    List<OBUSettingsPacket> packets = new ArrayList<>();
                    packets.add(new OBUSettingsPacket.Reset());
                    packets.addAll(track.getOpenBoatUtilsPackets());

                    OBUPacket compound = new OBUSettingsPacket.Compound(new OBUSettingsPacket.CompoundPayload(packets));

                    player.sendPacket(writePacket(compound));
                } catch (IOException _) {}
            }
        }
    }

    @Override
    public void consume(Player player) {
        SpawnLocation.super.consume(player);

        if (((IceStomPlayer) player).supportsModFeature(MOD_FEATURE_TRACK.toString(), 1)) {
            try (ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
                TrackLoader.saveTrack(outputStream, new MutableTrackFile(track.getSource()));

                player.sendPacket(new PluginMessagePacket(
                        ISChannel.TRACK.getIdentifier(),
                        ClientboundTrack.newBuilder()
                                .setTrack(ServerTrack.newBuilder()
                                        .setTrack(ByteString.copyFrom(outputStream.toByteArray()))
                                        .build()
                                )
                                .build()
                                .toByteArray()
                ));
            } catch (IOException e) {
                log.warn("Failed to encode track data for mod", e);
            }
        }
    }

    @Override
    public void drop(Player player) {
        removeBoat(player);
        try {
            player.sendPacket(writePacket(new OBUContextPacket.Reset()));
        } catch (IOException _) {}
    }

    protected abstract void handleMovements(List<TickLocation> movements);
    protected abstract boolean shouldTrackPlayer(Player player);

    public TrackLibrary.Ticket getTicket() {
        return ticket;
    }

    public Track getTrack() {
        return track;
    }

    protected final void dispatchTrackEvents(List<PlayerMovement> moves) {
        if (watchingRegions.isEmpty() && watchingTriggers.isEmpty()) return;
        if (moves.isEmpty()) return;

        GlobalEventHandler handler = MinecraftServer.getGlobalEventHandler();

        moves.forEach((movement) -> {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(movement.current().player());

            if (player == null) return;

            watchingRegions.forEach((region, tags) -> {
                if (!region.detectInside(movement)) return;

                for (String tag : tags) {
                    handler.call(new TrackRegionEnterEvent(tag, this, movement, player));
                }
            });

            watchingTriggers.forEach((collider, tags) -> {
                if (collider.detectCross(movement.before(), movement.current()) == null) return;

                for (String tag : tags) {
                    handler.call(new TrackTriggerPassEvent(tag, this, movement, player));
                    if (lua != null) lua.queueEvent(new LuaEventProxy.TriggerCross(player.getUuid(), tag));
                }
            });
        });
    }

    private static <C> Map<C, Set<String>> filterSubscribed(Map<C, Set<String>> all, Set<String> subscribed) {
        Map<C, Set<String>> result = new HashMap<>();
        all.forEach((collider, tags) -> {
            Set<String> matching = new HashSet<>(tags);
            matching.retainAll(subscribed);
            if (!matching.isEmpty()) result.put(collider, matching);
        });
        return result;
    }

    private void updateWatchedRegions() {
        watchingRegions = filterSubscribed(track.getRegions(), subscribedRegions);
    }

    private void updateWatchedTriggers() {
        watchingTriggers = filterSubscribed(track.getTriggers(), subscribedTriggers);
    }

    public void subscribeRegionId(String id) {
        if (subscribedRegions.add(id)) updateWatchedRegions();
    }

    public boolean unsubscribeRegionId(String id) {
        boolean removed = subscribedRegions.remove(id);
        if (removed) updateWatchedRegions();
        return removed;
    }

    public void subscribeTriggerId(String id) {
        if (subscribedTriggers.add(id)) updateWatchedTriggers();
    }

    public boolean unsubscribeTriggerId(String id) {
        boolean removed = subscribedTriggers.remove(id);
        if (removed) updateWatchedTriggers();
        return removed;
    }

    public record TickLocation(
            UUID player,
            long tick,
            Vec pos,
            float yaw
    ) {}
}
