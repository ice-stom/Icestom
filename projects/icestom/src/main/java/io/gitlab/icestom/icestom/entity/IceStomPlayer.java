package io.gitlab.icestom.icestom.entity;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.database.PreferenceDatabase;
import io.gitlab.icestom.icestom.database.preference.PlayerPreferenceUpdatedEvent;
import io.gitlab.icestom.icestom.database.preference.PreferenceKey;
import io.gitlab.icestom.icestom.database.preference.PreferenceRegistry;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.instance.Transferable;
import io.gitlab.icestom.icestom.ui.theme.Themes;
import io.gitlab.icestom.icestom.ui.translation.TranslationManager;
import io.gitlab.icestom.icestom.permission.TriState;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;
import net.minestom.server.utils.validate.Check;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.CompletableFuture;

public class IceStomPlayer extends Player implements EventParticipant {

    private static final TranslationManager translationManager = IceStom.getInstance().getTranslationManager();
    private static final PreferenceDatabase preferenceDatabase = IceStom.getInstance().getPreferenceDatabase();
    private static final PreferenceRegistry preferenceRegistry = IceStom.getInstance().getPreferenceRegistry();
    private static final Logger log = LoggerFactory.getLogger(IceStomPlayer.class);

    private final Map<PreferenceKey<?>, Object> preferences = new HashMap<>();
    private @Nullable Integer openBoatUtilsVersion = null;

    private final Map<String, Integer> modFeatures = new HashMap<>();

    private final Set<String> seenPluginMessageChannels = new HashSet<>();

    @SuppressWarnings("unchecked")
    public IceStomPlayer(@NotNull PlayerConnection playerConnection, GameProfile profile) {
        super(playerConnection, profile);

        MinecraftServer.getSchedulerManager().execute(() -> {
            for (PreferenceKey<?> key : preferenceRegistry.getRegistry()) {
                Object value;
                try {
                     value = preferenceDatabase.getPreference(profile.uuid(), key);
                } catch (Exception e) {
                    log.warn("Failed to load preference {} for {}", key.key(), profile.uuid(), e);
                    continue;
                }

                preference((PreferenceKey<Object>) key, value);
            }
        });

        eventNode().addListener(PlayerPluginMessageEvent.class, event -> {
            seenPluginMessageChannels.add(event.getIdentifier());
        });
    }

    public boolean hasSeenPluginMessageChannel(String channel) {
        return seenPluginMessageChannels.contains(channel);
    }

    public @NotNull Component translate(@NotNull Component component) {
        return translationManager.render(component, getLocale(), Themes.DEFAULT_THEME);
    }

    @SuppressWarnings("unchecked")
    public <T> @NotNull T preference(PreferenceKey<T> key) {
        return (T) preferences.computeIfAbsent(key, PreferenceKey::defaultValue);
    }

    @SuppressWarnings("unchecked")
    public <T> T preference(PreferenceKey<T> key, @NotNull T value) {
        Objects.requireNonNull(value);
        T old = (T) preferences.put(key, value);

        MinecraftServer.getSchedulerManager().execute(() -> {
            preferenceDatabase.setPreference(getUuid(), key, value);
        });

        if (old == null) old = key.defaultValue();

        MinecraftServer.getGlobalEventHandler().call(new PlayerPreferenceUpdatedEvent<>(
                this,
                key,
                old,
                value
        ));

        return value;
    }

    public @NonNull CompletableFuture<Void> setInstance(@NonNull Instance instance, @NonNull Pos spawnPosition) {
        return setInstance(instance, spawnPosition, false);
    }

    public @NonNull CompletableFuture<Void> setInstance(@NonNull Transferable transferable) {
        return setInstance(transferable.getTransferDestination());
    }

    public @NonNull CompletableFuture<Void> setInstance(@NonNull Instance instance, @NonNull Pos spawnPosition, boolean yank) {
        if (yank) return super.setInstance(instance, spawnPosition);

        final Instance current = this.instance;
        Check.argCondition(current == instance, "Instance should be different than the current one");

        if (current instanceof Transferable from) from.release(this);

        if (instance instanceof Transferable to) {
            return super.setInstance(instance, spawnPosition)
                    .thenRun(() -> to.acceptTransfer(this));
        } else {
            return super.setInstance(instance, spawnPosition);
        }
    }

    public TriState hasPermission(String node) {
        if (IceStom.ICESTOM_DEV_MODE) return TriState.ALLOW;

        return IceStom.getInstance().getPermissionProvider().query(getUuid(), node);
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
    public Player getCurrentPlayer() {
        return this;
    }

    @Override
    public List<UUID> getPlayers() {
        return List.of(this.getUuid());
    }
}
