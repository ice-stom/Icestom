package io.gitlab.icestom.icestom.track.library;

import io.gitlab.icestom.icestom.command.TimeTrialCommand;
import io.gitlab.icestom.icestom.config.IceStomConfig;
import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import io.gitlab.icestom.icestom.track.Track;
import io.gitlab.icestom.icestom.track.library.source.FileSystemSource;
import io.gitlab.icestom.icestom.track.library.source.TrackSource;
import io.gitlab.icestom.icestom.util.IntrinsicId;
import io.gitlab.icestom.icestom.util.ResourceManager;
import io.gitlab.icestom.tracklua.LuaFileSystem;
import net.minestom.server.command.CommandSender;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

public class TrackLibrary {

    private static final Logger log = LoggerFactory.getLogger(TrackLibrary.class);
    private static final Map<String, Function<URI, TrackSource>> registry = Map.of(
            "file", FileSystemSource::new
    );

    private static final String PERMISSION_BYPASS_FILTER = "icestom.timetrial.bypass_filter";
    private static TimeTrialCommand.TrackFilter trackFilter = (track_id, player) -> TimeTrialCommand.TrackFilter.Result.ALLOW;

    private final ResourceManager<IntrinsicId, CompletableResource<Track>> tracks = new ResourceManager<>(this::fetchTrack);
    private final ResourceManager<IntrinsicId, CompletableResource<VirtualTrackInstance>> maps = new ResourceManager<>(this::fetchVirtualTrack);
    private final ResourceManager<IntrinsicId, CompletableResource<Optional<LuaFileSystem>>> luaFileSystems = new ResourceManager<>(this::fetchLua);

    private final ResourceManager<LoadTarget, TrackSource.LoadContext> trackLoads = new ResourceManager<>(LoadTarget::transform);

    private final WeakHashMap<VirtualTrackInstance, String> environmentSources = new WeakHashMap<>();

    private final Map<String, TrackSource> sources = new HashMap<>();

    private final Map<String, TrackSource> trackLoadPreferences = new HashMap<>();
    private final Map<String, TrackSource> environmentLoadPreferences = new HashMap<>();

    private final Map<String, String> trackEnvironments = new HashMap<>();
    private final Map<String, String> environmentTargets = new HashMap<>();

    public void init() {
        IceStomConfig.getConfig().library.forEach((id, uri_s) -> {
            URI uri = URI.create(uri_s);

            Function<URI, TrackSource> source_provider = registry.get(uri.getScheme());

            if (source_provider == null) {
                log.warn("Unknown library scheme: {}", uri);
                return;
            }

            TrackSource source = source_provider.apply(uri);

            sources.put(id, source);
        });

        indexTracks();
    }

    public Map<String, TrackSource> getSources() {
        return sources;
    }

    public Collection<String> getAvailableTracks() {
        return trackEnvironments.keySet();
    }

    public ResourceManager<IntrinsicId, CompletableResource<Track>> getTracks() {
        return tracks;
    }

    public ResourceManager<IntrinsicId, CompletableResource<VirtualTrackInstance>> getMaps() {
        return maps;
    }

    public ResourceManager<IntrinsicId, CompletableResource<Optional<LuaFileSystem>>> getLuaFileSystems() {
        return luaFileSystems;
    }

    public Optional<TrackTicket> loadTrack(IntrinsicId track) {
        if (!trackEnvironments.containsKey(track.id())) return Optional.empty();

        return Optional.of(new TrackTicket(tracks.allocate(track)));
    }

    public void indexTracks() {
        sources.forEach((id, trackSource) -> {
            log.info("Indexing source '{}' [{}]", id, trackSource.getClass().getSimpleName());

            var index = trackSource.indexTracks();

            log.info("idx: {}", index);

            // TODO: make this smarter
            index.forEach((environment, tracks) -> {
                environmentLoadPreferences.put(environment, trackSource);

                String primaryTarget = tracks.contains(environment)
                        ? environment
                        : tracks.stream().findFirst().orElse(null);
                if (primaryTarget != null) {
                    environmentTargets.put(environment, primaryTarget);
                }

                tracks.forEach(track -> {
                    trackLoadPreferences.put(track, trackSource);
                    trackEnvironments.put(track, environment);
                });
            });
        });
    }

    private LoadTarget environmentLoad(String environment) {
        TrackSource source = environmentLoadPreferences.get(environment);
        String target = environmentTargets.get(environment);
        if (source == null || target == null) {
            throw new IllegalStateException("Unknown environment '" + environment + "'");
        }
        return new LoadTarget(source, environment, target);
    }

    private LoadTarget trackContextLoad(String trackId) {
        String environment = trackEnvironments.get(trackId);
        TrackSource source = trackLoadPreferences.get(trackId);
        if (environment == null || source == null) {
            throw new IllegalStateException("Unknown track '" + trackId + "'");
        }
        return new LoadTarget(source, environment, trackId);
    }


    private CompletableResource<Track> fetchTrack(IntrinsicId track) {
        final String track_id = track.id();
        final String environment_name = trackEnvironments.get(track_id);
        final var load = trackLoads.allocate(trackContextLoad(track_id));

        return Track.eventually(
                load,
                () -> track.isUnique()
                        ? maps.allocate(IntrinsicId.unique(environment_name))
                        : maps.allocate(IntrinsicId.intrinsic(environment_name)),
                () -> luaFileSystems.allocate(IntrinsicId.intrinsic(environment_name)) // luafs is immutable, will never need unique
        );
    }

    private CompletableResource<VirtualTrackInstance> fetchVirtualTrack(IntrinsicId environment) {
        final var load = trackLoads.allocate(environmentLoad(environment.id()));
        return VirtualTrackInstance.eventually(load);
    }

    private CompletableResource<Optional<LuaFileSystem>> fetchLua(IntrinsicId environment) {
        final LoadTarget loadTarget = environmentLoad(environment.id());
        final var load = trackLoads.allocate(loadTarget);
        return CompletableResource.wrap(loadTarget.source().loadLua(load.resource()));
    }

    public static void setTrackFilter(TimeTrialCommand.TrackFilter trackFilter) {
        TrackLibrary.trackFilter = trackFilter;
    }

    public static @NotNull TimeTrialCommand.TrackFilter.Result checkFilter(String track_id, CommandSender commandSender) {
        if (!(commandSender instanceof IceStomPlayer player) || player.hasPermission(PERMISSION_BYPASS_FILTER).explicitlyAllowed()) {
            return TimeTrialCommand.TrackFilter.Result.ALLOW;
        }
        return trackFilter.apply(track_id, player);
    }

    public record LoadTarget(TrackSource source, String environment, String target) {
        private TrackSource.LoadContext transform() {
            return source.beginLoad(target);
        }
    }

    public class TrackTicket {
        private final ResourceManager<IntrinsicId, CompletableResource<Track>>.Ticket ticket;

        public TrackTicket(ResourceManager<IntrinsicId, CompletableResource<Track>>.Ticket ticket) {
            this.ticket = ticket;
        }

        public IntrinsicId id() {
            return ticket.id();
        }

        public CompletableFuture<Track> track() {
            return ticket.resource();
        }

        public TrackTicket mitosis() {
            return new TrackTicket(tracks.allocate(ticket));
        }

        public void burn() {
            ticket.burn();
        }
    }
}
