package io.gitlab.icestom.icestom.util;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;

public class ResourceManager<Id, Resource extends ResourceManager.ResourceLike> {

    private final ConcurrentHashMap<Id, Entry> entries = new ConcurrentHashMap<>();
    private final Function<Id, Resource> resourceFactory;

    public ResourceManager(Function<Id, Resource> resourceFactory) {
        this.resourceFactory = Objects.requireNonNull(resourceFactory, "resourceFactory");
    }

    public Map<Id, Integer> getRefs() {
        return entries.entrySet().stream().collect(Collectors.toUnmodifiableMap(
                Map.Entry::getKey,
                e -> e.getValue().snapshotRefs()
        ));
    }

    public record Info<R>(R resource, int refs) {}

    public Map<Id, Info<Resource>> snapshot() {
        Map<Id, Info<Resource>> out = new java.util.HashMap<>();
        entries.forEach((id, e) -> out.put(id, new Info<>(e.resource, e.snapshotRefs())));
        return out;
    }

    public Ticket allocate(@NotNull Id id) {
        while (true) {
            Entry entry = entries.computeIfAbsent(id, k -> new Entry(resourceFactory.apply(k)));

            if (entry.tryRetain()) return new Ticket(id, entry);

            entries.remove(id, entry);
        }
    }

    public @NotNull Ticket allocate(@NotNull Ticket existing) {
        if (existing.isBurned()) throw new IllegalStateException("Cannot allocate from a burned ticket: " + existing.id);
        return allocate(existing.id);
    }

    public interface ResourceLike {
        void free();
    }

    private final class Entry {
        private final Resource resource;
        private int refs = 0;
        private boolean closed = false;

        Entry(Resource resource) {
            this.resource = Objects.requireNonNull(resource, "resourceFactory returned null");
        }

        synchronized boolean tryRetain() {
            if (closed) return false;
            refs++;
            return true;
        }

        @Nullable Resource release(Id id) {
            synchronized (this) {
                if (closed) {
                    return null;
                }
                if (refs > 1) {
                    refs--;
                    return null;
                }
                closed = true;
                refs = 0;
            }

            entries.remove(id, this);
            return resource;
        }

        synchronized int snapshotRefs() {
            return closed ? 0 : refs;
        }
    }

    public final class Ticket {

        private final Id id;
        private final Entry entry;
        private final AtomicBoolean burned = new AtomicBoolean(false);

        private Ticket(Id id, Entry entry) {
            this.id = id;
            this.entry = entry;
        }

        private boolean burnt() {
            return burned.get();
        }

        public Id id() {
            return id;
        }

        public @Nullable Resource resource() {
            return burned.get() ? null : entry.resource;
        }

        public boolean isBurned() {
            return burned.get();
        }

        public void burn() {
            if (!burned.compareAndSet(false, true)) return;

            Resource toFree = entry.release(id);
            if (toFree != null) toFree.free();
        }
    }
}
