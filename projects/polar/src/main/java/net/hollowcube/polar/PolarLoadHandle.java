package net.hollowcube.polar;

import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

public final class PolarLoadHandle {
    private final StreamingPolarLoader loader;
    private final CompletableFuture<Void> future;

    PolarLoadHandle(@NotNull StreamingPolarLoader loader, @NotNull CompletableFuture<Void> future) {
        this.loader = loader;
        this.future = future;
    }

    public @NotNull CompletableFuture<Void> future() {
        return future;
    }

    public boolean cancel() {
        if (future.isDone()) return false;
        loader.cancel();
        return true;
    }
}
