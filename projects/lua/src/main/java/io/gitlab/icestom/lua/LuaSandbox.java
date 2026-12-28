package io.gitlab.icestom.lua;

import net.hollowcube.luau.*;

import java.lang.foreign.Arena;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

public final class LuaSandbox implements AutoCloseable {

    private final Arena arena = Arena.ofShared();
    private final LuaMemory memory;
    private final LuaState vm;
    private final CompletableFuture<Void> cancellation = new CompletableFuture<>();

    private long remainingNanos;
    private long deadline;
    private boolean running;
    private boolean closed;

    public LuaSandbox(long memoryLimitBytes, Duration scriptTime) {
        memory = new LuaMemory(memoryLimitBytes);
        remainingNanos = scriptTime.toNanos();
        vm = LuaState.newState(LuaAlloc.allocate(memory::apply, arena));

        vm.callbacks().preempt(LuaCallbacks.Preempt.allocate((state, gc) -> {
            if (gc >= 0 || !memory.enforcing) return false;
            if (cancellation.isDone()) throw state.error("script cancelled");
            if (System.nanoTime() - deadline >= 0) throw state.error("script timed out");
            if (memory.overLimit()) {
                state.gc(LuaGcOp.COLLECT, 0);
                if (memory.overLimit()) throw state.error("script exceeded its memory limit");
            }
            return false;
        }, arena));
    }

    public LuaState state() {
        return vm;
    }

    public Arena arena() {
        return arena;
    }

    public <T> T run(Supplier<T> body) {
        synchronized (this) {
            checkCancelled();
            if (closed || running) throw new IllegalStateException("sandbox is closed or busy");
            running = true;
        }

        deadline = System.nanoTime() + remainingNanos;
        memory.enforcing = true;
        try {
            return body.get();
        } finally {
            memory.enforcing = false;
            remainingNanos = deadline - System.nanoTime();
            synchronized (this) {
                running = false;
                if (cancellation.isDone()) close();
            }
        }
    }

    public <T> T run(Duration scriptTime, Supplier<T> body) {
        synchronized (this) {
            if (!running) remainingNanos = scriptTime.toNanos();
        }
        return run(body);
    }

    public synchronized boolean isRunning() {
        return running;
    }

    public <T> T await(CompletableFuture<T> future) {
        long left = deadline - System.nanoTime();
        try {
            CompletableFuture.anyOf(future, cancellation).handle((value, error) -> null).join();
            checkCancelled();
            return future.join();
        } finally {
            deadline = System.nanoTime() + left;
        }
    }

    public boolean isCancelled() {
        return cancellation.isDone();
    }

    public void checkCancelled() {
        if (isCancelled()) throw new CancellationException("script cancelled");
    }

    public synchronized void cancel() {
        cancellation.complete(null);
        if (!running) close();
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        if (running) {
            cancellation.complete(null);
            return;
        }
        closed = true;
        vm.close();
        arena.close();
    }
}