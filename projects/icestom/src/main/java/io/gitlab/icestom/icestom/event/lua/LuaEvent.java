package io.gitlab.icestom.icestom.event.lua;

import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.event.IceStomEvent;
import io.gitlab.icestom.icestom.event.HeatPlan;
import io.gitlab.icestom.icestom.event.Result;
import io.gitlab.icestom.icestom.event.Seeding;
import io.gitlab.icestom.icestom.event.stage.InvalidStageArgumentsException;
import io.gitlab.icestom.lua.EmptyModuleResolver;
import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaPrint;
import io.gitlab.icestom.lua.LuaSandbox;
import io.gitlab.icestom.lua.UserdataWrapper;
import net.hollowcube.luau.BuilinLibrary;
import net.hollowcube.luau.LuaError;
import net.hollowcube.luau.LuaState;
import net.kyori.adventure.key.Key;
import net.minestom.server.instance.Instance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;

import static io.gitlab.icestom.lua.UserdataWrapper.erasedClass;

public class LuaEvent<Participant extends EventParticipant> extends IceStomEvent<Participant> {

    private static final long MEMORY_LIMIT_BYTES = 16L * 1024 * 1024;
    private static final Duration SCRIPT_TIME = Duration.ofSeconds(5);
    private static final Logger log = LoggerFactory.getLogger(LuaEvent.class);

    private static final UserdataWrapper<Result<EventParticipant>> resultUserdataWrapper = new UserdataWrapper<>(erasedClass(Result.class));
    private static final UserdataWrapper<LuaEvent<?>> eventUserdataWrapper = new UserdataWrapper<>(erasedClass(LuaEvent.class));
    private static final UserdataWrapper<LuaStage> stageUserdataWrapper = new UserdataWrapper<>(erasedClass(LuaStage.class));
    private static final UserdataWrapper<LuaStageFuture> stageFutureUserdataWrapper = new UserdataWrapper<>(erasedClass(LuaStageFuture.class));

    private final String stageName;
    private final String filename;
    private final LuaSandbox sandbox = new LuaSandbox(MEMORY_LIMIT_BYTES, SCRIPT_TIME);

    private LuaState lua;
    private boolean cleanedUp;

    public LuaEvent(String filename, byte[] bytecode) {
        this.filename = filename;
        try {
            setUp();
            this.stageName = sandbox.run(() -> load(bytecode));
        } catch (Throwable t) {
            sandbox.close();
            throw t;
        }
    }

    private void setUp() {
        LuaState vm = sandbox.state();

        vm.openRequire(new EmptyModuleResolver());
        vm.openLibs(BuilinLibrary.BASE);
        vm.openLibs(BuilinLibrary.DEBUG);

        resultUserdataWrapper.register(vm);
        eventUserdataWrapper.register(vm);
        stageUserdataWrapper.register(vm);
        stageFutureUserdataWrapper.register(vm);

        vm.newTable();
        vm.setReadOnly(-1, true);
        vm.requireRegisterModule("@icestom");
        vm.pop(1);

        LuaPrint.register(vm, LoggerFactory.getLogger("LuaEvent@" + filename), sandbox.arena());

        vm.sandbox();

        lua = vm.newThread();
        lua.sandboxThread();
    }

    private String load(byte[] bytecode) {
        lua.load("@" + filename, bytecode);

        lua.newTable();
        lua.pushString("track");
        lua.pushString("67circuit");
        lua.setTable(-3);

        lua.call(1, 2);

        int manifestIndex = lua.absIndex(-2);
        final Map<String, Object> manifest = new HashMap<>();

        lua.pushNil();
        while (lua.next(manifestIndex)) {
            String key = lua.checkString(-2);

            Object value = switch (lua.type(-1)) {
                case BOOLEAN -> lua.toBoolean(-1);
                case NUMBER -> lua.toNumber(-1);
                case INTEGER -> lua.toInteger(-1);
                case STRING -> lua.toString(-1);
                default -> throw new InvalidEventManifestException("Unsupported type for key " + key);
            };

            manifest.put(key, value);
            lua.pop(1);
        }

        lua.remove(manifestIndex);

        Object name = manifest.get("name");

        if (name == null) throw new InvalidEventManifestException("Missing 'name'");
        if (!(name instanceof String nameString)) throw new InvalidEventManifestException("'name' isn't a string");

        return nameString;
    }

    private EventStage createStage(Key key, Map<String, Object> options) {
        sandbox.checkCancelled();
        EventStage stage = sandbox.await(EventStage.makeStage(key, options).thenApply(made -> (EventStage) made));
        addStage(stage);
        return stage;
    }

    List<Result<EventParticipant>> await(CompletableFuture<List<Result<EventParticipant>>> future) {
        return sandbox.await(future);
    }

    CompletableFuture<List<Result<EventParticipant>>> beginStage(EventStage stage, List<Result<EventParticipant>> results) {
        sandbox.checkCancelled();
        return stage.begin(results);
    }

    @LuaMethod("make_stage")
    protected LuaStage makeStage(String key, Map<String, Object> options) {
        Key namespacedKey = Key.key(key);

        return new LuaStage(this, createStage(namespacedKey, options));
    }

    @LuaMethod("run_heats")
    protected List<Result<EventParticipant>> runHeats(String key, Map<String, Object> options, List<Result<EventParticipant>> results) {
        if (!(options.getOrDefault("heat_fill", Seeding.KEEP) instanceof String fill)) throw new InvalidStageArgumentsException("'heat_fill' isn't a string");
        if (!(options.get("name") instanceof String name)) throw new InvalidStageArgumentsException("'name' isn't a string");

        String track = options.get("track") instanceof String id ? id : "";

        HeatPlan plan = HeatPlan.of(options);
        List<List<Result<EventParticipant>>> heats = plan.assign(
                Seeding.seed(results, result -> result.getParticipant().getUuid(), fill, track)
        );

        Map<Integer, List<Result<EventParticipant>>> heatResults = new HashMap<>();
        List<Result<EventParticipant>> promoted = List.of();

        for (int heat : plan.runOrder(heats.size())) {
            List<Result<EventParticipant>> entrants = new ArrayList<>(heats.get(heat));
            entrants.addAll(promoted);

            if (entrants.isEmpty()) continue;

            Map<String, Object> heatOptions = new HashMap<>(options);
            if (heats.size() > 1) heatOptions.put("name", name + " Heat " + (heat + 1));

            EventStage stage = createStage(Key.key(key), heatOptions);

            List<Result<EventParticipant>> finished = await(beginStage(stage, entrants));
            heatResults.put(heat, finished);

            promoted = List.copyOf(finished.subList(0, Math.min(plan.promote(), finished.size())));
        }

        List<Result<EventParticipant>> combined = new ArrayList<>();
        Set<EventParticipant> placed = new HashSet<>();

        for (int heat : plan.rankOrder(heats.size())) {
            for (Result<EventParticipant> result : heatResults.getOrDefault(heat, List.of())) {
                if (placed.add(result.getParticipant())) combined.add(result);
            }
        }

        return combined;
    }

    @LuaMethod("makeStage")
    @Deprecated
    protected LuaStage makeStageDelegate(String key, Map<String, Object> options) {
        log.warn("LuaEvent used deprecated `:makeStage()`! Please move to `:make_stage()` (sorry)");
        return makeStage(key, options);
    }

    @Override
    public String getStageName() {
        return stageName;
    }

    @Override
    public synchronized CompletableFuture<List<Result<EventParticipant>>> begin(
            List<Result<EventParticipant>> results
    ) {
        if (futureResultsFuture.isDone()) throw new IllegalStateException("Event already started");

        futureResultsFuture.complete(CompletableFuture.supplyAsync(() -> {
            try {
                return sandbox.run(() -> runScript(results));
            } finally {
                sandbox.close();
            }
        }, task -> Thread.ofPlatform().daemon().name("LuaEvent-" + filename).start(task)));

        return futureResultsFuture.join();
    }

    private List<Result<EventParticipant>> runScript(List<Result<EventParticipant>> results) {
        eventUserdataWrapper.push(lua, this);
        resultUserdataWrapper.pushList(lua, results);

        try {
            lua.call(2, 1);
        } catch (LuaError e) {
            if (!sandbox.isCancelled()) {
                log.error("LuaEvent main failed\n{}", LuaPrint.traceback(lua, e.getMessage()));
            }
            throw e;
        }

        return resultUserdataWrapper.readList(lua, -1);
    }

    @Override
    public void cleanup() {
        synchronized (this) {
            if (cleanedUp) return;
            cleanedUp = true;
        }

        boolean started = futureResultsFuture.isDone();

        if (started) futureResultsFuture.join().completeExceptionally(new EventCancelledException());
        sandbox.cancel();
        if (started) super.cleanup();
    }

    public static class InvalidEventManifestException extends RuntimeException {
        public InvalidEventManifestException(String message) {
            super(message);
        }
    }

    @Override
    public Instance getTransferDestination() {
        throw new RuntimeException("not implemented");
    }
}