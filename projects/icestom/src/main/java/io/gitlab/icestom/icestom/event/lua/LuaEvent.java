package io.gitlab.icestom.icestom.event.lua;

import io.gitlab.icestom.icestom.event.*;
import io.gitlab.icestom.icestom.event.lua.lib.LuaInputs;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.lua.*;
import jdk.jfr.Event;
import net.hollowcube.luau.*;
import net.kyori.adventure.key.Key;
import org.intellij.lang.annotations.Subst;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;

import static io.gitlab.icestom.lua.UserdataWrapper.erasedClass;

public class LuaEvent<Participant extends EventParticipant> extends IceStomEvent<Participant> {

    private static final long MEMORY_LIMIT_BYTES = 16L * 1024 * 1024;
    private static final Duration SCRIPT_TIME = Duration.ofSeconds(5);
    private static final Logger log = LoggerFactory.getLogger(LuaEvent.class);

    private static final UserdataWrapper<SoloParticipant> soloParticipantUserdataWrapper = new UserdataWrapper<>(erasedClass(SoloParticipant.class));
    private static final UserdataWrapper<EventParticipant> eventParticipantUserdataWrapper = new UserdataWrapper<>(erasedClass(EventParticipant.class));
    private static final UserdataWrapper<EventSpectator> eventSpectatorUserdataWrapper = new UserdataWrapper<>(erasedClass(EventSpectator.class));

    private static final UserdataWrapper<LuaEvent<?>> eventUserdataWrapper = new UserdataWrapper<>(erasedClass(LuaEvent.class));
    private static final UserdataWrapper<LuaStage> stageUserdataWrapper = new UserdataWrapper<>(erasedClass(LuaStage.class));
    private static final UserdataWrapper<LuaStageFuture> stageFutureUserdataWrapper = new UserdataWrapper<>(erasedClass(LuaStageFuture.class));
    private static final UserdataWrapper<LuaStageView> stageViewUserdataWrapper = new UserdataWrapper<>(erasedClass(LuaStageView.class));

    private final String description;
    private final Map<String, LuaEventInput<?>> inputs;

    private final String filename;
    private final LuaSandbox sandbox = new LuaSandbox(MEMORY_LIMIT_BYTES, SCRIPT_TIME);

    private LuaState lua;
    private boolean cleanedUp;

    private final Map<LuaEventInput<?>, Object> inputValues = new HashMap<>();

    public LuaEvent(String filename, byte[] bytecode) {
        this.filename = filename;
        try {
            setUp();
            LuaEventManifest manifest = sandbox.run(() -> load(bytecode));

            this.description = manifest.description;
            this.inputs = manifest.inputs;
        } catch (Throwable t) {
            sandbox.close();
            throw t;
        }
    }

    private void setUp() {
        LuaState vm = sandbox.state();

        vm.openRequire(new EmptyModuleResolver());

        // TODO: sandbox debug
        vm.openLibs(
                BuilinLibrary.BASE,
                BuilinLibrary.DEBUG,
                BuilinLibrary.COROUTINE,
                BuilinLibrary.MATH,
                BuilinLibrary.STRING,
                BuilinLibrary.TABLE,
                BuilinLibrary.BIT32
        );

        soloParticipantUserdataWrapper.register(vm);
        eventParticipantUserdataWrapper.register(vm);
        eventSpectatorUserdataWrapper.register(vm);
        eventUserdataWrapper.register(vm);
        stageUserdataWrapper.register(vm);
        stageFutureUserdataWrapper.register(vm);
        stageViewUserdataWrapper.register(vm);
        LuaInputs.WRAPPER.register(vm);

        vm.newTable();
        LuaInputs.push(vm, sandbox.arena());
        vm.setField(-2, "input");
        vm.pushFunction(LuaFunc.wrap(LuaEvent::split, "split", sandbox.arena()));
        vm.setField(-2, "split");
        vm.pushFunction(LuaFunc.wrap(LuaEvent::concat, "concat", sandbox.arena()));
        vm.setField(-2, "concat");
        vm.setReadOnly(-1, true);
        vm.requireRegisterModule("@icestom");
        vm.pop(1);

        LuaPrint.register(vm, LoggerFactory.getLogger("LuaEvent@" + filename), sandbox.arena());

        vm.sandbox();

        lua = vm.newThread();
        lua.sandboxThread();
    }

    static int split(LuaState state) {
        if (!state.isTable(1)) throw new LuaError("Expected results to be a list");
        if (!state.isTable(2)) throw new LuaError("Expected bucket sizes to be a list");

        int resultCount = state.len(1);
        int bucketCount = state.len(2);
        List<SplitBucket> buckets = new ArrayList<>(bucketCount);

        for (int i = 1; i <= bucketCount; i++) {
            state.rawGetI(2, i);
            LuaType type = state.type(-1);
            if (type != LuaType.INTEGER && type != LuaType.NUMBER) {
                state.pop(1);
                throw new LuaError("Bucket sizes must be non-negative integers or math.huge");
            }

            BigDecimal capacity;
            if (type == LuaType.INTEGER) {
                long integerCapacity = state.toInteger64(-1);
                state.pop(1);
                if (integerCapacity < 0) {
                    throw new LuaError("Bucket sizes must be non-negative integers or math.huge");
                }
                capacity = BigDecimal.valueOf(integerCapacity);
            } else {
                double numberCapacity = state.toNumber(-1);
                state.pop(1);
                if (Double.isNaN(numberCapacity) || numberCapacity < 0
                        || Double.isFinite(numberCapacity) && numberCapacity != Math.floor(numberCapacity)) {
                    throw new LuaError("Bucket sizes must be non-negative integers or math.huge");
                }
                capacity = Double.isInfinite(numberCapacity) ? null : BigDecimal.valueOf(numberCapacity);
            }

            int boundedCapacity = capacity == null || capacity.compareTo(BigDecimal.valueOf(resultCount)) >= 0
                    ? resultCount
                    : capacity.intValueExact();
            buckets.add(new SplitBucket(i - 1, capacity, boundedCapacity));
        }

        buckets.sort(Comparator.comparing(
                SplitBucket::capacity,
                Comparator.nullsLast(Comparator.<BigDecimal>naturalOrder())
        ).thenComparingInt(SplitBucket::index));

        int[] starts = new int[bucketCount];
        int[] sizes = new int[bucketCount];
        int remaining = resultCount;
        int start = 0;
        for (SplitBucket bucket : buckets) {
            int size = Math.min(bucket.boundedCapacity(), remaining);
            starts[bucket.index()] = start;
            sizes[bucket.index()] = size;
            start += size;
            remaining -= size;
        }

        if (remaining > 0) throw new LuaError("Bucket sizes cannot hold all results");

        for (int bucket = 0; bucket < bucketCount; bucket++) {
            state.createTable(sizes[bucket], 0);
            for (int i = 0; i < sizes[bucket]; i++) {
                state.rawGetI(1, starts[bucket] + i + 1);
                state.rawSetI(-2, i + 1);
            }
        }

        return bucketCount;
    }

    static int concat(LuaState state) {
        if (!state.isTable(1)) throw new LuaError("Expected first results to be a list");
        if (!state.isTable(2)) throw new LuaError("Expected second results to be a list");

        int firstCount = state.len(1);
        int secondCount = state.len(2);
        if (firstCount > Integer.MAX_VALUE - secondCount) throw new LuaError("Combined results list is too large");
        int resultCount = firstCount + secondCount;
        state.createTable(resultCount, 0);

        int resultIndex = 1;
        for (int source = 1; source <= 2; source++) {
            int count = source == 1 ? firstCount : secondCount;
            for (int i = 1; i <= count; i++) {
                state.rawGetI(source, i);
                state.rawSetI(-2, resultIndex++);
            }
        }

        return 1;
    }

    private record SplitBucket(int index, @Nullable BigDecimal capacity, int boundedCapacity) {}

    private LuaEventManifest load(byte[] bytecode) {
        lua.load("@" + filename, bytecode);

        lua.call(0, 2);

        int manifestIndex = lua.absIndex(-2);
        if (!lua.isTable(manifestIndex)) throw new InvalidEventManifestException("The manifest isn't a table");

        lua.getField(manifestIndex, "description");
        if (lua.isNil(-1)) throw new InvalidEventManifestException("Manifest is missing 'description'");
        if (lua.type(-1) != LuaType.STRING) throw new InvalidEventManifestException("Manifest's 'description' isn't a string");
        String description = lua.toString(-1);
        lua.pop(1);

        Map<String, LuaEventInput<?>> inputMap = readInputs(manifestIndex);

        lua.remove(manifestIndex);

        return new LuaEventManifest(description, inputMap);
    }

    private Map<String, LuaEventInput<?>> readInputs(int manifestIndex) {
        Map<String, LuaEventInput<?>> result = new HashMap<>();

        lua.getField(manifestIndex, "inputs");

        if (!lua.isNil(-1)) {
            if (!lua.isTable(-1)) throw new InvalidEventManifestException("'inputs' isn't a table");

            int inputsIndex = lua.absIndex(-1);
            lua.pushNil();

            while (lua.next(inputsIndex)) {
                if (lua.type(-2) != LuaType.STRING) throw new InvalidEventManifestException("inputs keys must be strings");

                String key = lua.toString(-2);
                LuaEventInput<?> input = LuaInputs.WRAPPER.tryRead(lua, -1);
                if (input == null) throw new InvalidEventManifestException("inputs.'" + key + "' must be an input object");

                result.put(key, input);
                lua.pop(1);
            }
        }

        lua.pop(1);

        Map<String, LuaEventInput<?>> ordered = new LinkedHashMap<>();

        result.entrySet().stream()
                .sorted(Comparator.comparingInt(entry -> entry.getValue().order()))
                .forEach(entry -> ordered.put(entry.getKey(), entry.getValue()));

        return ordered;
    }

    public String getDescription() {
        return description;
    }

    @LuaMethod("get_input")
    private <T> LuaAny getInput(LuaEventInput<T> input) {
        Object val = inputValues.get(input);

        // TODO: this is scuff
        if (val instanceof LuaEventInput.Track(String id)) {
            val = id;
        }

        return LuaAny.of(val);
    }

    public Map<String, LuaEventInput<?>> getInputs() {
        return Collections.unmodifiableMap(inputs);
    }

    public boolean isStarted() {
        return futureWorkSetFuture.isDone();
    }

    private EventStage createStage(Key key, Map<String, Object> options) {
        sandbox.checkCancelled();
        EventStage stage = sandbox.await(EventStage.makeStage(key, options).thenApply(made -> (EventStage) made));
        addStage(stage);
        return stage;
    }

    private StageView createView(EventStage[] stages) {
        sandbox.checkCancelled();
        StageView view = new StageView(stages);
        addView(view);
        return view;
    }

    EventStage.WorkSet await(CompletableFuture<EventStage.WorkSet> future) {
        return sandbox.await(future);
    }

    CompletableFuture<EventStage.WorkSet> beginStage(EventStage stage, EventStage.WorkSet workSet) {
        sandbox.checkCancelled();
        return stage.begin(workSet);
    }

    @LuaMethod("make_stage")
    protected LuaStage makeStage(@Subst("stage") String key, Map<String, Object> options) {
        Key namespacedKey = Key.key(key);

        return new LuaStage(createStage(namespacedKey, options), this);
    }

    @LuaMethod("make_view")
    protected LuaStageView makeView(LuaStage... stages) {
        EventStage[] nativeStages = new EventStage[stages.length];

        for (int i = 0; i < stages.length; i++) {
            nativeStages[i] = stages[i].unwrap();
        }

        return new LuaStageView(createView(nativeStages), this);
    }

    @LuaMethod("makeStage")
    @Deprecated
    protected LuaStage makeStageDelegate(String key, Map<String, Object> options) {
        log.warn("LuaEvent used deprecated `:makeStage()`! Please move to `:make_stage()` (sorry)");
        return makeStage(key, options);
    }

    public synchronized CompletableFuture<EventStage.WorkSet> begin(
            EventStage.WorkSet workSet,
            Map<String, Object> values
    ) {
        if (cleanedUp) throw new IllegalStateException("Event was cancelled");
        if (futureWorkSetFuture.isDone()) throw new IllegalStateException("Event already started");

        inputs.forEach((key, input) -> {
            @Nullable Object value = values.get(key);
            if (value == null) throw new IllegalStateException("Event props are missing entry for inputs." + key);
            if (!input.type().isAssignableFrom(value.getClass())) throw new IllegalStateException("Event props contains invalid type for " + key);

            inputValues.put(input, value);
        });

        futureWorkSetFuture.complete(CompletableFuture.supplyAsync(() -> {
            try {
                return sandbox.run(() -> runScript(workSet));
            } finally {
                sandbox.close();
            }
        }, task -> Thread.ofPlatform().daemon().name("LuaEvent-" + filename).start(task)));

        return futureWorkSetFuture.join();
    }

    private EventStage.WorkSet runScript(EventStage.WorkSet workSet) {
        eventUserdataWrapper.push(lua, this);
        eventParticipantUserdataWrapper.pushList(lua, workSet.participants());
        eventSpectatorUserdataWrapper.pushList(lua, workSet.spectators());
        LuaCodecs.TABLE_CODEC.push(lua, workSet.props());

        try {
            lua.call(4, 3);
        } catch (LuaError e) {
            if (!sandbox.isCancelled()) {
                log.error("LuaEvent main failed\n{}", LuaPrint.traceback(lua, e.getMessage()));
            }
            throw e;
        }

        var participants = eventParticipantUserdataWrapper.readList(lua, -3);
        var spectators = eventSpectatorUserdataWrapper.readList(lua, -2);
        var props = LuaCodecs.TABLE_CODEC.read(lua, -1);
        lua.pop(3);

        return new EventStage.WorkSet(participants, spectators, props);
    }

    @Override
    public void cleanup() {
        synchronized (this) {
            if (cleanedUp) return;
            cleanedUp = true;
        }

        boolean started = futureWorkSetFuture.isDone();

        if (started) futureWorkSetFuture.join().completeExceptionally(new EventCancelledException());
        sandbox.cancel();
        if (started) super.cleanup();
        else sandbox.close();
    }

    public static class InvalidEventManifestException extends RuntimeException {
        public InvalidEventManifestException(String message) {
            super(message);
        }
    }

    public record LuaEventManifest(
            String description,
            Map<String, LuaEventInput<?>> inputs
    ) {}
}