package io.gitlab.icestom.lua;

import net.hollowcube.luau.LuaAlloc;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;

final class LuaMemory implements LuaAlloc.Function {

    private static final Linker LINKER = Linker.nativeLinker();
    private static final MethodHandle REALLOC = LINKER.downcallHandle(
            LINKER.defaultLookup().findOrThrow("realloc"),
            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG));
    private static final MethodHandle FREE = LINKER.downcallHandle(
            LINKER.defaultLookup().findOrThrow("free"),
            FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));

    private static final long SMALL = 64 * 1024;

    private final long limit;
    private long used;
    boolean enforcing;

    LuaMemory(long limit) {
        this.limit = limit;
    }

    boolean overLimit() {
        return used > limit;
    }

    @Override
    public MemorySegment apply(MemorySegment ud, MemorySegment ptr, long osize, long nsize) {
        try {
            if (nsize == 0) {
                FREE.invokeExact(ptr);
                used -= osize;
                return MemorySegment.NULL;
            }

            long growth = nsize - osize;
            if (enforcing && growth > SMALL && used + growth > limit) return MemorySegment.NULL;

            MemorySegment result = (MemorySegment) REALLOC.invokeExact(ptr, nsize);
            if (result.address() != 0) used += growth;
            return result;
        } catch (Throwable t) {
            return MemorySegment.NULL;
        }
    }
}