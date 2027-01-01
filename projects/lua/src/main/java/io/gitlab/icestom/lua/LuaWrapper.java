package io.gitlab.icestom.lua;

import org.jetbrains.annotations.NotNull;

public abstract class LuaWrapper<T> {
    protected final @NotNull T instance;

    protected LuaWrapper(@NotNull Cloneable<T> instance) {
        this.instance = instance.clone();
    }

    @LuaMetaMethod("__tostring")
    public String toString() {
        return instance.toString();
    }

    @FunctionalInterface
    public interface Cloneable<T> {
        @NotNull T clone();
    }
}
