package io.gitlab.icestom.icestom.track.library.source;

import io.gitlab.icestom.icestom.track.library.VirtualTrackInstance;
import io.gitlab.icestom.icestom.util.ResourceManager;
import io.gitlab.icestom.stomtrack.EnvironmentFile;
import io.gitlab.icestom.stomtrack.TrackFile;
import io.gitlab.icestom.tracklua.LuaFileSystem;
import org.jetbrains.annotations.NotNull;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

public abstract class TrackSource {
    private final URI uri;

    public TrackSource(URI uri) {
        this.uri = uri;
    }

    public URI getUri() {
        return uri;
    }

    public abstract Map<String, List<String>> indexTracks();

    public abstract LoadContext beginLoad(String environment);

    public abstract @NotNull CompletableFuture<EnvironmentFile> loadEnvironment(LoadContext load);
    public abstract @NotNull CompletableFuture<TrackFile> loadTrackFile(LoadContext load, String track);
    public abstract @NotNull CompletableFuture<Optional<LuaFileSystem>> loadLua(LoadContext load);
    public abstract @NotNull WorldLoad loadMap(LoadContext load, VirtualTrackInstance instance);

    public interface LoadContext extends ResourceManager.ResourceLike {}

    public interface WorldLoad {
        CompletableFuture<Void> spawn();
        CompletableFuture<Void> all();
    }
}
