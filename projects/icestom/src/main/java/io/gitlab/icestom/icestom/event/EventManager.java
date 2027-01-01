package io.gitlab.icestom.icestom.event;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.lua.LuaEvent;
import io.gitlab.icestom.icestom.event.lua.LuaEventInput;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import net.hollowcube.luau.compiler.LuauCompileException;
import net.hollowcube.luau.compiler.LuauCompiler;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

public class EventManager {

    private static final Logger log = LoggerFactory.getLogger(EventManager.class);

    private static final Pattern DEFINITION_NAME = Pattern.compile("[A-Za-z0-9_-]{1,64}[.]luau?");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path folder;
    private final LuauCompiler compiler = LuauCompiler.builder().build();

    // Keyed by instance id. One definition can have any number of instances.
    private final Map<UUID, EventInstance> instances = Collections.synchronizedMap(new LinkedHashMap<>());

    /** A loaded copy of a definition, from creation until it finishes or is cancelled. */
    public record EventInstance(String definition, LuaEvent<EventParticipant> event, Map<String, Object> inputValues) {
        public UUID id() {
            return event.getId();
        }
    }

    public EventManager(Path folder) {
        this.folder = folder;

        boolean _ = folder.toFile().mkdirs();
    }

    public List<EventInstance> getInstances() {
        synchronized (instances) {
            return List.copyOf(instances.values());
        }
    }

    public @Nullable EventInstance getInstance(UUID id) {
        return instances.get(id);
    }

    /** The events of all instances, including those not yet started. */
    public List<IceStomEvent<EventParticipant>> getActiveEvents() {
        List<IceStomEvent<EventParticipant>> result = new ArrayList<>();

        for (EventInstance instance : getInstances()) result.add(instance.event());

        return Collections.unmodifiableList(result);
    }

    public @Nullable IceStomEvent<EventParticipant> getActiveEvent(UUID id) {
        EventInstance instance = instances.get(id);

        return instance == null ? null : instance.event();
    }

    /** Loads a new instance of a definition without starting it. */
    public EventInstance createInstance(String definition) throws IOException, LuauCompileException {
        byte[] source = Files.readAllBytes(resolve(definition));
        byte[] bytecode = compiler.compile(source);

        LuaEvent<EventParticipant> luaEvent = new LuaEvent<>(definition, bytecode);
        EventInstance instance = new EventInstance(definition, luaEvent, new java.util.concurrent.ConcurrentHashMap<>());

        instances.put(instance.id(), instance);

        luaEvent.futureWorkSetFuture.thenAccept(resultsFuture -> resultsFuture.whenComplete((_, _) -> {
            luaEvent.cleanup();
            instances.remove(instance.id());
        }));

        return instance;
    }

    /** Sets input values from their text form. A null or blank value clears the input. All or nothing. */
    public synchronized void setInputs(UUID id, Map<String, String> raw) {
        EventInstance instance = requireUnstarted(id);

        Map<String, Object> parsed = new HashMap<>();
        Set<String> cleared = new HashSet<>();

        raw.forEach((key, value) -> {
            LuaEventInput<?> input = instance.event().getInputs().get(key);
            if (input == null) throw new IllegalArgumentException("This event has no input called " + key);

            if (value == null || value.isBlank()) cleared.add(key);
            else parsed.put(key, parse(key, input.type(), value));
        });

        instance.inputValues().keySet().removeAll(cleared);
        instance.inputValues().putAll(parsed);
    }

    public synchronized CompletableFuture<EventStage.WorkSet> startInstance(UUID id, List<EventParticipant> participants) {
        EventInstance instance = requireUnstarted(id);

        String missing = String.join(", ", instance.event().getInputs().keySet().stream()
                .filter(key -> !instance.inputValues().containsKey(key))
                .sorted()
                .toList());

        if (!missing.isEmpty()) throw new IllegalStateException("Missing inputs: " + missing);

        return instance.event().begin(
                new EventStage.WorkSet(participants, List.of(), Map.of()),
                Map.copyOf(instance.inputValues())
        );
    }

    /** Cancels an instance, started or not. Returns false if there is no such instance. */
    public boolean cancelInstance(UUID id) {
        EventInstance instance = instances.remove(id);

        if (instance == null) return false;

        instance.event().cleanup();

        return true;
    }

    private EventInstance requireUnstarted(UUID id) {
        EventInstance instance = instances.get(id);

        if (instance == null) throw new NoSuchElementException("No instance with that id");
        if (instance.event().isStarted()) throw new IllegalStateException("Instance already started");

        return instance;
    }

    private static Object parse(String key, Class<?> type, String raw) {
        String text = raw.trim();

        try {
            if (type == String.class || type == Object.class) return raw;

            if (type == Boolean.class) {
                if (text.equalsIgnoreCase("true")) return true;
                if (text.equalsIgnoreCase("false")) return false;
                throw new IllegalArgumentException("Input " + key + " must be true or false");
            }

            if (type == Integer.class) return new BigDecimal(text).intValueExact();
            if (type == Long.class) return new BigDecimal(text).longValueExact();

            if (type == Double.class || type == Number.class || type == Float.class) {
                double number = new BigDecimal(text).doubleValue();
                if (!Double.isFinite(number)) throw new IllegalArgumentException("Input " + key + " is out of range");
                if (type == Float.class) return (float) number;
                return number;
            }

            if (type == UUID.class) return UUID.fromString(text);

            if (type == LuaEventInput.Track.class) {
                if (!IceStom.getInstance().getTrackLibrary().getAvailableTracks().contains(raw)) {
                    throw new IllegalArgumentException("Input " + key + ": there is no track called " + raw);
                }

                return new LuaEventInput.Track(raw);
            }
        } catch (NumberFormatException | ArithmeticException e) {
            throw new IllegalArgumentException("Input " + key + " must be a valid " + type.getSimpleName().toLowerCase(Locale.ROOT));
        }

        throw new IllegalArgumentException("Input " + key + " has an unsupported type: " + type.getSimpleName());
    }

    public EventStage findParticipatingStage(Player player) {
        for (IceStomEvent<EventParticipant> activeEvent : getActiveEvents()) {
            for (EventStage loadedStage : activeEvent.getLoadedStages()) {
                if (loadedStage instanceof WorkSetHolder holder) {
                    if (holder.getWorkSet().isPlayerParticipating(player.getUuid())) {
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