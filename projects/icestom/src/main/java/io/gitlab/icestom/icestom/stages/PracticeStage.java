package io.gitlab.icestom.icestom.stages;

import io.gitlab.icestom.icestom.event.*;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.Result;
import io.gitlab.icestom.icestom.event.ParticipantStore;
import io.gitlab.icestom.icestom.event.stage.InvalidStageArgumentsException;
import io.gitlab.icestom.icestom.timetrial.TimeTrialingInstance;
import io.gitlab.icestom.icestom.track.Track;
import io.gitlab.icestom.icestom.track.TrackEventStage;
import io.gitlab.icestom.icestom.track.library.TrackLibrary;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;

import java.util.*;
import java.util.concurrent.CompletableFuture;

public class PracticeStage extends TimeTrialingInstance implements TrackEventStage, Stateful<PracticeStage.PracticeState>, ParticipantStoreHolder, LateJoinable, Quittable {

    private final CompletableFuture<List<Result<EventParticipant>>> future = new CompletableFuture<>();
    private final String stageName;

    private final ParticipantStore participantStore = new ParticipantStore();

    private PracticeState state = PracticeState.PRACTICE;

    public PracticeStage(String stageName, TrackLibrary.Ticket ticket, Track track) {
        super(ticket, track);
        this.stageName = stageName;
    }

    public static CompletableFuture<PracticeStage> create(Map<String, Object> options) {
        if (!(options.get("name") instanceof String name)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'name' isn't a string"));
        }

        if (!(options.get("track") instanceof String track_id)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'track' isn't a string"));
        }


        return TrackEventStage.withTrackTicket(track_id, (ticket, track) -> new PracticeStage(name, ticket, track));
    }

    private void endPractice() {
        if (state != PracticeState.PRACTICE) return;
        state = PracticeState.END;

        List<Result<EventParticipant>> results = new ArrayList<>();

        for (EventParticipant participant : participantStore.getParticipants()) {
            results.add(new Result<>(participant));
        }

        future.complete(results);
    }

    @Override
    public String getStageName() {
        return stageName;
    }

    @Override
    public CompletableFuture<List<Result<EventParticipant>>> begin(List<Result<EventParticipant>> results) {
        MinecraftServer.getInstanceManager()
                .registerSharedInstance(this);

        initialize();

        for (Result<EventParticipant> result : results) {
            participantStore.addParticipant(result.getParticipant());
        }

        teleportAllParticipants(results);

        return future;
    }

    @Override
    public void cleanup() {
        MinecraftServer.getInstanceManager()
                .unregisterInstance(this);

        getTicket().burn();
    }

    @Override
    public PracticeState getState() {
        return state;
    }

    @Override
    public List<StateChange<PracticeState>> getStageChanges() {
        return List.of(
                new StateChange<>("EndPractice", PracticeState.PRACTICE, PracticeState.END, this::endPractice)
        );
    }

    @Override
    public ParticipantStore getParticipants() {
        return participantStore;
    }

    @Override
    public void joinLate(EventParticipant participant) {
        participantStore.addParticipant(participant);

        for (UUID uuid : participant.getPlayers()) {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);

            consume(player);
        }
    }

    @Override
    public boolean quit(Player player) {
        EventParticipant participant = participantStore.getParticipantFromActivePlayer(player);

        if (participant == null) return false;

        participantStore.removeParticipant(participant);

        return true;
    }

    public enum PracticeState {
        PRACTICE,
        END
    }
}