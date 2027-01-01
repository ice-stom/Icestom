package io.gitlab.icestom.icestom.database;

import io.gitlab.icestom.icestom.database.preference.PreferenceKey;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

public interface PreferenceDatabase {
    <T> @NotNull T getPreference(UUID player, PreferenceKey<T> key);
    <T> void setPreference(UUID player, PreferenceKey<T> key, T v);
}
