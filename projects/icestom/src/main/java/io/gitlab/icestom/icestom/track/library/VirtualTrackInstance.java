package io.gitlab.icestom.icestom.track.library;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.track.library.source.TrackSource;
import io.gitlab.icestom.icestom.util.ResourceManager;
import io.gitlab.icestom.stomtrack.EnvironmentFile;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.InstanceContainer;
import org.intellij.lang.annotations.Subst;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static io.gitlab.icestom.icestom.track.Track.getDimensionKey;

public class VirtualTrackInstance extends InstanceContainer implements ResourceManager.ResourceLike {

    private final List<CompoundBinaryTag> displayEntities = new ArrayList<>();
    private final List<Consumer<CompoundBinaryTag>> listeners = new ArrayList<>();

    VirtualTrackInstance(String environment, EnvironmentFile environmentFile) {
        @Subst("track/") String dim_key = "track/" + environment;

        super(
                MinecraftServer.getRegistries(),
                UUID.randomUUID(),
                getDimensionKey(environmentFile),
                null,
                Key.key(IceStom.NAMESPACE, dim_key)
        );
    }

    public static CompletableResource<VirtualTrackInstance> eventually(ResourceManager<TrackLibrary.LoadTarget, TrackSource.LoadContext>.Ticket ticket) {
        final TrackLibrary.LoadTarget target = ticket.id();

        return CompletableResource.wrap(target.source().loadEnvironment(ticket.resource()).thenApply(environmentFile -> new VirtualTrackInstance(
                target.target(),
                environmentFile
        )).thenApply(map -> {
//            target.source().loadMap(ticket.resource(), map); // experimental!
            target.source().loadMap(ticket.resource(), map).spawn().join();
            return map;
        }));
    }

    @Override
    public void free() {
        // TODO: something?
    }

    public void addDisplayEntity(CompoundBinaryTag tag) {
        displayEntities.add(tag);
        listeners.forEach(c -> c.accept(tag));
    }

    public void onNewDisplayEntity(Consumer<CompoundBinaryTag> tagConsumer) {
        displayEntities.forEach(tagConsumer);
        listeners.add(tagConsumer);
    }
}
