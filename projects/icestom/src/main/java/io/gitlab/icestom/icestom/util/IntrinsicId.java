package io.gitlab.icestom.icestom.util;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

public class IntrinsicId {

    private final String key;
    private final UUID instance;

    private final boolean unique;

    public static IntrinsicId intrinsic(String key) {
        return new IntrinsicId(key, UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)));
    }

    public static IntrinsicId unique(String key) {
        return new IntrinsicId(key, UUID.randomUUID());
    }

    private IntrinsicId(String key, UUID instance) {
        this.key = key;
        this.instance = instance;

        this.unique = !UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).equals(instance);
    }

    public String id() {
        return key;
    }

    public UUID getInstance() {
        return instance;
    }

    public boolean isUnique() {
        return unique;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        IntrinsicId that = (IntrinsicId) o;
        return Objects.equals(key, that.key) && Objects.equals(instance, that.instance);
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, instance);
    }

    public String shortName() {
        String u = instance.toString();
        return key + "#" + u.substring(u.length() - 6);
    }
}
