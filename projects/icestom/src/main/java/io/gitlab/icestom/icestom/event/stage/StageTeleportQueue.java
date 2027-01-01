package io.gitlab.icestom.icestom.event.stage;

import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.ConnectionManager;

import java.util.ArrayDeque;
import java.util.Queue;

final class StageTeleportQueue {

    private record Teleport(Player player, Instance instance) {}

    private static final Object lock = new Object();
    private static final Queue<Teleport> queue = new ArrayDeque<>();
    private static boolean scheduled;

    private StageTeleportQueue() {}

    static void enqueue(Player player, Instance instance) {
        synchronized (lock) {
            queue.add(new Teleport(player, instance));
            if (scheduled) return;
            scheduled = true;
        }

        scheduleNext();
    }

    private static void scheduleNext() {
        MinecraftServer.getSchedulerManager().scheduleNextTick(StageTeleportQueue::processNext);
    }

    private static void processNext() {
        Teleport teleport;
        synchronized (lock) {
            teleport = queue.poll();
        }

        try {
            if (teleport != null) {
                ConnectionManager connectionManager = MinecraftServer.getConnectionManager();
                Player onlinePlayer = connectionManager.getOnlinePlayerByUuid(teleport.player().getUuid());

                if (onlinePlayer == teleport.player() && onlinePlayer.getInstance() != teleport.instance()) {
                    onlinePlayer.setInstance(teleport.instance());
                }
            }
        } finally {
            boolean hasMore;
            synchronized (lock) {
                hasMore = !queue.isEmpty();
                if (!hasMore) scheduled = false;
            }

            if (hasMore) scheduleNext();
        }
    }
}