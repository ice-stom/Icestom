package io.gitlab.icestom.icestom.database.preference;

import net.kyori.adventure.key.Key;

public record PreferenceKey<T>(
        Key key,
        Class<T> type,
        T defaultValue,
        Serializer<T> serializer,
        Deserializer<T> deserializer
) {
    @FunctionalInterface
    public interface Deserializer<T> {
        T deserialize(String v) throws PreferenceSerdeException;
    }

    @FunctionalInterface
    public interface Serializer<T> {
        String serialize(T v) throws PreferenceSerdeException;
    }
}