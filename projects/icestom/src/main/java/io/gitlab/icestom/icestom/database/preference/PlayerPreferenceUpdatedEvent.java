package io.gitlab.icestom.icestom.database.preference;

import net.minestom.server.entity.Player;
import net.minestom.server.event.trait.PlayerInstanceEvent;
import org.jspecify.annotations.NonNull;

public class PlayerPreferenceUpdatedEvent<K> implements PlayerInstanceEvent {

    private final @NonNull Player player;
    private final @NonNull PreferenceKey<K> key;
    private final K oldValue;
    private final K newValue;

    public PlayerPreferenceUpdatedEvent(@NonNull Player player,@NonNull PreferenceKey<K> key, K oldValue, K newValue) {
        this.player = player;
        this.key = key;
        this.oldValue = oldValue;
        this.newValue = newValue;
    }

    @Override
    public @NonNull Player getPlayer() {
        return player;
    }

    public @NonNull PreferenceKey<K> getKey() {
        return key;
    }

    public K getOldValue() {
        return oldValue;
    }

    public K getNewValue() {
        return newValue;
    }
}
