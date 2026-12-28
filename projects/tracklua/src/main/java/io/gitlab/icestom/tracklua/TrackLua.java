package io.gitlab.icestom.tracklua;

import io.gitlab.icestom.lua.LuaPrint;
import io.gitlab.icestom.lua.LuaSandbox;
import io.gitlab.icestom.lua.SealedUserdataCodec;
import io.gitlab.icestom.lua.UserdataWrapper;
import io.gitlab.icestom.tracklua.userdata.*;
import net.hollowcube.luau.*;
import net.hollowcube.luau.compiler.LuauCompileException;
import net.hollowcube.luau.compiler.LuauCompiler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static io.gitlab.icestom.lua.UserdataWrapper.erasedClass;

public class TrackLua implements Closeable {

    private static final Duration TIMEOUT = Duration.ofSeconds(2);
    private static final long MEMORY_LIMIT_BYTES = 16L * 1024 * 1024;

    private static final Logger log = LoggerFactory.getLogger(TrackLua.class);

    private static final LuauCompiler compiler = LuauCompiler.builder().build();

    private static final UserdataWrapper<TrackProxy> trackUserdataWrapper = new UserdataWrapper<>(erasedClass(TrackProxy.class));
    private static final UserdataWrapper<TrackDataProxy> trackDataUserdataWrapper = new UserdataWrapper<>(erasedClass(TrackDataProxy.class));
    private static final UserdataWrapper<LocationProxy> locationUserDataWrapper = new UserdataWrapper<>(erasedClass(LocationProxy.class));
    private static final UserdataWrapper<WorldProxy> worldUserDataWrapper = new UserdataWrapper<>(erasedClass(WorldProxy.class));
    private static final SealedUserdataCodec<LuaEventProxy> luaEventUserDataWrapper = SealedUserdataCodec.of(LuaEventProxy.class);

    private final LuaSandbox sandbox = new LuaSandbox(MEMORY_LIMIT_BYTES, TIMEOUT);
    private LuaState thread;

    private volatile boolean finished;

    private final BatchQueue<LuaEventProxy> eventQueue = new BatchQueue<>();

    public TrackLua(TrackLuaHandle handle) throws IOException {
        try {
            init(handle);
        } catch (Throwable t) {
            close();
            throw t;
        }
    }

    private void init(TrackLuaHandle handle) throws IOException {
        String trackId = handle.getTrackFile().getId();
        LuaState vm = sandbox.state();

        vm.openLibs(
                BuilinLibrary.BASE,
                BuilinLibrary.DEBUG,
                BuilinLibrary.COROUTINE,
                BuilinLibrary.MATH,
                BuilinLibrary.STRING,
                BuilinLibrary.TABLE,
                BuilinLibrary.BIT32
        );

        vm.newTable();
        vm.getGlobal("coroutine");
        vm.getField(-1, "yield");
        vm.setField(-3, "pullEvent");
        vm.pop(1);
        vm.setReadOnly(-1, true);
        vm.requireRegisterModule("@tracklua");
        vm.pop(1);

        trackUserdataWrapper.register(vm);
        trackDataUserdataWrapper.register(vm);
        locationUserDataWrapper.register(vm);
        luaEventUserDataWrapper.register(vm);
        worldUserDataWrapper.register(vm);

        LuaPrint.register(vm, LoggerFactory.getLogger("LuaTrack@" + trackId), sandbox.arena());

        trackUserdataWrapper.push(vm, new TrackProxy(handle));
        vm.setGlobal("track");

        vm.openRequire(new TrackRequireResolver(handle.getFileSystem(), compiler, trackId));

        vm.sandbox();

        thread = vm.newThread();
        thread.sandboxThread();

        Path entrypoint = handle.getFileSystem().root().resolve(trackId + ".luau");
        if (!Files.exists(entrypoint)) {
            close();
            return;
        }

        try {
            thread.load("@" + entrypoint, compiler.compile(Files.readAllBytes(entrypoint)));
        } catch (LuauCompileException | LuaError e) {
            log.error("Failed to load entrypoint {}", entrypoint, e);
            close();
            return;
        }

        resume(null);
    }

    public boolean bump() {
        for (LuaEventProxy event : eventQueue.drain()) {
            if (resume(event)) return true;
        }

        return finished;
    }

    public boolean isFinished() {
        return finished;
    }

    public void queueEvent(@NotNull LuaEventProxy event) {
        if (finished) return;
        eventQueue.add(event);
    }

    private synchronized boolean resume(@Nullable LuaEventProxy event) {
        if (finished) return true;

        if (sandbox.isRunning()) {
            if (event != null) eventQueue.add(event);
            return false;
        }

        boolean yielded = false;
        try {
            yielded = sandbox.run(TIMEOUT, () -> step(event));
        } finally {
            if (!yielded) close();
        }

        return finished;
    }

    private boolean step(@Nullable LuaEventProxy event) {
        if (event == null) {
            thread.pushNil();
        } else {
            luaEventUserDataWrapper.push(thread, event);
        }

        try {
            if (thread.resume(null, 1) != LuaStatus.YIELD) return false;
        } catch (LuaError error) {
            if (!sandbox.isCancelled()) {
                log.error("track script failed\n{}", LuaPrint.traceback(thread, error.getMessage()));
            }
            return false;
        }

        thread.top(0);
        return !sandbox.isCancelled();
    }

    @Override
    public synchronized void close() {
        finished = true;
        eventQueue.drain();
        sandbox.close();
    }
}