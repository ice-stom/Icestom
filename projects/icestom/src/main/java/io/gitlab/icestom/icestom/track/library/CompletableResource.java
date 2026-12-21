package io.gitlab.icestom.icestom.track.library;

import io.gitlab.icestom.icestom.util.ResourceManager;

import java.util.concurrent.CompletableFuture;

public class CompletableResource<T> extends CompletableFuture<T> implements ResourceManager.ResourceLike {
    @Override
    public void free() {
        cancel(true);
    }

    public static <A> CompletableResource<A> wrap(CompletableFuture<A> future) {
        CompletableResource<A> resource = new CompletableResource<>();

        future.thenApply(resource::complete);

        return resource;
    }
}
