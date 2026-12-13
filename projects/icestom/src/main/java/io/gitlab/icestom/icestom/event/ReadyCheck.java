package io.gitlab.icestom.icestom.event;

import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import io.gitlab.icestom.icestom.util.UsernameCache;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.translation.Argument;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.component.DataComponents;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerStartSneakingEvent;
import net.minestom.server.inventory.Inventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Drivers sneak to say they're ready, the staff member who started it watches the not-ready list. */
public class ReadyCheck {

    private static final Sound PLING = Sound.sound(Key.key("block.note_block.pling"), Sound.Source.MASTER, 1f, 1f);

    private final UUID initiator;
    private final ParticipantStoreHolder stage;
    private final Set<UUID> waiting;
    private final Runnable onEnd;

    private final Inventory inventory;
    private final EventNode<Event> node = EventNode.all("ready-check");
    private final Task reminder;

    public ReadyCheck(UUID initiator, ParticipantStoreHolder stage, Collection<UUID> drivers, Runnable onEnd) {
        this.initiator = initiator;
        this.stage = stage;
        this.waiting = new LinkedHashSet<>(drivers);
        this.onEnd = onEnd;

        Component title = Component.translatable("event.ready_check.inventory_title");
        inventory = new Inventory(InventoryType.CHEST_6_ROW, online(initiator) instanceof IceStomPlayer player ? player.translate(title) : title);

        node.addListener(PlayerStartSneakingEvent.class, event -> ready(event.getPlayer()));
        node.addListener(InventoryPreClickEvent.class, event -> {
            if (event.getInventory() == inventory) event.setCancelled(true);
        });
        MinecraftServer.getGlobalEventHandler().addChild(node);

        reminder = MinecraftServer.getSchedulerManager().submitTask(() -> {
            remind();
            return TaskSchedule.seconds(15);
        });

        updateInventory();
    }

    public ParticipantStoreHolder getStage() {
        return stage;
    }

    public List<UUID> getWaiting() {
        return List.copyOf(waiting);
    }

    public void open() {
        @org.jetbrains.annotations.Nullable Player player = online(initiator);

        if (player != null) player.openInventory(inventory);
    }

    private void remind() {
        Title title = Title.title(
                Component.translatable("event.ready_check.title"),
                Component.translatable("event.ready_check.subtitle"),
                Title.Times.times(Duration.ofMillis(100), Duration.ofSeconds(15), Duration.ofMillis(100))
        );

        for (UUID uuid : waiting) {
            Player player = online(uuid);
            if (player == null) continue;

            player.showTitle(title);
            player.sendMessage(Component.translatable("event.ready_check.title"));
            player.sendMessage(Component.translatable("event.ready_check.subtitle"));
            player.playSound(PLING, Sound.Emitter.self());
        }
    }

    private void ready(Player player) {
        if (!waiting.remove(player.getUuid())) return;

        updateInventory();
        player.clearTitle();
        player.sendMessage(Component.translatable("event.ready_check.ready",
                Argument.component("player", Component.text(player.getUsername()))));
        player.playSound(PLING, Sound.Emitter.self());

        if (!waiting.isEmpty()) return;

        @org.jetbrains.annotations.Nullable Player staff = online(initiator);
        if (staff != null) staff.sendMessage(Component.translatable("event.ready_check.all_ready"));

        end();
    }

    public void end() {
        reminder.cancel();
        MinecraftServer.getGlobalEventHandler().removeChild(node);

        @org.jetbrains.annotations.Nullable Player staff = online(initiator);

        for (UUID uuid : waiting) {
            Player player = online(uuid);
            if (player != null) player.clearTitle();

            if (staff != null) UsernameCache.getUsername(uuid).thenAccept(name -> staff.sendMessage(
                    Component.translatable("event.ready_check.not_ready",
                            Argument.component("player", Component.text(name == null ? uuid.toString() : name)))));
        }

        if (staff != null && staff.getOpenInventory() == inventory) staff.closeInventory();

        onEnd.run();
    }

    private void updateInventory() {
        inventory.clear();

        for (UUID uuid : waiting) {
            Player player = online(uuid);
            String name = player != null ? player.getUsername() : uuid.toString();

            ItemStack head = ItemStack.of(Material.PLAYER_HEAD)
                    .with(DataComponents.CUSTOM_NAME, Component.text(name + " is not ready", NamedTextColor.RED)
                            .decoration(TextDecoration.ITALIC, false));

            if (player != null && player.getSkin() != null) head = head.with(DataComponents.PROFILE, new ResolvableProfile(player.getSkin()));

            inventory.addItemStack(head);
        }
    }

    private static @org.jetbrains.annotations.Nullable Player online(UUID uuid) {
        return MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
    }
}
