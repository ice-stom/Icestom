package io.gitlab.icestom.icestom.event;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.lua.LuaEvent;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.web.EventDocument;
import io.gitlab.icestom.icestom.web.LuauWriter;
import net.hollowcube.luau.compiler.LuauCompileException;
import net.hollowcube.luau.compiler.LuauCompiler;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

public class EventManager {

    private static final Logger log = LoggerFactory.getLogger(EventManager.class);

    private static final Pattern DEFINITION_NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}[.]luau?");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path folder;
    private final LuauCompiler compiler = LuauCompiler.builder().build();

    private static final int FINISHED_EVENTS_KEPT = 20;

    private final Set<IceStomEvent<EventParticipant>> events = new HashSet<>();

    private final Deque<IceStomEvent<EventParticipant>> finishedEvents = new ArrayDeque<>();

    private final Map<UUID, ReadyCheck> readyChecks = new HashMap<>();

    private final Map<UUID, String> selectedEvents = new HashMap<>();

    private final Path signupsFile;
    private final Map<String, Signups> signups;

    public EventManager(Path folder) {
        this.folder = folder;
        this.signupsFile = folder.resolve("signups.json");

        boolean _ = folder.toFile().mkdirs();

        try {
            this.signups = Files.exists(signupsFile)
                    ? GSON.fromJson(Files.readString(signupsFile), new TypeToken<HashMap<String, Signups>>() {}.getType())
                    : new HashMap<>();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read " + signupsFile, e);
        }
    }

    public Set<IceStomEvent<EventParticipant>> getActiveEvents() {
        return events;
    }

    public @Nullable IceStomEvent<EventParticipant> getActiveEvent(UUID id) {
        return events.stream()
                .filter(event -> event.getId().equals(id))
                .findFirst()
                .orElse(null);
    }

    public List<IceStomEvent<EventParticipant>> getFinishedEvents() {
        synchronized (finishedEvents) {
            return List.copyOf(finishedEvents);
        }
    }

    public @Nullable IceStomEvent<EventParticipant> getEventWithResults(UUID id) {
        IceStomEvent<EventParticipant> active = getActiveEvent(id);
        if (active != null) return active;

        return getFinishedEvents().stream().filter(event -> event.getId().equals(id)).findFirst().orElse(null);
    }

    public static String eventName(String definition) {
        return definition.replaceFirst("[.]luau?$", "");
    }

    public @Nullable IceStomEvent<EventParticipant> getActiveEvent(String name) {
        return events.stream().filter(event -> event.getName().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    public @Nullable IceStomEvent<EventParticipant> findEvent(String nameOrId, boolean includeFinished) {
        IceStomEvent<EventParticipant> active = getActiveEvent(nameOrId);
        if (active != null) return active;

        UUID id = null;
        try {
            id = UUID.fromString(nameOrId);
        } catch (IllegalArgumentException ignored) {}

        if (id != null) {
            IceStomEvent<EventParticipant> byId = includeFinished ? getEventWithResults(id) : getActiveEvent(id);
            if (byId != null) return byId;
        }

        if (!includeFinished) return null;

        for (IceStomEvent<EventParticipant> finished : getFinishedEvents()) {
            if (finished.getName().equalsIgnoreCase(nameOrId)) return finished;
        }

        return null;
    }

    public void selectEvent(UUID player, String name) {
        selectedEvents.put(player, name);
    }

    public @Nullable String getSelectedEvent(UUID player) {
        return selectedEvents.get(player);
    }

    public boolean cloneDefinition(String source, String target) throws IOException {
        if (!definitionExists(source) || Files.exists(resolve(target))) return false;

        Files.copy(resolve(source), resolve(target));

        boolean open = readSignups(all -> all.get(source) != null && all.get(source).isOpen());
        if (open) editSignups(target, sheet -> { sheet.setOpen(true); return null; });

        return true;
    }

    public LuaEvent<EventParticipant> loadLuauEvent(String name) throws IOException, LuauCompileException {
        if (getActiveEvent(eventName(name)) != null) throw new IllegalStateException(eventName(name) + " is already running");

        byte[] source = Files.readAllBytes(resolve(name));
        byte[] bytecode = compiler.compile(source);

        LuaEvent<EventParticipant> luaEvent = new LuaEvent<>(name, bytecode);

        events.add(luaEvent);

        luaEvent.futureResultsFuture.thenAccept(resultsFuture -> resultsFuture.thenRun(() -> {
            luaEvent.cleanup();
            events.remove(luaEvent);

            synchronized (finishedEvents) {
                finishedEvents.addFirst(luaEvent);
                if (finishedEvents.size() > FINISHED_EVENTS_KEPT) finishedEvents.removeLast();
            }
        }));

        return luaEvent;
    }

    public boolean cancelEvent(UUID id) {
        IceStomEvent<EventParticipant> event = getActiveEvent(id);

        if (event == null || !event.isRunning()) return false;

        event.cleanup();
        events.remove(event);

        return true;
    }

    public EventStage findParticipatingStage(Player player) {
        for (IceStomEvent<EventParticipant> activeEvent : events) {
            for (EventStage loadedStage : activeEvent.getLoadedStages()) {
                if (IceStomEvent.hasEnded(loadedStage)) continue;

                if (loadedStage instanceof ParticipantStoreHolder holder) {
                    if (holder.getParticipants().isPlayerParticipating(player.getUuid())) {
                        return loadedStage;
                    }
                }
            }
        }

        return null;
    }

    public boolean quit(Player player) {
        return player.getInstance() instanceof EventStage stage && remove(stage, player);
    }

    public boolean remove(EventStage stage, Player player) {
        if (!(stage instanceof Quittable quittable) || !quittable.quit(player)) return false;

        Player online = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(player.getUuid());

        if (online != null && online.getInstance() == stage) {
            stage.drop(online);
            IceStom.getInstance().getSpawnInstance().consume(online);
        }

        return true;
    }

    public boolean joinLate(EventStage stage, Player player) {
        if (!(player instanceof EventParticipant participant) || findParticipatingStage(player) != null) return false;

        return stage instanceof LateJoinable joinable && joinable.joinLate(participant);
    }

    public @Nullable EventStage addToEvent(IceStomEvent<EventParticipant> event, Player player) {
        if (!(player instanceof EventParticipant participant) || findParticipatingStage(player) != null) return null;

        @Nullable EventStage current = event.getCurrentStage();
        if (current != null && joinLate(current, player)) return current;

        return event.queueEntrant(participant) ? event : null;
    }

    public void readyCheck(Player initiator, ParticipantStoreHolder stage) {
        startReadyCheck(initiator.getUuid(), stage).open();
    }

    public ReadyCheck startReadyCheck(UUID initiator, ParticipantStoreHolder stage) {
        ReadyCheck existing = readyChecks.get(initiator);

        if (existing == null) {
            List<UUID> drivers = stage.getParticipants().getParticipants().stream()
                    .map(participant -> participant.getCurrentPlayer().getUuid())
                    .toList();

            existing = new ReadyCheck(initiator, stage, drivers, () -> readyChecks.remove(initiator));
            readyChecks.put(initiator, existing);
        }

        return existing;
    }

    public @Nullable ReadyCheck getReadyCheck(ParticipantStoreHolder stage) {
        return readyChecks.values().stream().filter(check -> check.getStage() == stage).findFirst().orElse(null);
    }

    public boolean endReadyCheck(Player initiator) {
        ReadyCheck check = readyChecks.get(initiator.getUuid());

        if (check == null) return false;

        check.end();
        return true;
    }

    public synchronized <T> T editSignups(String definition, Function<Signups, T> edit) {
        T result = edit.apply(signups.computeIfAbsent(definition, _ -> new Signups()));

        saveSignups();

        return result;
    }

    private void saveSignups() {
        try {
            Files.writeString(signupsFile, GSON.toJson(signups), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.error("Failed to save sign-ups to {}", signupsFile, e);
        }
    }

    public synchronized <T> T readSignups(Function<Map<String, Signups>, T> read) {
        return read.apply(Collections.unmodifiableMap(signups));
    }

    public List<Player> getSignedUpPlayers(String definition, boolean drivers, boolean reserves) {
        return readSignups(all -> {
            Signups sheet = all.get(definition);

            if (sheet == null) return List.of();

            List<Player> players = new ArrayList<>();

            if (drivers) for (UUID uuid : sheet.getDrivers()) addOnline(players, uuid);
            if (reserves) for (UUID uuid : sheet.getReserves()) addOnline(players, uuid);

            return players;
        });
    }

    public @Nullable String getTrack(String definition) {
        try {
            EventDocument document = LuauWriter.read(readDefinition(definition));

            if (document == null) return null;

            return document.stages().stream()
                    .map(stage -> stage.options().get("track"))
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .findFirst().orElse(null);
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }

    private static void addOnline(List<Player> players, UUID uuid) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);

        if (player != null) players.add(player);
    }

    public List<String> getEventDefinitions() {
        File[] files = folder.toFile().listFiles((file, name) ->
                name.endsWith(".lua") || name.endsWith(".luau")
        );

        if (files == null) return List.of();

        return Arrays.stream(files).map(File::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    public String readDefinition(String name) throws IOException {
        return Files.readString(resolve(name), StandardCharsets.UTF_8);
    }

    public void writeDefinition(String name, String source) throws IOException {
        Files.writeString(resolve(name), source, StandardCharsets.UTF_8);
    }

    public boolean deleteDefinition(String name) throws IOException {
        if (!Files.deleteIfExists(resolve(name))) return false;

        synchronized (this) {
            if (signups.remove(name) != null) saveSignups();
        }

        return true;
    }

    public boolean definitionExists(String name) {
        return DEFINITION_NAME.matcher(name).matches() && Files.isRegularFile(folder.resolve(name));
    }

    public void compile(String source) throws LuauCompileException {
        byte[] _ = compiler.compile(source.getBytes(StandardCharsets.UTF_8));
    }

    private Path resolve(String name) {
        if (!DEFINITION_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Illegal event definition name: " + name);
        }

        return folder.resolve(name);
    }
}
