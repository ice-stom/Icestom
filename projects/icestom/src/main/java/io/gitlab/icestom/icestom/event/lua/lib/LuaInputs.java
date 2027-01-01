package io.gitlab.icestom.icestom.event.lua.lib;

import io.gitlab.icestom.icestom.event.lua.LuaEventInput;
import io.gitlab.icestom.lua.UserdataWrapper;
import net.hollowcube.luau.LuaFunc;
import net.hollowcube.luau.LuaState;
import net.hollowcube.luau.LuaType;
import org.jetbrains.annotations.Nullable;

import java.lang.foreign.Arena;
import java.util.concurrent.atomic.AtomicInteger;

import static io.gitlab.icestom.lua.UserdataWrapper.erasedClass;

/** The {@code icestom.input} library, used by event manifests to declare their inputs. */
public final class LuaInputs {

    public static final UserdataWrapper<LuaEventInput<?>> WRAPPER = new UserdataWrapper<>(erasedClass(LuaEventInput.class));

    private LuaInputs() {}

    /** Leaves the library table on top of the stack. */
    public static void push(LuaState lua, Arena arena) {
        AtomicInteger declared = new AtomicInteger();

        lua.newTable();

        add(lua, arena, declared, "string", String.class);
        add(lua, arena, declared, "integer", Integer.class);
        add(lua, arena, declared, "number", Double.class);
        add(lua, arena, declared, "bool", Boolean.class);
        add(lua, arena, declared, "track", LuaEventInput.Track.class);

        lua.setReadOnly(-1, true);
    }

    // input.<function> { name = string, description = string? }
    private static <T> void add(LuaState lua, Arena arena, AtomicInteger declared, String function, Class<T> type) {
        lua.pushFunction(LuaFunc.wrap(state -> {
            if (!state.isTable(1)) throw state.error("input." + function + " takes a table");

            String name = field(state, function, "name");
            if (name == null) throw state.error("input." + function + " needs a name");

            String description = field(state, function, "description");

            WRAPPER.push(state, new LuaEventInput<>(
                    type, name, description == null ? "" : description, declared.getAndIncrement()));
            return 1;
        }, function, arena));
        lua.setField(-2, function);
    }

    private static @Nullable String field(LuaState state, String function, String key) {
        state.getField(1, key);

        if (state.isNil(-1)) {
            state.pop(1);
            return null;
        }

        if (state.type(-1) != LuaType.STRING) {
            throw state.error("input." + function + ": '" + key + "' must be a string");
        }

        String value = state.toString(-1);
        state.pop(1);

        return value;
    }
}