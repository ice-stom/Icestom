package io.gitlab.icestom.icestom.stages.race;

import static io.gitlab.icestom.icestom.intergrations.OpenBoatUtilsManager.writePacket;
import java.io.UncheckedIOException;
import java.io.IOException;
import net.minestom.server.network.packet.server.common.PluginMessagePacket;
import io.github.openboatutils.protocol.channels.OBUSettingsPacket;
import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.entity.Boat;
import io.gitlab.icestom.icestom.entity.GridBoatHolder;
import io.gitlab.icestom.icestom.event.*;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.Result;
import io.gitlab.icestom.icestom.event.ParticipantStore;
import io.gitlab.icestom.icestom.event.stage.InvalidStageArgumentsException;
import io.gitlab.icestom.icestom.instance.BoatedTrackInstance;
import io.gitlab.icestom.icestom.ordering.ForwardOrdering;
import io.gitlab.icestom.icestom.ordering.TowerHolder;
import io.gitlab.icestom.icestom.stages.race.event.RaceCompletedEvent;
import io.gitlab.icestom.icestom.stages.race.event.RaceLapTimerEvent;
import io.gitlab.icestom.icestom.stages.race.event.RaceLeaderboardUpdateEvent;
import io.gitlab.icestom.icestom.stages.race.event.RacePitEvent;
import io.gitlab.icestom.icestom.stages.race.event.RaceResetEvent;
import io.gitlab.icestom.icestom.stages.race.event.RaceTimedLapCompletedEvent;
import io.gitlab.icestom.icestom.timetrial.Split;
import io.gitlab.icestom.icestom.timetrial.lap.TimedLap;
import io.gitlab.icestom.icestom.timetrial.lap.TimedLapResult;
import io.gitlab.icestom.icestom.timetrial.lap.TimedLapResultSource;
import io.gitlab.icestom.icestom.track.PlayerMovement;
import io.gitlab.icestom.icestom.track.Track;
import io.gitlab.icestom.icestom.track.TrackEventStage;
import io.gitlab.icestom.icestom.track.colliders.CrossCollider;
import io.gitlab.icestom.icestom.track.event.TrackTriggerPassEvent;
import io.gitlab.icestom.icestom.track.library.TrackLibrary;
import io.gitlab.icestom.icestom.ui.TickCountdown;
import io.gitlab.icestom.icestom.ui.event.GenericErrorMessageEvent;
import io.gitlab.icestom.icestom.ui.interfaces.InterfaceManager;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.item.ItemDropEvent;
import net.minestom.server.event.player.PlayerStartSneakingEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;

import static io.gitlab.icestom.icestom.ui.interfaces.InterfaceManager.getHolder;

public class RaceStage extends BoatedTrackInstance implements TrackEventStage, TowerHolder<RaceStage.RaceParticipant>, ParticipantStoreHolder, Stateful<RaceStage.RaceState>, Quittable, LateJoinable {

    private static final String PIT_ENTER = "icestom.pit_enter";
    private static final String PIT_TRIGGER = "icestom.pit_trigger";
    private static final String PIT_EXIT = "icestom.pit_exit";
    private static final String PIT_RESET = "icestom.reset_pit";

    private final InterfaceManager.InterfaceHolder interfaceHolder;

    private final ParticipantStore participants = new ParticipantStore();
    private final List<EventParticipant> startOrder = new ArrayList<>();

    private final Map<UUID, RaceParticipant> racers = new HashMap<>();
    private final Map<RaceParticipant, UUID> racersLookup = new HashMap<>();

    private final RaceTimingTower tower = new RaceTimingTower();
    private final Map<RaceParticipant, ForwardOrdering<RaceParticipant>.Entry> towerEntryCache = new HashMap<>();

    private final int totalLaps;
    private final int totalPits;
    private static final List<PluginMessagePacket> low_collision_packets;

    static {
        try {
            low_collision_packets = List.of(
                    vanilla_collision_packet,
                    writePacket(new OBUSettingsPacket.CollisionFilterClear()),
                    writePacket(new OBUSettingsPacket.CollisionFilterAddEntityType(List.of("minecraft:player", "minecraft:villager", "minecraft:wandering_trader"))),
                    writePacket(new OBUSettingsPacket.CollisionMode(OBUSettingsPacket.CollisionModes.FILTERED))
            );
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private final boolean collisions;
    private final boolean lowCollisions;
    private final long ghostingDelta;

    private final Set<UUID> ghosted = new HashSet<>();
    private Map<UUID, Set<UUID>> deltaGhosted = Map.of();

    private final TickCountdown startingCountdown = new TickCountdown();
    private final TickCountdown chequeredFlag = new TickCountdown();

    private RaceState raceState = RaceState.GRID;
    private @Nullable TimedLapResultSource fastestLap;
    private long raceStartedAt;

    private final Map<UUID, Long> disconnectedAt = new HashMap<>();

    private final CompletableFuture<List<Result<EventParticipant>>> future = new CompletableFuture<>();

    private final String name;

    protected RaceStage(String stageName, TrackLibrary.Ticket ticket, Track track, int totalLaps, int totalPits, boolean collisions, boolean lowCollisions, long ghostingDelta) {
        super(ticket, track);

        this.name = stageName;

        this.totalLaps = totalLaps;
        this.totalPits = totalPits;
        this.collisions = collisions;
        this.lowCollisions = lowCollisions;
        this.ghostingDelta = ghostingDelta;

        eventNode().addListener(PlayerUseItemEvent.class, event -> {
            if (event.getItemStack() == RESET_ITEM) resetToLastCheckpoint(event.getPlayer());
        });

        eventNode().addListener(ItemDropEvent.class, event -> {
            event.setCancelled(true);

            if (event.getItemStack() == RESET_ITEM) resetToLastCheckpoint(event.getPlayer());
        });

        eventNode().addListener(PlayerStartSneakingEvent.class, event -> {
            Player player = event.getPlayer();

            if (!(player.getVehicle() instanceof Boat)) return;

            @Nullable EventParticipant participation = participants.getParticipantFromActivePlayer(player);

            if (participation != null) {
                RaceParticipant raceParticipant = racers.get(participation.getUuid());

                if (raceParticipant.isFinished()) {
                    removeBoat(player);
                }
            }
        });

        subscribeTriggerId(PIT_ENTER);
        subscribeTriggerId(PIT_TRIGGER);
        subscribeTriggerId(PIT_EXIT);

        eventNode().addListener(TrackTriggerPassEvent.class, event -> {
            @Nullable EventParticipant participant = participants.getParticipantFromActivePlayer(event.getPlayer());
            if (participant == null) return;

            RaceParticipant racer = getRacer(participant.getUuid());

            switch (event.getTag()) {
                case PIT_ENTER -> racer.inPit = true;
                case PIT_EXIT -> racer.inPit = false;
                case PIT_TRIGGER -> {
                    if (!racer.pit()) return;

                    tower.update(racer.getTowerEntry());
                    MinecraftServer.getGlobalEventHandler().call(new RacePitEvent(participant, this));
                    MinecraftServer.getGlobalEventHandler().call(new RaceLeaderboardUpdateEvent(this));
                }
                default -> {}
            }
        });

        eventNode().addListener(PlayerDisconnectEvent.class, event -> {
            Player player = event.getPlayer();

            if (!participants.isPlayerActivelyParticipating(player)) return;

            disconnectedAt.put(player.getUuid(), getWorldAge());

            scheduleNextTick(_ -> MinecraftServer.getGlobalEventHandler().call(new RaceLeaderboardUpdateEvent(this)));
        });

        interfaceHolder = getHolder(RaceStage.class, this);
    }

    public static CompletableFuture<RaceStage> create(Map<String, Object> options) {
        if (!(options.get("name") instanceof String name)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'name' isn't a string"));
        }

        if (!(options.get("track") instanceof String track_id)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'track' isn't a string"));
        }

        if (!(options.get("laps") instanceof Double dLaps)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'laps' isn't a number"));
        }

        if (!(options.get("pits") instanceof Double dPits)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'pits' isn't a number"));
        }

        // legacy support
        if (!(options.getOrDefault("collisions", true) instanceof Boolean collisions)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'collisions' isn't a boolean"));
        }

        if (!(options.getOrDefault("low_collisions", false) instanceof Boolean lowCollisions)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'low_collisions' isn't a boolean"));
        }

        if (!(options.get("allow_exclusive") instanceof Boolean allowExclusive)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'allow_exclusive' isn't a boolean"));
        }

        if (!(options.getOrDefault("ghosting_delta", 0d) instanceof Number ghostingSeconds)) {
            return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'ghosting_delta' isn't a number"));
        }

        long ghostingDelta = Math.round(ghostingSeconds.doubleValue() * 1000);

        if (ghostingDelta < 0) return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'ghosting_delta' is < 0"));

        int laps = (int) Math.floor(dLaps);
        int pits = (int) Math.floor(dPits);

        if (laps <= 0) return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'laps' is <= 0"));
        if (pits < 0) return CompletableFuture.failedFuture(new InvalidStageArgumentsException("'pits' is <= 0"));

        return TrackEventStage.withTrackTicket(track_id, (ticket, track) -> new RaceStage(name, ticket, track, laps, pits, collisions, lowCollisions, ghostingDelta), allowExclusive);
    }

    @Override
    protected void handleMovements(List<TickLocation> movements) {
        if (movements.isEmpty()) return;

        Map<Integer, LinkedHashMap<UUID, ArrayDeque<TickLocation>>> pending = new HashMap<>();
        ArrayDeque<Integer> checkpointQueue = new ArrayDeque<>();

        Map<UUID, RaceParticipant> playerRacers = new HashMap<>();
        boolean crossed = false;

        for (TickLocation movement : movements) {
            UUID player = movement.player();

            if (isBeforeTeleport(movement)) continue;

            EventParticipant participant = getParticipants().getParticipantFromPlayer(player);

            if (participant == null) continue;
            if (!participant.getCurrentPlayer().getUuid().equals(player)) continue;

            RaceParticipant racer = getRacer(participant.getUuid());

            playerRacers.put(player, racer);

            int next_no = 0;
            @Nullable TimedLap lap = racer.getCurrentLap();
            if (lap != null) next_no = track.wrapCheckpointIndex(lap.getLastReachedCheckpoint() + 1);

            pending.computeIfAbsent(next_no, _ -> new LinkedHashMap<>())
                    .computeIfAbsent(player, _ -> new ArrayDeque<>())
                    .add(movement);

            checkpointQueue.add(next_no);
        }

        Integer checkpoint;
        while ((checkpoint = checkpointQueue.poll()) != null) {
            LinkedHashMap<UUID, ArrayDeque<TickLocation>> bucket = pending.get(checkpoint);
            if (bucket == null || bucket.isEmpty()) continue;

            LinkedHashMap<UUID, TickLocation> candidates = new LinkedHashMap<>();
            for (Map.Entry<UUID, ArrayDeque<TickLocation>> e : bucket.entrySet()) {
                TickLocation head = e.getValue().peek();
                if (head != null) candidates.put(e.getKey(), head);
            }

            if (candidates.isEmpty()) {
                pending.remove(checkpoint);
                continue;
            }

            List<PlayerMovement> moves = new ArrayList<>();

            List<TickLocation> now_locations = new ArrayList<>(candidates.values());
            List<TickLocation> old_locations = new ArrayList<>(now_locations.size());
            for (TickLocation now : now_locations) {
                @Nullable TickLocation old = lastPosition.getOrDefault(now.player(), null);

                old_locations.add(old);

                moves.add(new PlayerMovement(now.tick(), old, now));
            }

            dispatchTrackEvents(moves);

            Map<TickLocation, Long> hits = new HashMap<>();
            for (CrossCollider trackCheckpoint : track.getCheckpoints(checkpoint)) {
                for (Map.Entry<TickLocation, Long> hit : trackCheckpoint.detectCrosses(old_locations, now_locations).entrySet()) {
                    hits.putIfAbsent(hit.getKey(), hit.getValue());
                }
            }

            for (Map.Entry<UUID, TickLocation> entry : candidates.entrySet()) {
                UUID player = entry.getKey();
                TickLocation location = entry.getValue();

                ArrayDeque<TickLocation> playerQueue = bucket.get(player);
                playerQueue.poll();

                if (isBeforeTeleport(location)) {
                    bucket.remove(player);
                    continue;
                }

                lastPosition.put(player, location);

                Long tick_delta = hits.get(location);

                if (tick_delta == null) {
                    if (playerQueue.isEmpty()) bucket.remove(player);
                    continue;
                }

                RaceParticipant racer = playerRacers.get(player);

                bucket.remove(player);

                @Nullable TimedLap completed = racer.nextCheckpoint(new Split(
                        location.tick() * 50,
                        tick_delta,
                        checkpoint
                ));

                tower.update(racer.getTowerEntry());
                crossed = true;

                if (completed != null) lapCompleted(getParticipants().getParticipantFromPlayer(player), racer, completed);

                int next_checkpoint = track.wrapCheckpointIndex(checkpoint + 1);

                if (!playerQueue.isEmpty()) {
                    LinkedHashMap<UUID, ArrayDeque<TickLocation>> nextBucket =
                            pending.computeIfAbsent(next_checkpoint, _ -> new LinkedHashMap<>());
                    nextBucket.put(player, playerQueue);
                    checkpointQueue.add(next_checkpoint);
                }
            }

            if (bucket.isEmpty()) {
                pending.remove(checkpoint);
            } else {
                checkpointQueue.add(checkpoint);
            }
        }

        if (crossed) updateDeltaGhosts();

        MinecraftServer.getGlobalEventHandler()
                .call(new RaceLeaderboardUpdateEvent(this));
    }

    private void lapCompleted(EventParticipant participant, RaceParticipant racer, TimedLap lap) {
        TimedLapResultSource result = racer.getCompletedLaps().getLast();
        boolean fastest = fastestLap == null || result.getTime() < fastestLap.getTime();

        if (fastest) fastestLap = result;

        MinecraftServer.getGlobalEventHandler().call(new RaceTimedLapCompletedEvent(participant, lap, this, fastest));

        if (!racer.isFinished()) return;

        finishRace();

        MinecraftServer.getGlobalEventHandler().call(new RaceCompletedEvent(participant, this));

        endIfAllDone();
    }

    private void endIfAllDone() {
        if (!participants.getParticipants().stream().allMatch(p -> getRacer(p.getUuid()).isDone())) return;

        finishRace();
        endRace();
    }

    @Override
    public void tick(long time) {
        super.tick(time);

        for (EventParticipant participant : participants.getParticipants()) {
            RaceParticipant raceParticipant = racers.get(participant.getUuid());

            if (!raceParticipant.isDone() && participant.getCurrentPlayer().isOnline()) {
                MinecraftServer.getGlobalEventHandler()
                        .call(new RaceLapTimerEvent(participant, raceParticipant.getCurrentLap(), this));
            }
        }

        if (startingCountdown.tick()) startRace();
        if (chequeredFlag.tick()) endRace();
    }

    private void startCountdown() {
        if (raceState != RaceState.GRID) return;
        raceState = RaceState.COUNTDOWN;

        // trust
        startingCountdown.start(10 * 20);
    }

    private void startRace() {
        if (raceState != RaceState.COUNTDOWN) return;
        raceState = RaceState.RACE;
        raceStartedAt = getWorldAge();

        participants.getActivelyParticipatingPlayers().forEach(RaceStage::releaseFromGrid);
    }

    private static void releaseFromGrid(Player player) {
        if (player.getVehicle() instanceof Boat boat && boat.getVehicle() instanceof GridBoatHolder holder) {
            holder.remove();
        }
    }

    private void finishRace() {
        if (raceState != RaceState.RACE) return;
        raceState = RaceState.CHEQUERED_FLAG;

        chequeredFlag.start(60 * 20);
    }

    private void endRace() {
        if (raceState != RaceState.CHEQUERED_FLAG) return;
        raceState = RaceState.END;

        List<RaceParticipant> order = new ArrayList<>();
        for (ForwardOrdering<RaceParticipant>.Entry entry : tower) order.add(entry.getItem());

        order.sort(Comparator.comparing(RaceParticipant::isDisqualified)
                .thenComparingInt(racer -> -Math.min(racer.getCompletedPitCount(), totalPits)));

        List<Result<EventParticipant>> results = new ArrayList<>();

        for (RaceParticipant racer : order) {
            EventParticipant participant = participants.getParticipantFromId(getParticipantId(
                    racer
            ));

            Result<EventParticipant> result = new Result<>(participant);

            List<Long> lapTimes = racer.getCompletedLaps().stream().map(TimedLapResultSource::getTime).toList();

            result.set(Result.COMPLETED_LAPS, racer.getCompletedLapCount());
            result.set(Result.COMPLETED_PITS, racer.getCompletedPitCount());
            result.set(Result.LAP_TIMES, lapTimes);
            result.set(Result.PIT_LAPS, List.copyOf(racer.pitLaps));
            result.set(Result.START_POSITION, startOrder.indexOf(participant) + 1);
            result.set(Result.FINISHED, racer.isFinished());
            result.set(Result.DISQUALIFIED, racer.isDisqualified());
            if (racer.isFinished()) result.set(Result.FINISH_TIME, lapTimes.stream().mapToLong(Long::longValue).sum());

            results.add(result);
        }

        future.complete(results);
    }

    @Override
    public ParticipantStore getParticipants() {
        return participants;
    }

    public UUID getParticipantId(RaceParticipant raceParticipant) {
        return racersLookup.get(raceParticipant);
    }

    @Override
    public String getStageName() {
        return name;
    }

    @Override
    public CompletableFuture<List<Result<EventParticipant>>> begin(List<Result<EventParticipant>> results) {

        for (Result<EventParticipant> result : results) {
            addRacer(result.getParticipant());
        }

        MinecraftServer.getInstanceManager()
                .registerSharedInstance(this);

        TrackEventStage.super.teleportAllParticipants(results);

        return future;
    }

    private void addRacer(EventParticipant participant) {
        participants.addParticipant(participant);

        // TODO: UNFUCK, shouldn't really hardcode the name
        RaceParticipant racer = racers.computeIfAbsent(participant.getUuid(), _ -> new RaceParticipant(participant.getCurrentPlayer().getName()));
        racersLookup.put(racer, participant.getUuid());

        startOrder.add(participant);
        towerEntryCache.put(racer, tower.add(racer));
    }

    /** Late drivers go to the back of the grid, and only until the countdown starts. */
    @Override
    public boolean joinLate(EventParticipant participant) {
        if (raceState != RaceState.GRID) return false;

        addRacer(participant);
        bringIn(participant);

        MinecraftServer.getGlobalEventHandler().call(new RaceLeaderboardUpdateEvent(this));

        return true;
    }

    @Override
    protected boolean shouldTrackPlayer(Player player) {
        return (raceState == RaceState.RACE || raceState == RaceState.CHEQUERED_FLAG) && participants.isPlayerActivelyParticipating(player);
    }

    public @Nullable Pos getGridLocation(@NotNull EventParticipant participation) {
        int starting_pos = startOrder.indexOf(participation);

        if (starting_pos == -1) return null;

        List<Pos> grid_locations = track.getGridLocations();

        if (starting_pos >= grid_locations.size()) {
            int over = starting_pos - grid_locations.size(); // this will be extremely funny - crazylegs
            return track.getSpawnLocation().add(0, over, 0);
        }

        return track.getGridLocations().get(starting_pos);
    }

    public boolean gridPlayer(Player player) {
        EventParticipant participant = participants.getParticipantFromActivePlayer(player);

        Pos grid_location = getGridLocation(participant);

        if (grid_location == null) return false;

        releaseFromGrid(player);

        createBoat(player, grid_location).thenAccept(boat -> {
            GridBoatHolder holder = new GridBoatHolder(this, grid_location);

            holder.addPassenger(boat);
        });

        return true;
    }

    public boolean isGridEditable() {
        return raceState == RaceState.GRID;
    }

    public boolean moveOnGrid(UUID participant, int position) {
        EventParticipant moving = participants.getParticipantFromId(participant);

        if (moving == null || position < 1 || position > startOrder.size()) return false;

        List<EventParticipant> order = new ArrayList<>(startOrder);
        order.remove(moving);
        order.add(position - 1, moving);

        return setStartOrder(order);
    }

    public boolean reverseGrid(int percent) {
        return setStartOrder(Seeding.reverse(startOrder, percent));
    }

    /** @param mode one of the {@link Seeding} modes */
    public boolean sortGrid(String mode) {
        return setStartOrder(Seeding.seed(startOrder, EventParticipant::getUuid, mode, track.getId()));
    }

    private boolean setStartOrder(List<EventParticipant> order) {
        if (raceState != RaceState.GRID) return false;

        startOrder.clear();
        startOrder.addAll(order);
        regrid();

        return true;
    }

    private void regrid() {
        tower.clear();

        for (EventParticipant participant : startOrder) {
            RaceParticipant racer = getRacer(participant.getUuid());
            towerEntryCache.put(racer, tower.add(racer));
        }

        for (Player player : participants.getActivelyParticipatingPlayers()) {
            if (player.getInstance() == this) resetPlayer(player);
        }

        MinecraftServer.getGlobalEventHandler().call(new RaceLeaderboardUpdateEvent(this));
    }

    public boolean setGhosted(UUID participant, boolean ghost) {
        if (participants.getParticipantFromId(participant) == null) return false;

        if (ghost) ghosted.add(participant);
        else ghosted.remove(participant);

        refreshGhosts();
        MinecraftServer.getGlobalEventHandler().call(new RaceLeaderboardUpdateEvent(this));

        return true;
    }

    public boolean isGhosted(UUID participant) {
        return ghosted.contains(participant);
    }

    private void updateDeltaGhosts() {
        if (ghostingDelta <= 0 || !collisions) return;

        List<RaceParticipant> order = new ArrayList<>();
        for (ForwardOrdering<RaceParticipant>.Entry entry : tower) order.add(entry.getItem());

        Map<UUID, Set<UUID>> hidden = new HashMap<>();

        for (int ahead = 0; ahead < order.size(); ahead++) {
            for (int behind = ahead + 1; behind < order.size(); behind++) {
                @Nullable Long gap = order.get(behind).getGapTo(order.get(ahead));

                if (gap == null || gap < ghostingDelta) continue;

                hidden.computeIfAbsent(getParticipantId(order.get(ahead)), _ -> new HashSet<>())
                        .add(getParticipantId(order.get(behind)));
            }
        }

        if (hidden.equals(deltaGhosted)) return;

        deltaGhosted = hidden;
        refreshGhosts();
    }

    private void refreshGhosts() {
        getPlayers().forEach(Player::updateViewerRule);
    }

    private boolean canSee(Player viewer, Entity entity) {
        @Nullable EventParticipant looking = participants.getParticipantFromActivePlayer(viewer);

        if (looking == null) return true;

        @Nullable Player other = entity instanceof Player player ? player
                : entity instanceof Boat boat ? boat.getPassengers().stream()
                        .filter(Player.class::isInstance)
                        .map(Player.class::cast)
                        .findFirst().orElse(null)
                : null;

        if (other == null || other == viewer) return true;

        @Nullable EventParticipant seen = participants.getParticipantFromActivePlayer(other);

        if (seen == null) return true;
        if (ghosted.contains(seen.getUuid())) return false;

        return !deltaGhosted.getOrDefault(looking.getUuid(), Set.of()).contains(seen.getUuid());
    }

    @Override
    public boolean quit(Player player) {
        EventParticipant participant = participants.getParticipantFromActivePlayer(player);

        if (participant == null) return false;

        if (!isOnGrid()) return disqualify(participant.getUuid());

        releaseFromGrid(player);
        ghosted.remove(participant.getUuid());

        tower.remove(towerEntryCache.remove(getRacer(participant.getUuid())));
        participants.removeParticipant(participant);

        if (startOrder.remove(participant) && raceState == RaceState.GRID) regrid();

        MinecraftServer.getGlobalEventHandler().call(new RaceLeaderboardUpdateEvent(this));

        return true;
    }

    public RaceTimingTower getTower() {
        return tower;
    }

    public int getTotalLaps() {
        return totalLaps;
    }

    public int getTotalPits() {
        return totalPits;
    }

    public boolean hasCollisions() {
        return collisions;
    }

    public RaceParticipant getRacer(UUID uuid) {
        return racers.get(uuid);
    }

    @Override
    public Pos spawnLocation(Player player) {
        if (isOnGrid()) {
            EventParticipant participant = participants.getParticipantFromActivePlayer(player);
            Pos grid_location = getGridLocation(participant);

            if (grid_location != null) {
                return grid_location;
            }
        }

        return track.getSpawnLocation();
    }

    @Override
    public boolean resetToLastCheckpoint(Player player) {
        if (raceState != RaceState.RACE && raceState != RaceState.CHEQUERED_FLAG) return false;

        @Nullable EventParticipant participant = participants.getParticipantFromActivePlayer(player);
        if (participant == null) return false;

        RaceParticipant racer = getRacer(participant.getUuid());
        if (racer.isDone()) return false;

        int checkpoint = racer.getCurrentLap().getLastReachedCheckpoint();

        // the grid is behind the start line, so anyone who has not crossed it goes back to their slot
        @Nullable Pos location = racer.isInPit() && track.getLocations().containsKey(PIT_RESET) ? track.getLocations().get(PIT_RESET)
                : checkpoint == -1 ? getGridLocation(participant)
                : getCheckpointReset(checkpoint);

        createBoat(player, location != null ? location : track.getSpawnLocation());
        return true;
    }

    @Override
    public void resetPlayer(Player player) {
        EventParticipant participant = participants.getParticipantFromActivePlayer(player);

        player.getInventory().clear();

        if (isOnGrid() && participant != null) {
            disconnectedAt.remove(player.getUuid());

            player.setGameMode(GameMode.ADVENTURE);
            player.getInventory().setItemStack(0, RESET_ITEM);

            if (!gridPlayer(player)) {
                MinecraftServer.getGlobalEventHandler()
                        .call(new GenericErrorMessageEvent(player, Component.translatable("message.race.error.failed_to_grid")));
            }
        } else if (participant != null && !getRacer(participant.getUuid()).isDone()) {
            catchUpClock(player);

            player.setGameMode(GameMode.ADVENTURE);
            player.getInventory().setItemStack(0, RESET_ITEM);
            resetToLastCheckpoint(player);
        } else {
            removeBoat(player);
            player.teleport(track.getSpawnLocation());
            player.setGameMode(GameMode.SPECTATOR);
        }

        if (!collisions) player.sendPacket(no_collision_packet);
        else if (lowCollisions) low_collision_packets.forEach(player::sendPacket);
        else player.sendPacket(vanilla_collision_packet);
    }

    @Override
    public void consume(Player player) {
        super.consume(player);
        interfaceHolder.startWatching(player);
        player.updateViewerRule(entity -> canSee(player, entity));
    }

    @Override
    public void drop(Player player) {
        super.drop(player);
        player.getInventory().clear();
        interfaceHolder.stopWatching(player);
        player.updateViewerRule(null);
    }

    @Override
    public void cleanup() {
        MinecraftServer.getInstanceManager()
                .unregisterInstance(this);

        getTicket().burn();
    }

    @Override
    public RaceState getState() {
        return raceState;
    }

    @Override
    public List<StateChange<RaceState>> getStageChanges() {
        return List.of(
                new StateChange<>("StartCountdown", RaceState.GRID, RaceState.COUNTDOWN, this::startCountdown),
                new StateChange<>("FinishRace", RaceState.RACE, RaceState.CHEQUERED_FLAG, this::finishRace),
                new StateChange<>("Reset", RaceState.COUNTDOWN, RaceState.GRID, this::resetRace),
                new StateChange<>("Reset", RaceState.RACE, RaceState.GRID, this::resetRace),
                new StateChange<>("Reset", RaceState.CHEQUERED_FLAG, RaceState.GRID, this::resetRace)
        );
    }

    private boolean isOnGrid() {
        return raceState == RaceState.GRID || raceState == RaceState.COUNTDOWN;
    }

    private void catchUpClock(Player player) {
        @Nullable Long leftAt = disconnectedAt.remove(player.getUuid());

        if (leftAt == null) return;

        advancePlayerTick(player.getUuid(), (int) (getWorldAge() - Math.max(leftAt, raceStartedAt)));
    }

    private void resetRace() {
        if (raceState == RaceState.GRID || raceState == RaceState.END) return;
        raceState = RaceState.GRID;

        startingCountdown.stop();
        chequeredFlag.stop();

        racers.values().forEach(RaceParticipant::reset);
        ghosted.clear();
        deltaGhosted = Map.of();
        disconnectedAt.clear();
        fastestLap = null;
        resetPlayerTicks();

        regrid();
        refreshGhosts();

        MinecraftServer.getGlobalEventHandler().call(new RaceResetEvent(this));
    }

    public boolean disqualify(UUID participantId) {
        if (raceState != RaceState.RACE && raceState != RaceState.CHEQUERED_FLAG) return false;

        @Nullable EventParticipant participant = participants.getParticipantFromId(participantId);
        if (participant == null) return false;

        RaceParticipant racer = getRacer(participantId);
        if (racer.isDisqualified()) return false;

        racer.disqualified = true;

        tower.remove(towerEntryCache.get(racer));
        towerEntryCache.put(racer, tower.add(racer));

        Player player = participant.getCurrentPlayer();
        if (player.isOnline() && player.getInstance() == this) resetPlayer(player);

        MinecraftServer.getGlobalEventHandler().call(new RaceLeaderboardUpdateEvent(this));

        endIfAllDone();

        return true;
    }

    public List<EventParticipant> getStartOrder() {
        return startOrder;
    }

    public TickCountdown getStartingCountdown() {
        return startingCountdown;
    }

    public TickCountdown getChequeredFlagCountdown() {
        return chequeredFlag;
    }

    public enum RaceState {
        GRID,
        COUNTDOWN,
        RACE,
        CHEQUERED_FLAG,
        END
    }

    public class RaceParticipant implements ForwardOrdering.Orderable<RaceParticipant> {
        private final List<Split> raceSplits = new ArrayList<>();
        private final List<TimedLapResultSource> completedLaps = new ArrayList<>();

        private TimedLapResultSource flap = null;

        private TimedLap currentLap;
        private int globalCheckpointIndex = -1;
        private int nextExpected = 0;

        private int completedLapCount = 0;
        private final List<Integer> pitLaps = new ArrayList<>();

        private boolean finished = false;
        private boolean disqualified = false;

        private boolean inPit = false;

        private Component name;

        private long deltaToAhead = 0;

        RaceParticipant(Component name) {
            this.name = name;
            currentLap = new TimedLap(
                    track,
                    null
            );
        }

        public ForwardOrdering<RaceParticipant>.Entry getTowerEntry() {
            return towerEntryCache.get(this);
        };

        public boolean isOnline() {
            return participants.getParticipantFromId(getParticipantId(this)).getCurrentPlayer().isOnline();
        }

        public Component getDisplayName() {
            return isGhosted(getParticipantId(this))
                    ? Component.text("\uD83D\uDC7B ").append(name).color(NamedTextColor.GRAY)
                    : name;
        }

        public Component getName() {
            return name;
        }

        public @Nullable TimedLap nextCheckpoint(Split split) {
            if (isDone()) return null;

            boolean completed = currentLap.advanceCheckpoint(split);

            if (completedLapCount < totalLaps) raceSplits.add(split);

            nextExpected++;
            globalCheckpointIndex++;

            if (!completed) return null;

            TimedLap old = newLap(split);
            nextExpected = track.wrapCheckpointIndex(1);

            return old;
        }

        private TimedLap newLap(Split split) {
            TimedLapResultSource lap = TimedLapResult.freeze(currentLap);

            completedLaps.add(lap);

            completedLapCount++;

            if (flap == null || lap.getTime() < flap.getTime()) {
                flap = lap;
            }

            TimedLap completedLap = currentLap;

            boolean flagged = raceState == RaceState.CHEQUERED_FLAG || (completedLapCount >= totalLaps && hasServedPits());

            if (!flagged) {
                currentLap = new TimedLap(
                        track,
                        flap,
                        split
                );
            } else {
                finished = true;
            }

            return completedLap;
        }

        boolean pit() {
            if (isDone() || pitLaps.contains(completedLapCount + 1)) return false;

            pitLaps.add(completedLapCount + 1);

            return true;
        }

        void reset() {
            raceSplits.clear();
            completedLaps.clear();
            flap = null;
            currentLap = new TimedLap(track, null);

            globalCheckpointIndex = -1;
            nextExpected = 0;
            completedLapCount = 0;
            pitLaps.clear();

            finished = false;
            disqualified = false;
            inPit = false;
            deltaToAhead = 0;
        }

        public long getDeltaToAhead() {
            return deltaToAhead;
        }

        public @Nullable Long getGapTo(RaceParticipant other) {
            int shared = Math.min(raceSplits.size(), other.raceSplits.size()) - 1;

            if (shared < 0) return null;

            return raceSplits.get(shared).ms() - other.raceSplits.get(shared).ms();
        }

        @Override
        public boolean betterThan(RaceParticipant other) {
            if (disqualified != other.disqualified) return other.disqualified;

            if (raceState == RaceState.GRID || raceState == RaceState.COUNTDOWN) {
                int this_start = startOrder.indexOf(participants.getParticipantFromId(getParticipantId(this)));
                int other_start = startOrder.indexOf(participants.getParticipantFromId(getParticipantId(other)));

                if (this_start == -1) return false;

                return this_start < other_start;
            }

            int mine = getRaceSplits().size();
            int theirs = other.getRaceSplits().size();

            int shared = Math.min(mine, theirs) - 1;
            long delta = shared < 0 ? 0 : getRaceSplits().get(shared).ms() - other.getRaceSplits().get(shared).ms();

            if (mine > theirs) {
                deltaToAhead = 0;
                return true;
            };

            deltaToAhead = delta;

/*            if (mine > theirs) return Math.min(delta, -1);
            if (mine < theirs) return Math.max(delta, 0);*/

            return delta <= 0;
        }

        public int getNextExpected() {
            return track.wrapCheckpointIndex(nextExpected);
        }

        public @NotNull TimedLap getCurrentLap() { return currentLap; }

        public List<Split> getRaceSplits() {
            return raceSplits;
        }

        public int getGlobalCheckpointIndex() { return globalCheckpointIndex; }

        public List<TimedLapResultSource> getCompletedLaps() { return completedLaps; }

        public int getCompletedLapCount() { return completedLapCount; }

        public int getCurrentLapNumber() {
            if (raceSplits.isEmpty()) return 0;

            return Math.min(completedLapCount + 1, totalLaps);
        }

        public int getCompletedPitCount() { return pitLaps.size(); }

        public boolean isFinished() { return finished; }

        public boolean isDisqualified() { return disqualified; }

        public boolean isDone() { return finished || disqualified; }

        public boolean isInPit() { return inPit; }

        public boolean hasServedPits() { return pitLaps.size() >= totalPits; }
    }
}