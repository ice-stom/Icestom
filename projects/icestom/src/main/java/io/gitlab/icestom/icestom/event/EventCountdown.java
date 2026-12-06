package io.gitlab.icestom.icestom.event;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;

public class EventCountdown {

    private static final Sound PLING = Sound.sound(Key.key("block.note_block.pling"), Sound.Source.MASTER, 1f, 1f);

    private static final int WARNING_SECONDS = 30;

    private final IceStomEvent<?> event;
    private final BossBar bossBar = BossBar.bossBar(Component.empty(), 1, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS);
    private final Set<Player> viewers = new HashSet<>();

    private @Nullable Task task;

    EventCountdown(IceStomEvent<?> event) {
        this.event = event;
    }

    public void start(int seconds, String label) {
        stop();

        long endsAt = System.currentTimeMillis() + seconds * 1000L;

        task = MinecraftServer.getSchedulerManager().submitTask(() -> {
            long left = Math.max(0, Math.ceilDiv(endsAt - System.currentTimeMillis(), 1000));

            update(left, (float) left / Math.max(1, seconds), label);

            if (left > 0) return TaskSchedule.seconds(1);

            stop();
            return TaskSchedule.stop();
        });
    }

    private void update(long left, float progress, String label) {
        BossBar.Color color = left < WARNING_SECONDS ? BossBar.Color.RED : BossBar.Color.GREEN;
        boolean pling = color != bossBar.color() || left == 0;

        bossBar.name(Component.text(label + ": " + String.format("%d:%02d", left / 60, left % 60)));
        bossBar.progress(Math.clamp(progress, 0f, 1f));
        bossBar.color(color);

        Set<Player> audience = event.getPlayers();

        for (Player player : audience) {
            if (viewers.add(player)) player.showBossBar(bossBar);
            if (pling) player.playSound(PLING, Sound.Emitter.self());
        }

        viewers.removeIf(player -> {
            if (audience.contains(player)) return false;

            player.hideBossBar(bossBar);
            return true;
        });
    }

    public boolean isRunning() {
        return task != null;
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;

        viewers.forEach(player -> player.hideBossBar(bossBar));
        viewers.clear();
    }
}
