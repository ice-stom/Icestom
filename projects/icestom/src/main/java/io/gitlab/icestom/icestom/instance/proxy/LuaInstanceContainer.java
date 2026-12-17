package io.gitlab.icestom.icestom.instance.proxy;

import io.gitlab.icestom.tracklua.WorldLuaHandle;
import net.minestom.server.instance.Instance;

import java.lang.ref.WeakReference;

public class LuaInstanceContainer implements WorldLuaHandle {

    public final WeakReference<Instance> instance;

    public LuaInstanceContainer(Instance instance) {
        this.instance = new WeakReference<>(instance);
    }

    static <T> T unref(WeakReference<T> weak) {
        T v = weak.get();

        if (v == null) {
            throw new RuntimeException("Instance has been cleaned up");
        }

        return v;
    }

    @Override
    public boolean getWriteable() {
        return false;
    }

    @Override
    public String getBlock(int x, int y, int z) {
        return unref(instance).getBlock(x, y, z).key().toString();
    }

    @Override
    public void setBlock(int x, int y, int z, String material) throws UnwritableWorldException {
        throw new UnwritableWorldException();
    }
}
