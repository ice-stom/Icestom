package io.gitlab.icestom.icestom.event.lua;

import io.gitlab.icestom.icestom.event.event.EventParticipant;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.event.IceStomEvent;
import io.gitlab.icestom.icestom.event.HeatPlan;
import io.gitlab.icestom.icestom.event.EventManager;
import io.gitlab.icestom.icestom.event.Result;
import io.gitlab.icestom.icestom.event.StageResults;
import io.gitlab.icestom.icestom.event.Seeding;
import io.gitlab.icestom.icestom.event.stage.InvalidStageArgumentsException;
import io.gitlab.icestom.lua.EmptyModuleResolver;
import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaPrint;
import io.gitlab.icestom.lua.UserdataWrapper;
import net.hollowcube.luau.BuilinLibrary;
import net.hollowcube.luau.LuaError;
import net.hollowcube.luau.LuaState;
import net.kyori.adventure.key.Key;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.CompletableFuture;

import static io.gitlab.icestom.lua.UserdataWrapper.erasedClass;

public class LuaEvent<Participant extends EventParticipant> extends IceStomEvent<Participant> {

    private static final LuaState vm;
    private static final Logger log = LoggerFactory.getLogger(LuaEvent.class);

    private static final UserdataWrapper<Result<EventParticipant>> resultUserdataWrapper = new UserdataWrapper<>(erasedClass(Result.class));
    private static final UserdataWrapper<LuaEvent<?>> eventUserdataWrapper = new UserdataWrapper<>(erasedClass(LuaEvent.class));
    private static final UserdataWrapper<LuaStage> stageUserdataWrapper = new UserdataWrapper<>(erasedClass(LuaStage.class));
    private static final UserdataWrapper<LuaStageFuture> stageFutureUserdataWrapper = new UserdataWrapper<>(erasedClass(LuaStageFuture.class));

    static {
        vm = LuaState.newState();

        vm.openRequire(new EmptyModuleResolver());
        vm.openLibs(
                BuilinLibrary.BASE,
                BuilinLibrary.DEBUG,
                BuilinLibrary.COROUTINE,
                BuilinLibrary.MATH,
                BuilinLibrary.STRING,
                BuilinLibrary.TABLE,
                BuilinLibrary.BIT32);

        resultUserdataWrapper.register(vm);
        eventUserdataWrapper.register(vm);
        stageUserdataWrapper.register(vm);
        stageFutureUserdataWrapper.register(vm);

        vm.newTable();

        vm.setReadOnly(-1, true);
        vm.requireRegisterModule("@icestom");

        vm.sandbox();
    }

    private final String stageName;

    private final LuaState lua;
    private final int threadRef;
    private Integer eventFn;

    public LuaEvent(String filename, byte[] bytecode) {
        super(EventManager.eventName(filename));

        lua = vm.newThread();
        threadRef = vm.ref(-1);
        vm.pop(1);
        lua.sandboxThread();

        LuaPrint.register(lua, LoggerFactory.getLogger("LuaEvent@" + filename));

        lua.load("@" + filename, bytecode);

        lua.call(0, 2);

        int manifestIndex = lua.absIndex(-2);
        int eventIndex = lua.absIndex(-1);

        final Map<String, Object> manifest = new HashMap<>();

        lua.pushNil();

        while (lua.next(manifestIndex)) {
            String key = lua.checkString(-2);

            Object value = switch (lua.type(-1)) {
                case BOOLEAN -> lua.toBoolean(-1);
                case NUMBER -> lua.toNumber(-1);
                case INTEGER -> lua.toInteger(-1);
                case STRING -> lua.toString(-1);
                default -> throw new InvalidEventManifestException(
                        "Unsupported type for key " + key
                );
            };

            manifest.put(key, value);

            lua.pop(1);
        }

        eventFn = lua.ref(eventIndex);

        lua.pop(2);

        Object name = manifest.get("name");

        if (name == null) throw new InvalidEventManifestException("Missing 'name'");
        if (!(name instanceof String nameString)) throw new InvalidEventManifestException("'name' isn't a string");

        this.stageName = nameString;
    }

    @LuaMethod("make_stage")
    protected LuaStage makeStage(String key, Map<String, Object> options) {
        Key namespacedKey = Key.key(key);

        EventStage stage = EventStage.makeStage(namespacedKey, options).join();

        addStage(stage);

        return new LuaStage(this, stage);
    }

    @LuaMethod("run_heats")
    protected List<Result<EventParticipant>> runHeats(String key, Map<String, Object> options, List<Result<EventParticipant>> results) {
        if (!(options.getOrDefault("heat_fill", Seeding.KEEP) instanceof String fill)) throw new InvalidStageArgumentsException("'heat_fill' isn't a string");
        if (!(options.get("name") instanceof String name)) throw new InvalidStageArgumentsException("'name' isn't a string");

        String track = options.get("track") instanceof String id ? id : "";

        HeatPlan plan = HeatPlan.of(options);
        List<List<Result<EventParticipant>>> heats = plan.assign(
                Seeding.seed(withPendingEntrants(results), result -> result.getParticipant().getUuid(), fill, track)
        );

        Map<Integer, List<Result<EventParticipant>>> heatResults = new HashMap<>();
        List<Result<EventParticipant>> promoted = List.of();

        for (int heat : plan.runOrder(heats.size())) {
            List<Result<EventParticipant>> entrants = new ArrayList<>(heats.get(heat));
            entrants.addAll(promoted);

            if (entrants.isEmpty()) continue;

            Map<String, Object> heatOptions = new HashMap<>(options);
            if (heats.size() > 1) heatOptions.put("name", name + " Heat " + (heat + 1));

            EventStage stage = EventStage.makeStage(Key.key(key), heatOptions).join();
            addStage(stage);

            List<Result<EventParticipant>> finished = beginStage(stage, entrants).join();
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

        if (heats.size() > 1) recordResults(new StageResults(name, combined, false));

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
    public CompletableFuture<List<Result<EventParticipant>>> begin(
            List<Result<EventParticipant>> results
    ) {
        futureResultsFuture.complete(CompletableFuture.supplyAsync(() -> {
            lua.getRef(eventFn);

            eventUserdataWrapper.push(lua, this);

            resultUserdataWrapper.pushList(
                    lua,
                    results
            );

            try {
                lua.call(2, 1);
            } catch (LuaError e) {
                log.error("LuaEvent main failed\n{}", LuaPrint.traceback(lua, e.getMessage()));
                throw e;
            }

            List<Result<EventParticipant>> output = resultUserdataWrapper.readList(
                    lua,
                    -1
            );

            lua.pop(1);

            recordResults(new StageResults(getStageName(), output, true));

            return output;
        }));

        return futureResultsFuture.join();
    }

    @Override
    public void cleanup() {
        super.cleanup();

        if (eventFn != null) {
            lua.unref(eventFn);
            eventFn = null;
        }

        vm.unref(threadRef);
    }

    public static class InvalidEventManifestException extends RuntimeException {
        public InvalidEventManifestException(String message) {
            super(message);
        }
    }
}
