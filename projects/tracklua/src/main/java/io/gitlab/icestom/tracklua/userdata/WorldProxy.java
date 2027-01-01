package io.gitlab.icestom.tracklua.userdata;

import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaWeakProxy;
import io.gitlab.icestom.tracklua.LuaWorld;
import net.hollowcube.luau.LuaError;

public class WorldProxy extends LuaWeakProxy<LuaWorld> {

    protected WorldProxy(LuaWorld luaWorld) {
        super(luaWorld);
    }

    @LuaMethod("writeable")
    public boolean getWriteable() {
        return unwrap().getWriteable();
    }

    @LuaMethod("get_block")
    public String getBlock(int x, int y, int z) {
        return unwrap().getBlock(x, y, z);
    }

    @LuaMethod("set_block")
    public void setBlock(int x, int y, int z, String material) {
        try {
            unwrap().setBlock(x, y, z, material);
        } catch (LuaWorld.UnwritableWorldException e) {
            throw new LuaError("Attempt to write to unwritable world.");
        }
    }
}
