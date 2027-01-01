package io.gitlab.icestom.icestom.track;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.event.stage.InvalidStageArgumentsException;
import io.gitlab.icestom.icestom.instance.TrackInstance;
import io.gitlab.icestom.icestom.track.library.TrackLibrary;
import io.gitlab.icestom.icestom.util.IntrinsicId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

public interface TrackEventStage extends EventStage {
    Logger log = LoggerFactory.getLogger(TrackEventStage.class);

    Track getTrack();

    static <S extends TrackEventStage> CompletableFuture<S> withTrackTicket(String track_id, Function<TrackInstance.LoadedTrackBundle, S> fn) {
        return withTrackTicket(track_id, fn, false);
    }

    static <S extends TrackEventStage> CompletableFuture<S> withTrackTicket(String track_id, Function<TrackInstance.LoadedTrackBundle, S> fn, boolean allowExclusive) {
        return CompletableFuture.supplyAsync(() -> {
            Optional<TrackLibrary.TrackTicket> optionalTicket = IceStom.getInstance()
                    .getTrackLibrary()
                    .loadTrack(IntrinsicId.intrinsic(track_id));

            if (optionalTicket.isEmpty()) {
                throw new InvalidStageArgumentsException(
                        "Track '" + track_id + "' doesn't exist"
                );
            }

            TrackLibrary.TrackTicket init_ticket = optionalTicket.get();

            Track track = init_ticket.track().join();

            if (allowExclusive) {
                String request_exclusive = track.getTags().get("icestom.request_exclusive");

                if (request_exclusive != null && request_exclusive.equals("true")) {
                    optionalTicket.get().burn();

                    Optional<TrackLibrary.TrackTicket> optionalExclusiveTicket = IceStom.getInstance()
                            .getTrackLibrary()
                            .loadTrack(IntrinsicId.unique(track_id));

                    if (optionalExclusiveTicket.isEmpty()) {
                        throw new InvalidStageArgumentsException(
                                "Track '" + track_id + "' doesn't exist exclusively"
                        );
                    }

                    TrackLibrary.TrackTicket exclusiveTicket = optionalExclusiveTicket.get();
                    Track exclusiveTrack = exclusiveTicket.track().join();

                    var bundle = TrackInstance.LoadedTrackBundle.fullLoadTrack(exclusiveTicket, exclusiveTrack).join();

                    try {
                        return fn.apply(bundle);
                    } catch (Throwable e) {
                        log.error("Failed to apply ticket to stage", e);
                        exclusiveTicket.burn();

                        throw e;
                    }
                }
            }

            var bundle = TrackInstance.LoadedTrackBundle.fullLoadTrack(init_ticket, track).join();

            try {
                return fn.apply(bundle);
            } catch (Throwable e) {
                log.error("Failed to apply ticket to stage", e);
                init_ticket.burn();

                throw e;
            }
        });
    };
}
