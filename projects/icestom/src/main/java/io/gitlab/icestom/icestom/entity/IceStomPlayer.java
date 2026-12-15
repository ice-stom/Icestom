package io.gitlab.icestom.icestom.entity;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.database.preference.PreferenceKey;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.ui.theme.Themes;
import io.gitlab.icestom.icestom.ui.translation.TranslationManager;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.event.player.PlayerStartSneakingEvent;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NonNull;

import java.lang.ref.WeakReference;
import java.util.*;

public class IceStomPlayer extends Player implements EventParticipant {

    private static final TranslationManager translationManager = IceStom.getInstance().getTranslationManager();

    private final Map<PreferenceKey<?>, Object> preferences = new HashMap<>();
    private @Nullable Integer openBoatUtilsVersion = null;

    private final Map<String, Integer> modFeatures = new HashMap<>();

    private final Set<String> seenPluginMessageChannels = new HashSet<>();

    private WeakReference<Entity> spectatingTarget = null;

    public IceStomPlayer(@NotNull PlayerConnection playerConnection, GameProfile profile) {
        super(playerConnection, profile);

        eventNode().addListener(PlayerPluginMessageEvent.class, event -> {
            seenPluginMessageChannels.add(event.getIdentifier());
        });

        eventNode().addListener(PlayerStartSneakingEvent.class, event -> {
            stopSpectating();
            spectatingTarget = null;
        });
    }

    @Override
    public void spectate(@NonNull Entity entity) {
        super.spectate(entity);
        spectatingTarget = new WeakReference<>(entity);
    }

    @Override
    public void tick(long time) {
        super.tick(time);

        if (time % 20 == 0 && spectatingTarget != null) {
            Entity target = spectatingTarget.get();

            if (target != null) {
                teleport(target.getPosition());
            }
        }
    }

    public boolean hasSeenPluginMessageChannel(String channel) {
        return seenPluginMessageChannels.contains(channel);
    }

    public @NotNull Component translate(@NotNull Component component) {
        return translationManager.render(component, getLocale(), Themes.DEFAULT_THEME);
    }

    @Override
    public boolean setGameMode(@NotNull GameMode gameMode) {
        if (super.setGameMode(gameMode)) {
            if (gameMode == GameMode.SPECTATOR) {
                updateViewableRule(viewer -> viewer.getGameMode() == GameMode.SPECTATOR);
            } else {
                updateViewableRule(null);
            }

            if (getInstance() != null) {
                for (Player other : getInstance().getPlayers()) {
                    if (other != this && other.getGameMode() == GameMode.SPECTATOR) {
                        other.updateViewableRule();
                    }
                }
            }

            return true;
        }

        return false;
    }

    @SuppressWarnings("unchecked")
    public <T> @NotNull T preference(PreferenceKey<T> key) {
        return (T) preferences.computeIfAbsent(key, PreferenceKey::defaultValue);
    }

    public <T> T preference(PreferenceKey<T> key, @NotNull T value) {
        Objects.requireNonNull(value);
        preferences.put(key, value);

        updateViewableRule();

        return value;
    }

    public boolean hasPermission(String permission) {
        return IceStom.getInstance().getPermissionHandler().test(getUuid(), permission);
    }

    public void setOpenBoatUtilsVersion(@Nullable Integer openBoatUtilsVersion) { this.openBoatUtilsVersion = openBoatUtilsVersion; }

    public @Nullable Integer getOpenBoatUtilsVersion() {
        return openBoatUtilsVersion;
    }

    public void addModFeature(String feature, int version) {
        modFeatures.put(feature, version);
    }

    public boolean supportsModFeature(Key feature, int min_version) {
        return supportsModFeature(feature.toString(), min_version);
    }

    public boolean supportsModFeature(String feature, int min_vesion) {
        Integer version = modFeatures.get(feature);

        if (version == null) return false;

        return version >= min_vesion;
    }

    @Override
    public void sendMessage(@NotNull Component message) {
        super.sendMessage(translate(message));
    }

    @Override
    public void kick(@NonNull Component message) {
        super.kick(translate(message));
    }

    @Override
    public void sendActionBar(@NotNull Component message) {
        super.sendActionBar(translate(message));
    }

    @Override
    public void showTitle(@NotNull Title title) {
        super.showTitle(Title.title(translate(title.title()), translate(title.subtitle()), title.times()));
    }

    @Override
    public Player getCurrentPlayer() {
        Player online = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(getUuid());

        return online != null ? online : this;
    }

    @Override
    public List<UUID> getPlayers() {
        return List.of(this.getUuid());
    }
}
