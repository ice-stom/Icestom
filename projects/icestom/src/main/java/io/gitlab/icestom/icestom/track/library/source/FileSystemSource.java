package io.gitlab.icestom.icestom.track.library.source;

import io.gitlab.icestom.icestom.track.Track;
import io.gitlab.icestom.icestom.track.library.VirtualTrackInstance;
import io.gitlab.icestom.stomtrack.EnvironmentFile;
import io.gitlab.icestom.stomtrack.TrackFile;
import io.gitlab.icestom.stomtrack.TrackLoader;
import io.gitlab.icestom.tracklua.LuaFileSystem;
import net.hollowcube.polar.PolarDataConverter;
import net.hollowcube.polar.PolarLoader;
import net.hollowcube.polar.PolarWorldAccess;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.minestom.server.instance.Chunk;
import net.minestom.server.network.NetworkBuffer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.*;
import java.net.URI;
import java.nio.channels.Channels;
import java.nio.channels.ReadableByteChannel;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class FileSystemSource extends TrackSource {

    private static final String TRACK_SUFFIX = ".track.xml";
    private static final String ENVIRONMENT_SUFFIX = ".environment.xml";
    private static final String POLAR_SUFFIX = ".polar";
    private static final String LUA_PREFIX = "lua/";

    private static final ExecutorService WORLD_EXECUTOR = Executors.newCachedThreadPool(daemonFactory("track-world-loader"));

    private static final ExecutorService IO_EXECUTOR = Executors.newCachedThreadPool(daemonFactory("track-io"));

    private record TrackTarget(String environment, Path file) {}

    private final Path folder;

    private final Map<String, Path> environmentFiles = new LinkedHashMap<>();
    private final Map<String, TrackTarget> targets = new LinkedHashMap<>();

    public FileSystemSource(URI uri) {
        super(uri);

        String authority = uri.getAuthority();
        if (authority == null || authority.isEmpty()) {
            folder = Path.of(uri);
        } else {
            if (uri.getPath().charAt(0) != '/') throw new RuntimeException("Bad filesystem path.");

            folder = Path.of("").resolve(uri.getPath().substring(1));
        }

        if (!folder.toFile().exists()) {
            folder.toFile().mkdirs();
        }
    }

    private static ThreadFactory daemonFactory(String name) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    @Override
    public Map<String, List<String>> indexTracks() {
        File dir = folder.toFile();
        File[] files = dir.listFiles((file, s) -> s.endsWith(".stomtrack"));

        if (files == null) throw new IllegalStateException("Could not list files in " + dir.getAbsolutePath());
        Arrays.sort(files);

        environmentFiles.clear();
        targets.clear();
        Map<String, List<String>> index = new LinkedHashMap<>();

        for (File file : files) {
            try (ZipFile zip = new ZipFile(file)) {
                @Nullable String environmentName = null;
                @Nullable ZipEntry environmentEntry = null;
                List<String> trackIds = new ArrayList<>();

                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (entry.isDirectory() || name.indexOf('/') != -1) {
                        continue;
                    }

                    if (name.endsWith(TRACK_SUFFIX)) {
                        String id = name.substring(0, name.length() - TRACK_SUFFIX.length());
                        trackIds.add(id);
                    } else if (name.endsWith(ENVIRONMENT_SUFFIX)) {
                        environmentEntry = entry;
                    } else if (name.endsWith(POLAR_SUFFIX)) {
                        environmentName = name.substring(0, name.length() - POLAR_SUFFIX.length());
                    }
                }

                if (environmentName == null || environmentEntry == null || trackIds.isEmpty()) {
                    continue;
                }

                if (environmentFiles.containsKey(environmentName)) {
                    continue;
                }

                try (InputStream in = zip.getInputStream(environmentEntry)) {
                    EnvironmentFile environmentFile = TrackLoader.loadEnvironmentFile(in);
                    Track.getDimensionKey(environmentFile);
                }

                environmentFiles.put(environmentName, file.toPath());
                index.put(environmentName, List.copyOf(trackIds));

                for (String id : trackIds) {
                    targets.put(id, new TrackTarget(environmentName, file.toPath()));
                }
            } catch (IOException e) {
                throw new RuntimeException("Failed to index " + file, e);
            }
        }

        return index;
    }

    @Override
    public LoadContext beginLoad(String target) {
        TrackTarget location = targets.get(target);
        if (location == null) {
            throw new IllegalArgumentException("Unindexed target: " + target);
        }
        final String environment = location.environment();
        final Path file = location.file();

        @Nullable ZipFile zip = null;
        try {
            zip = new ZipFile(file.toFile());

            @Nullable String environmentEntry = null;
            @Nullable String polarEntry = null;
            List<String> trackEntries = new ArrayList<>();
            List<String> luaEntries = new ArrayList<>();

            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory()) continue;

                if (name.startsWith(LUA_PREFIX)) {
                    luaEntries.add(name);
                } else if (name.indexOf('/') == -1) {
                    if (name.endsWith(ENVIRONMENT_SUFFIX)) environmentEntry = name;
                    else if (name.endsWith(TRACK_SUFFIX)) trackEntries.add(name);
                    else if (name.endsWith(POLAR_SUFFIX)) polarEntry = name;
                }
            }

            if (!trackEntries.contains(target + TRACK_SUFFIX)) {
                throw new RuntimeException("Track file has no track '" + target + "', has " + trackEntries);
            }
            if (environmentEntry == null) throw new RuntimeException("Track file has no environment data!");
            if (polarEntry == null) throw new RuntimeException("Track file has no world!");

            FileLoadContext context = new FileLoadContext(
                    environment, target, zip, environmentEntry, polarEntry, trackEntries, luaEntries);
            zip = null;
            return context;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to open stomtrack file", e);
        } finally {
            if (zip != null) {
                closeQuietly(zip);
            }
        }
    }

    @Override
    public @NotNull CompletableFuture<EnvironmentFile> loadEnvironment(LoadContext load) {
        return context(load).environment();
    }

    @Override
    public @NotNull CompletableFuture<TrackFile> loadTrackFile(LoadContext load, String target) {
        FileLoadContext context = context(load);

        if (!context.target.equals(target)) {
            throw new IllegalArgumentException("Context is for target '" + context.target + "' but track '" + target + "' was requested");
        }

        final String entryName = target + TRACK_SUFFIX;

        return CompletableFuture.supplyAsync(() -> {
            List<String> entries = context.trackEntries();
            if (!entries.contains(entryName)) {
                throw new IllegalArgumentException("Environment " + context.environment + " has no track '" + target + "', available: " + entries);
            }

            try {
                return context.read(entryName, TrackLoader::loadTrack);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, IO_EXECUTOR);
    }

    @Override
    public @NotNull CompletableFuture<Optional<LuaFileSystem>> loadLua(LoadContext load) {
        FileLoadContext context = context(load);

        return CompletableFuture.supplyAsync(() -> {
            @Nullable LuaFileSystem luaFileSystem = null;
            try {
                for (String name : context.luaEntries()) {
                    if (luaFileSystem == null) luaFileSystem = new LuaFileSystem();

                    String luaPath = "/" + name.substring(LUA_PREFIX.length());
                    LuaFileSystem target = luaFileSystem;
                    context.read(name, in -> {
                        target.addFile(luaPath, in);
                        return null;
                    });
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return Optional.ofNullable(luaFileSystem);
        }, IO_EXECUTOR);
    }

    @Override
    public @NotNull WorldLoad loadMap(LoadContext load, VirtualTrackInstance instance) {
        return context(load).world(instance);
    }

    private static FileLoadContext context(LoadContext load) {
        if (load instanceof FileLoadContext context) return context;
        throw new IllegalArgumentException("LoadContext was not created by a FileSystemSource: " + load);
    }

    private static void closeQuietly(Closeable closeable) {
        try {
            closeable.close();
        } catch (IOException ignored) {
        }
    }

    private static Throwable unwrap(Throwable t) {
        return t instanceof CompletionException && t.getCause() != null ? t.getCause() : t;
    }

    @FunctionalInterface
    private interface IOFunction<T, R> {
        R apply(T value) throws IOException;
    }

    private record OpenedEntry(InputStream stream, long size) {}

    private static final class FileLoadContext implements LoadContext {

        private final String environment;
        private final String target;
        private final Object lock = new Object();

        private @Nullable ZipFile zip;
        private @Nullable String environmentEntry;
        private @Nullable String polarEntry;
        private List<String> trackEntries;
        private List<String> luaEntries;

        private @Nullable CompletableFuture<EnvironmentFile> environmentFuture;
        private @Nullable PolarWorldLoad worldLoad;
        private boolean freed;

        FileLoadContext(String environment, String target, ZipFile zip, String environmentEntry,
                        String polarEntry, List<String> trackEntries, List<String> luaEntries) {
            this.environment = environment;
            this.target = target;
            this.zip = zip;
            this.environmentEntry = environmentEntry;
            this.polarEntry = polarEntry;
            this.trackEntries = List.copyOf(trackEntries);
            this.luaEntries = List.copyOf(luaEntries);
        }

        List<String> trackEntries() {
            synchronized (lock) {
                requireOpen();
                return trackEntries;
            }
        }

        List<String> luaEntries() {
            synchronized (lock) {
                requireOpen();
                return luaEntries;
            }
        }

        CompletableFuture<EnvironmentFile> environment() {
            synchronized (lock) {
                requireOpen();
                CompletableFuture<EnvironmentFile> future = environmentFuture;
                if (future == null) {
                    final String entry = live(environmentEntry);
                    future = CompletableFuture.supplyAsync(() -> {
                        try {
                            return read(entry, TrackLoader::loadEnvironmentFile);
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                    }, IO_EXECUTOR);
                    environmentFuture = future;
                }
                return future;
            }
        }

        PolarWorldLoad world(VirtualTrackInstance instance) {
            synchronized (lock) {
                requireOpen();
                if (worldLoad != null) {
                    throw new IllegalStateException("World is already loading for target " + target);
                }
                PolarWorldLoad load = new PolarWorldLoad(this, instance);
                worldLoad = load;
                return load;
            }
        }

        <T> T read(String entryName, IOFunction<InputStream, T> reader) throws IOException {
            synchronized (lock) {
                ZipFile zipFile = live(zip);
                ZipEntry entry = zipFile.getEntry(entryName);
                if (entry == null) {
                    throw new FileNotFoundException(entryName);
                }
                try (InputStream in = zipFile.getInputStream(entry)) {
                    return reader.apply(in);
                }
            }
        }

        OpenedEntry openPolar() throws IOException {
            synchronized (lock) {
                ZipFile zipFile = live(zip);
                String name = live(polarEntry);
                ZipEntry entry = zipFile.getEntry(name);
                if (entry == null) {
                    throw new FileNotFoundException(name);
                }
                return new OpenedEntry(zipFile.getInputStream(entry), entry.getSize());
            }
        }

        private void requireOpen() {
            if (freed) {
                throw new IllegalStateException("LoadContext has been freed");
            }
        }

        private <T> T live(@Nullable T value) {
            requireOpen();
            if (value == null) throw new IllegalStateException("LoadContext has been freed");
            return value;
        }

        @Override
        public void free() {
            final @Nullable PolarWorldLoad world;
            final @Nullable ZipFile zipFile;
            final @Nullable CompletableFuture<EnvironmentFile> envFuture;

            synchronized (lock) {
                if (freed) {
                    return;
                }
                freed = true;

                world = worldLoad;
                zipFile = zip;
                envFuture = environmentFuture;

                zip = null;
                environmentEntry = null;
                polarEntry = null;
                trackEntries = List.of();
                luaEntries = List.of();
                environmentFuture = null;
                worldLoad = null;
            }

            if (world != null) world.cancel();
            if (envFuture != null && !envFuture.isDone()) {
                envFuture.cancel(true);
            }
            if (zipFile != null) closeQuietly(zipFile);
        }
    }

    public static final class PolarWorldLoad implements WorldLoad {

        private final CompletableFuture<Void> all = new CompletableFuture<>();

        private final Object lock = new Object();
        private boolean cancelled;
        private @Nullable CompletableFuture<Void> handle;
        private @Nullable FileLoadContext context;
        private @Nullable VirtualTrackInstance instance;

        private volatile @Nullable Throwable callbackFailure;

        PolarWorldLoad(FileLoadContext context, VirtualTrackInstance instance) {
            this.context = context;
            this.instance = instance;

            WORLD_EXECUTOR.execute(this::load);
        }

        private void finish(@Nullable Throwable t) {
            Throwable failure = t == null ? null : unwrap(t);
            if (failure == null) {
                all.complete(null);
            } else if (failure instanceof CancellationException) {
                all.cancel(false);
            } else {
                all.completeExceptionally(failure);
            }
        }

        private void cancelHandle() {
            final @Nullable CompletableFuture<Void> h;
            synchronized (lock) {
                h = handle;
            }
            if (h != null) {
                h.cancel(true);
            }
        }

        @SuppressWarnings("UnstableApiUsage")
        private void load() {
            @Nullable InputStream stream = null;
            @Nullable ReadableByteChannel channel = null;
            try {
                final OpenedEntry opened;
                final VirtualTrackInstance map;

                final FileLoadContext ctx;
                final VirtualTrackInstance inst;
                synchronized (lock) {
                    ctx = context;
                    inst = instance;
                    if (cancelled || ctx == null || inst == null) {
                        all.cancel(false);
                        return;
                    }
                }
                map = inst;

                opened = ctx.openPolar();

                stream = opened.stream();
                channel = Channels.newChannel(stream);
                final Closeable toClose = channel;

                synchronized (lock) {
                    if (cancelled) {
                        closeQuietly(toClose);
                        all.cancel(false);
                        return;
                    }
                }

                // streamLoad is deliberately NOT called while holding lock because i don't trust it
                final CompletableFuture<Void> started = PolarLoader.streamLoad(
                        map, channel, opened.size(), PolarDataConverter.NOOP,
                        new PolarWorldAccess() {
                            boolean hasEntityData = true;

                            @Override
                            public void loadChunkData(@NotNull Chunk chunk, @Nullable NetworkBuffer userData) {
                                if (!hasEntityData || userData == null) return;
                                try {
                                    CompoundBinaryTag root = userData.read(NetworkBuffer.NBT_COMPOUND);
                                    ListBinaryTag list = root.getList("entities");
                                    for (BinaryTag entity : list) {
                                        map.addDisplayEntity((CompoundBinaryTag) entity);
                                    }
                                } catch (IndexOutOfBoundsException e) {
                                    hasEntityData = false;
                                } catch (Throwable t) {
                                    callbackFailure = t;
                                    finish(t);
                                    cancelHandle();
                                }
                            }
                        },
                        true
                );

                final boolean cancelNow;
                synchronized (lock) {
                    handle = started;
                    cancelNow = cancelled || callbackFailure != null;
                }
                if (cancelNow) {
                    started.cancel(true);
                }

                started.whenComplete((v, t) -> {
                    closeQuietly(toClose);
                    finish(t);
                });
            } catch (Throwable t) {
                if (channel != null) closeQuietly(channel);
                else if (stream != null) closeQuietly(stream);
                finish(t);
            }
        }

        public void cancel() {
            final @Nullable CompletableFuture<Void> running;
            synchronized (lock) {
                if (cancelled) {
                    return;
                }
                cancelled = true;
                running = handle;
                handle = null;
                context = null;
                instance = null;
            }

            if (running != null) running.cancel(true);
            all.cancel(true);
        }

        @Override
        public CompletableFuture<Void> spawn() {
            // TODO: stream loader isn't smart enough yet
            return all;
        }

        @Override
        public CompletableFuture<Void> all() {
            return all;
        }
    }
}
