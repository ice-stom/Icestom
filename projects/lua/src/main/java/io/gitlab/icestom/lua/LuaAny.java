package io.gitlab.icestom.lua;

import java.util.Objects;
import java.util.UUID;

public record LuaAny(Object value) {
    public static final LuaAny NULL = new LuaAny(null);

    public static LuaAny of(Object value) {
        return value == null ? NULL : new LuaAny(value);
    }

    public boolean isNull() {
        return value == null;
    }

    public String asString() {
        return value instanceof String s ? s : null;
    }

    public Boolean asBoolean() {
        return value instanceof Boolean b ? b : null;
    }

    public Integer asInt() {
        return value instanceof Number n ? n.intValue() : null;
    }

    public Long asLong() {
        return value instanceof Number n ? n.longValue() : null;
    }

    public Double asDouble() {
        return value instanceof Number n ? n.doubleValue() : null;
    }

    public UUID asUuid() {
        if (value instanceof UUID u) return u;
        if (value instanceof String s) return UUID.fromString(s);
        return null;
    }

    public <T> T as(Class<T> type) {
        Objects.requireNonNull(type, "type");
        return type.isInstance(value) ? type.cast(value) : null;
    }
}
