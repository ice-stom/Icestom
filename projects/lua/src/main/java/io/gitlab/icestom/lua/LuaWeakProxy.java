package io.gitlab.icestom.lua;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.Objects;

public abstract class LuaWeakProxy<T> {
    private final @NotNull WeakReference<T> delegate;

    protected LuaWeakProxy(T t) {
        this.delegate = new WeakReference<>(t);
    }

    public void free() {
        delegate.clear();
    }

    public @NotNull T unwrap() {
        @Nullable T t = delegate.get();

        Objects.requireNonNull(t);

        return t;
    }

    @LuaMetaMethod("__tostring")
    public String toString() {
        return unwrap().toString();
    }
}
