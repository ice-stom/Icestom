package io.gitlab.icestom.icestom.event;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.lua.LuaEvent;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import net.hollowcube.luau.compiler.LuauCompileException;
import net.hollowcube.luau.compiler.LuauCompiler;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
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

    private final Set<IceStomEvent<EventParticipant>> events = java.util.concurrent.ConcurrentHashMap.newKeySet();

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

    public LuaEvent<EventParticipant> loadLuauEvent(String name) throws IOException, LuauCompileException {
        byte[] source = Files.readAllBytes(resolve(name));
        byte[] bytecode = compiler.compile(source);

        LuaEvent<EventParticipant> luaEvent = new LuaEvent<>(name, bytecode);

        events.add(luaEvent);

        luaEvent.futureResultsFuture.thenAccept(resultsFuture -> resultsFuture.whenComplete((_, _) -> {
            luaEvent.cleanup();
            events.remove(luaEvent);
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
        if (!(player.getInstance() instanceof Quittable stage) || !stage.quit(player)) return false;

        player.setInstance((Instance) IceStom.getInstance().getSpawnInstance());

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

    public List<Player> getSignedUpPlayers(String definition) {
        return readSignups(all -> {
            Signups sheet = all.get(definition);

            if (sheet == null) return List.of();

            List<Player> players = new ArrayList<>();

            for (UUID uuid : sheet.getDrivers()) addOnline(players, uuid);
            for (UUID uuid : sheet.getReserves()) addOnline(players, uuid);

            return players;
        });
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