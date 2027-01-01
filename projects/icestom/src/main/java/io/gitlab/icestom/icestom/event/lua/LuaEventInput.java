package io.gitlab.icestom.icestom.event.lua;

import io.gitlab.icestom.lua.LuaMethod;

public record LuaEventInput<T>(
        Class<T> type,
        String name,
        String description,
        int order
) {
    public record Track(String id) {
        @Override
        public String toString() {
            return id;
        }
    }

    @LuaMethod("type")
    public String typeName() {
        return type.getSimpleName().toLowerCase(java.util.Locale.ROOT);
    }

    @LuaMethod("name")
    @Override
    public String name() {
        return name;
    }

    @LuaMethod("description")
    @Override
    public String description() {
        return description;
    }
}