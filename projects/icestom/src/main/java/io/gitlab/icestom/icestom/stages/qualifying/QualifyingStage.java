package io.gitlab.icestom.icestom.stages.qualifying;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.entity.Boat;
import io.gitlab.icestom.icestom.entity.GridBoatHolder;
import io.gitlab.icestom.icestom.event.LateJoinable;
import io.gitlab.icestom.icestom.event.ParticipantStoreHolder;
import io.gitlab.icestom.icestom.event.Quittable;
import io.gitlab.icestom.icestom.event.Stateful;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.Result;
import io.gitlab.icestom.icestom.event.ParticipantStore;
import io.gitlab.icestom.icestom.event.stage.InvalidStageArgumentsException;
import io.gitlab.icestom.icestom.ordering.ForwardOrdering;
import io.gitlab.icestom.icestom.ordering.TowerHolder;
import io.gitlab.icestom.icestom.stages.qualifying.event.QualifyingLapCompletedEvent;
import io.gitlab.icestom.icestom.timetrial.TimeTrialingInstance;
import io.gitlab.icestom.icestom.timetrial.lap.TimedLap;
import io.gitlab.icestom.icestom.timetrial.lap.TimedLapResult;
import io.gitlab.icestom.icestom.timetrial.lap.TimedLapResultSource;
import io.gitlab.icestom.icestom.track.Track;
import io.gitlab.icestom.icestom.track.TrackEventStage;
import io.gitlab.icestom.icestom.track.library.TrackLibrary;
import io.gitlab.icestom.icestom.ui.TickCountdown;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;

public class QualifyingStage extends TimeTrialingInstance implements TrackEventStage, TowerHolder<QualifyingStage.Qualifier>, ParticipantStoreHolder, Stateful<QualifyingStage.QualifyingState>, Quittable, LateJoinable {

    private final CompletableFuture<List<Result<EventParticipant>>> future = new CompletableFuture<>();
    private final String stageName;
    private final Rules rules;

    private final ParticipantStore participants = new ParticipantStore();
    private final Map<UUID, Qualifier> qualifiers = new HashMap<>();

    private final QualifyingTimingTower tower = new QualifyingTimingTower();

    private final TickCountdown startingCountdown = new TickCountdown();
    private final TickCountdown sessionTimer = new TickCountdown();

    private QualifyingState state = QualifyingState.WAITING;
    private @Nullable Long fastestLap;

    public record Rules(int durationTicks, int lapLimit, LapRanking ranking, ResetMode resetMode) {}

    protected QualifyingStage(String stageName, TrackLibrary.Ticket ticket, Track track, Rules rules) {
        super(ticket, track);

        this.stageName = stageName;
        this.rules = rules;
    }

    public static CompletableFuture<QualifyingStage> create(Map<String, Object> options) {
        try {
            String name = string(options, "name");
            String trackId = string(options, "track");

            Rules rules = new Rules(
                    (int) Math.round(number(options, "duration") * 60 * 20),
                    (int) Math.floor(number(options, "laps")),
                    LapRanking.of(string(options, "ranking"), (int) Math.floor(number(options, "ranking_laps"))),
                    ResetMode.of(string(options, "reset"))
            );

            validate(rules);

            return TrackEventStage.withTrackTicket(trackId, (ticket, track) -> new QualifyingStage(name, ticket, track, rules));
        } catch (InvalidStageArgumentsException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private static void validate(Rules rules) {
        if (rules.durationTicks() < 0) throw new InvalidStageArgumentsException("'duration' is < 0");
        if (rules.lapLimit() < 0) throw new InvalidStageArgumentsException("'laps' is < 0");

        if (rules.durationTicks() == 0 && rules.lapLimit() == 0) {
            throw new InvalidStageArgumentsException("'duration' and 'laps' can't both be 0");
        }

        if (rules.lapLimit() > 0 && rules.ranking().rank(Collections.nCopies(rules.lapLimit(), 0L)) == null) {
            throw new InvalidStageArgumentsException("'ranking_laps' needs more laps than 'laps' allows");
        }
    }

    private static String string(Map<String, Object> options, String key) {
        if (!(options.get(key) instanceof String value)) {
            throw new InvalidStageArgumentsException("'" + key + "' isn't a string");
        }

        return value;
    }

    private static double number(Map<String, Object> options, String key) {
        if (!(options.get(key) instanceof Number value)) {
            throw new InvalidStageArgumentsException("'" + key + "' isn't a number");
        }

        return value.doubleValue();
    }

    @Override
    public void tick(long time) {
        super.tick(time);

        if (startingCountdown.tick()) startQualifying();
        if (sessionTimer.tick()) showChequeredFlag();
        if (state == QualifyingState.CHEQUERED_FLAG && nobodyOnTimedLap()) endQualifying();
    }

    private boolean nobodyOnTimedLap() {
        return participants.getActivelyParticipatingPlayers().stream()
                .allMatch(player -> getTimedLap(player.getUuid()) == null);
    }

    private void startCountdown() {
        if (state != QualifyingState.WAITING) return;
        state = QualifyingState.COUNTDOWN;

        startingCountdown.start(10 * 20);
    }

    private void startQualifying() {
        if (state != QualifyingState.COUNTDOWN) return;
        state = QualifyingState.RUNNING;

        for (Player player : participants.getActivelyParticipatingPlayers()) {
            if (player.getVehicle() instanceof Boat boat && boat.getVehicle() instanceof GridBoatHolder holder) {
                holder.remove();
            }
        }

        if (rules.durationTicks() > 0) sessionTimer.start(rules.durationTicks());
    }

    private boolean isBeforeStart() {
        return state == QualifyingState.WAITING || state == QualifyingState.COUNTDOWN;
    }

    @Override
    public CompletableFuture<Boat> createBoat(Player player, Pos pos) {
        CompletableFuture<Boat> boat = super.createBoat(player, pos);

        boat.thenAccept(created -> {
            if (isBeforeStart()) new GridBoatHolder(this, pos).addPassenger(created);
        });

        return boat;
    }

    private void showChequeredFlag() {
        if (state != QualifyingState.RUNNING) return;
        state = QualifyingState.CHEQUERED_FLAG;

        forEachAudience(audience -> audience.sendMessage(Component.translatable("message.qualifying.chequered_flag")));
    }

    private void endQualifying() {
        if (state != QualifyingState.CHEQUERED_FLAG) return;
        state = QualifyingState.END;

        List<Result<EventParticipant>> results = new ArrayList<>();

        for (ForwardOrdering<Qualifier>.Entry entry : tower) {
            results.add(entry.getItem().toResult());
        }

        future.complete(results);
    }

    @Override
    protected void completeLap(UUID player, TimedLap lap, Runnable startNextLap) {
        @Nullable Qualifier qualifier = getQualifier(player);

        if (qualifier != null) {
            TimedLapResultSource result = TimedLapResult.freeze(lap);
            @Nullable Long previousFastest = fastestLap;

            recordLap(qualifier, result);
            if (fastestLap == null || result.getTime() < fastestLap) fastestLap = result.getTime();

            MinecraftServer.getGlobalEventHandler().call(new QualifyingLapCompletedEvent(
                    this, qualifier, result.getTime(), previousFastest, !keepsLapping(qualifier)));
        }

        if (qualifier != null && keepsLapping(qualifier)) {
            super.completeLap(player, lap, startNextLap);
            return;
        }

        endTimeTrial(player);

        if (rules.resetMode().returnsAfterLap()) returnToStart(player);
    }

    private boolean keepsLapping(Qualifier qualifier) {
        return state == QualifyingState.RUNNING && !qualifier.isDone() && !rules.resetMode().returnsAfterLap();
    }

    private void returnToStart(UUID uuid) {
        scheduleNextTick(_ -> {
            @Nullable Player player = getPlayerByUuid(uuid);

            if (player != null) resetPlayer(player);
        });
    }

    private void recordLap(Qualifier qualifier, TimedLapResultSource lap) {
        qualifier.addLap(lap);
        tower.update(qualifier.getTowerEntry());

        if (rules.lapLimit() > 0 && qualifiers.values().stream().allMatch(Qualifier::isDone)) showChequeredFlag();
    }

    public @Nullable Qualifier getQualifier(UUID player) {
        @Nullable EventParticipant participant = participants.getParticipantFromPlayer(player);

        return participant == null ? null : qualifiers.get(participant.getUuid());
    }

    @Override
    protected @Nullable TimedLapResultSource getPersonalBest(UUID player) {
        @Nullable Qualifier qualifier = getQualifier(player);

        return qualifier == null ? null : qualifier.bestLap;
    }

    @Override
    protected boolean savesToLeaderboard() {
        return false;
    }

    @Override
    protected boolean shouldTrackPlayer(Player player) {
        if (!super.shouldTrackPlayer(player) || !participants.isPlayerActivelyParticipating(player)) return false;

        @Nullable Qualifier qualifier = getQualifier(player.getUuid());
        if (qualifier == null) return false;

        boolean canStartLaps = state == QualifyingState.RUNNING && !qualifier.isDone();
        boolean finishingLap = state == QualifyingState.CHEQUERED_FLAG && getTimedLap(player.getUuid()) != null;

        return canStartLaps || finishingLap;
    }

    @Override
    protected boolean isLockedIn(Player player) {
        return participants.isPlayerActivelyParticipating(player);
    }

    @Override
    public void resetPlayer(Player player) {
        if (participants.isPlayerActivelyParticipating(player)) {
            super.resetPlayer(player);
            return;
        }

        removeBoat(player);
        player.getInventory().clear();
        player.teleport(track.getSpawnLocation());
        player.setGameMode(GameMode.SPECTATOR);
    }

    @Override
    public boolean allowsManualReset() {
        return rules.resetMode().allowsManualReset();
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
            addQualifier(result.getParticipant());
        }

        teleportAllParticipants(results);

        return future;
    }

    private void addQualifier(EventParticipant participant) {
        participants.addParticipant(participant);

        Qualifier qualifier = new Qualifier(participant);
        qualifiers.put(participant.getUuid(), qualifier);
        qualifier.towerEntry = tower.add(qualifier);
    }

    @Override
    public boolean joinLate(EventParticipant participant) {
        if (state == QualifyingState.CHEQUERED_FLAG || state == QualifyingState.END) return false;

        addQualifier(participant);
        bringIn(participant);

        return true;
    }

    @Override
    public boolean quit(Player player) {
        EventParticipant participant = participants.getParticipantFromActivePlayer(player);

        if (participant == null) return false;

        if (player.getVehicle() instanceof Boat boat && boat.getVehicle() instanceof GridBoatHolder holder) holder.remove();

        tower.remove(qualifiers.remove(participant.getUuid()).getTowerEntry());
        participants.removeParticipant(participant);

        return true;
    }

    @Override
    public void cleanup() {
        MinecraftServer.getInstanceManager()
                .unregisterInstance(this);

        getTicket().burn();
    }

    @Override
    public QualifyingTimingTower getTower() {
        return tower;
    }

    @Override
    public ParticipantStore getParticipants() {
        return participants;
    }

    public Rules getRules() {
        return rules;
    }

    public TickCountdown getStartingCountdown() {
        return startingCountdown;
    }

    public TickCountdown getSessionTimer() {
        return sessionTimer;
    }

    @Override
    public QualifyingState getState() {
        return state;
    }

    @Override
    public List<StateChange<QualifyingState>> getStageChanges() {
        return List.of(
                new StateChange<>("StartQualifying", QualifyingState.WAITING, QualifyingState.COUNTDOWN, this::startCountdown),
                new StateChange<>("ShowChequeredFlag", QualifyingState.RUNNING, QualifyingState.CHEQUERED_FLAG, this::showChequeredFlag),
                new StateChange<>("EndQualifying", QualifyingState.CHEQUERED_FLAG, QualifyingState.END, this::endQualifying)
        );
    }

    public enum QualifyingState {
        WAITING,
        COUNTDOWN,
        RUNNING,
        CHEQUERED_FLAG,
        END
    }

    public class Qualifier implements ForwardOrdering.Orderable<Qualifier> {
        private final EventParticipant participant;
        private final List<Long> lapTimes = new ArrayList<>();

        private @Nullable Long qualifyingTime;
        private @Nullable TimedLapResultSource bestLap;

        private ForwardOrdering<Qualifier>.Entry towerEntry;

        Qualifier(EventParticipant participant) {
            this.participant = participant;
        }

        void addLap(TimedLapResultSource lap) {
            lapTimes.add(lap.getTime());

            if (bestLap == null || lap.getTime() < bestLap.getTime()) bestLap = lap;

            @Nullable Long ranked = rules.ranking().rank(lapTimes);

            // the tower only ever moves entries up, so a time must never get worse
            if (LapRanking.isFaster(ranked, qualifyingTime)) qualifyingTime = ranked;
        }

        boolean isDone() {
            return rules.lapLimit() > 0 && lapTimes.size() >= rules.lapLimit();
        }

        Result<EventParticipant> toResult() {
            Result<EventParticipant> result = new Result<>(participant);

            result.set(Result.COMPLETED_LAPS, lapTimes.size());
            result.set(Result.LAP_TIMES, List.copyOf(lapTimes));
            if (qualifyingTime != null) result.set(Result.QUALIFYING_TIME, qualifyingTime);

            return result;
        }

        @Override
        public boolean betterThan(Qualifier other) {
            return LapRanking.isFaster(qualifyingTime, other.qualifyingTime);
        }

        public ForwardOrdering<Qualifier>.Entry getTowerEntry() {
            return towerEntry;
        }

        public @Nullable Long getQualifyingTime() {
            return qualifyingTime;
        }

        public Component getName() {
            return participant.getName();
        }

        public List<Long> getLapTimes() {
            return Collections.unmodifiableList(lapTimes);
        }

        public @Nullable Integer getLapsRemaining() {
            return rules.lapLimit() > 0 ? Math.max(0, rules.lapLimit() - lapTimes.size()) : null;
        }
    }
}
