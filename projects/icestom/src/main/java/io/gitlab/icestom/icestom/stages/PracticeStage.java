package io.gitlab.icestom.icestom.stages;

import io.gitlab.icestom.icestom.event.*;
import io.gitlab.icestom.icestom.event.EventParticipant;
import io.gitlab.icestom.icestom.event.ActiveWorkSet;
import io.gitlab.icestom.icestom.event.stage.InvalidStageArgumentsException;
import io.gitlab.icestom.icestom.event.state.Stateful;
import io.gitlab.icestom.icestom.timetrial.TimeTrialingInstance;
import io.gitlab.icestom.icestom.track.TrackEventStage;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

import java.util.*;
import java.util.concurrent.CompletableFuture;

public class PracticeStage extends TimeTrialingInstance implements TrackEventStage, Stateful<PracticeStage.PracticeState>, WorkSetHolder, Quittable {

    private final CompletableFuture<WorkSet> future = new CompletableFuture<>();
    private final String stageName;

    private final ActiveWorkSet activeWorkSet = new ActiveWorkSet();

    private PracticeState state = PracticeState.PRACTICE;

    public PracticeStage(String stageName, LoadedTrackBundle loadedTrackBundle) {
        super(loadedTrackBundle);
        this.stageName = stageName;
    }

    public static CompletableFuture<PracticeStage> create(Map<String, Object> options) {
        if (!(options.get("name") instanceof String name)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'name' isn't a string"));
        }

        if (!(options.get("track") instanceof String track_id)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'track' isn't a string"));
        }


        return TrackEventStage.withTrackTicket(track_id, bundle -> new PracticeStage(name, bundle));
    }

    private void endPractice() {
        if (state != PracticeState.PRACTICE) return;
        state = PracticeState.END;

        future.complete(new WorkSet(activeWorkSet));
    }

    @Override
    public String getStageName() {
        return stageName;
    }

    @Override
    public CompletableFuture<WorkSet> begin(WorkSet workSet) {
        MinecraftServer.getInstanceManager()
                .registerSharedInstance(this);

        initialize();

        activeWorkSet.addFrom(workSet);

        teleportParticipants(activeWorkSet);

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
    public PracticeState getEndState() {
        return PracticeState.END;
    }

    @Override
    public List<Transition<PracticeState>> getTransitions() {
        return List.of(
                new Transition<>("EndPractice", PracticeState.PRACTICE, PracticeState.END, this::endPractice, null)
        );
    }

    @Override
    public ActiveWorkSet getWorkSet() {
        return activeWorkSet;
    }

    @Override
    public boolean quit(Player player) {
        EventParticipant participant = activeWorkSet.getParticipantFromActivePlayer(player);

        if (participant == null) return false;

        activeWorkSet.removeParticipant(participant);

        return true;
    }

    @Override
    public Instance getTransferDestination() {
        return this;
    }

    public enum PracticeState {
        PRACTICE,
        END
    }
}