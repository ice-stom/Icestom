package io.gitlab.icestom.icestom.timetrial;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import io.gitlab.icestom.icestom.instance.TrackInstance;
import io.gitlab.icestom.icestom.track.library.TrackLibrary;
import io.gitlab.icestom.icestom.util.IntrinsicId;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.CompletableFuture;

public class TimeTrialManager {

    private final Map<String, TrackLibrary.TrackTicket> loadTickets = new HashMap<>();
    private final Map<String, CompletableFuture<TimeTrialingInstance>> instances = new HashMap<>();

    private final Map<String, Integer> ttRefs = new HashMap<>();

    private final Map<Player, Ticket> ttTickets = new WeakHashMap<>();

    private final Set<TimeTrialingInstance> weakInstances = Collections.newSetFromMap(new WeakHashMap<>());

    private final Object lock = new Object();

    public void unprovisionInstance(TimeTrialingInstance instance) {
        String id = instance.getTrack().getId();
        synchronized (lock) {
            if (ttRefs.containsKey(id)) return;
            var f = instances.get(id);
            if (f == null || !f.isDone() || f.isCompletedExceptionally() || f.join() != instance) return;

            instances.remove(id);
            TrackLibrary.TrackTicket load = loadTickets.remove(id);

            for (Player player : instance.getPlayers()) {
                player.setInstance((Instance) IceStom.getInstance().getSpawnInstance());
            }

            TrackLibrary.TrackTicket instanceTicket = instance.getTicket();
            instanceTicket.burn();
            MinecraftServer.getInstanceManager().unregisterInstance(instance);
            if (load != null && load != instanceTicket) load.burn();
        }
    }

    private Ticket makeTicket(String trackId) {
        synchronized (lock) {
            TrackLibrary.TrackTicket loadTicket = loadTickets.get(trackId);
            if (loadTicket == null) {
                final TrackLibrary.TrackTicket fresh = IceStom.getInstance().getTrackLibrary()
                        .loadTrack(IntrinsicId.intrinsic(trackId))
                        .orElseThrow(() -> new IllegalArgumentException("Failed to load track"));
                loadTickets.put(trackId, fresh);
                fresh.track().whenComplete((t, e) -> {
                    if (e != null) {
                        synchronized (lock) {
                            if (loadTickets.remove(trackId, fresh)) fresh.burn();
                        }
                    }
                });
                loadTicket = fresh;
            }

            CompletableFuture<TimeTrialingInstance> inst = instances.get(trackId);
            if (inst == null) {
                final TrackLibrary.TrackTicket lt = loadTicket;
                final CompletableFuture<TimeTrialingInstance> created = lt.track().thenApply(track -> {
                    synchronized (lock) {
                        // this should be instant as we're already holding a ref
                        TrackInstance.LoadedTrackBundle clone = TrackInstance.LoadedTrackBundle.fullLoadTrack(lt.mitosis()).join();

                        TimeTrialingInstance instance = new ManagedTimetrialInstance(clone);
                        weakInstances.add(instance);
                        MinecraftServer.getInstanceManager().registerSharedInstance(instance);
                        instance.initialize();
                        return instance;
                    }
                });
                instances.put(trackId, created);
                created.whenComplete((i, e) -> {
                    if (e != null) synchronized (lock) { instances.remove(trackId, created); }
                });
                inst = created;
            }

            return new Ticket(trackId, loadTicket, inst);
        }
    }

    // can only return tt tickets that a player can actually use (e.g: boatutils is checked)
    public CompletableFuture<Ticket> requestTimeTrial(@NotNull Player player, @NotNull String trackId) {
        final Ticket ticket;
        synchronized (lock) {
            Ticket existing = ttTickets.get(player);
            if (existing != null && !existing.burnt && trackId.equals(existing.trackId)) {
                return CompletableFuture.completedFuture(existing);
            }
            try {
                ticket = makeTicket(trackId);
            } catch (IllegalArgumentException e) {
                return CompletableFuture.failedFuture(e);
            }
        }

        return ticket.trackTicket.track().thenCompose(track -> {
            if (!track.getOpenBoatUtilsPackets().isEmpty()
                    && ((IceStomPlayer) player).getOpenBoatUtilsVersion() == null) {
                throw new IllegalStateException("This track requires OpenBoatUtils");
            }
            if (!player.isOnline()) throw new IllegalStateException("Player left");

            return ticket.instance.thenApply(instance -> {
                synchronized (lock) {
                    Ticket previous = ttTickets.get(player);
                    if (previous != null && !previous.burnt && previous.trackId.equals(trackId)) {
                        ticket.burn();
                        return previous;
                    }
                    ttTickets.put(player, ticket);
                    if (previous != null) previous.burn();
                }
                return ticket;
            });
        }).whenComplete((t, e) -> {
            if (e != null) {
                ticket.burn();
            }
        });
    }

    public void release(Player player) {
        synchronized (lock) {
            Ticket t = ttTickets.remove(player);
            if (t != null) t.burn();
        }
    }

    public boolean isUnreferenced(String trackId) { return !ttRefs.containsKey(trackId); }

    public Map<String, Integer> getTtRefs() {
        return ttRefs;
    }

    public final class Ticket {
        final String trackId;
        final TrackLibrary.TrackTicket trackTicket;
        final CompletableFuture<TimeTrialingInstance> instance;
        boolean burnt;

        private Ticket(String trackId, TrackLibrary.TrackTicket trackTicket,
                       CompletableFuture<TimeTrialingInstance> instance) {
            this.trackId = trackId;
            this.trackTicket = trackTicket;
            this.instance = instance;
            ttRefs.merge(trackId, 1, Integer::sum);
        }

        public CompletableFuture<TimeTrialingInstance> instance() {
            return instance;
        }

        public void burn() {
            boolean unreferenced;
            synchronized (lock) {
                if (burnt) return;
                burnt = true;
                ttRefs.merge(trackId, -1, (a, b) -> a + b == 0 ? null : a + b);
                unreferenced = !ttRefs.containsKey(trackId);
            }
            if (unreferenced) instance.thenAccept(TimeTrialManager.this::unprovisionInstance);
        }
    }
}
