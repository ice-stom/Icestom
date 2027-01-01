package io.gitlab.icestom.tracklua.userdata;

import io.gitlab.icestom.lua.LuaMethod;
import io.gitlab.icestom.lua.LuaMetaMethod;
import io.gitlab.icestom.lua.LuaWrapper;
import io.gitlab.icestom.stomtrack.type.Location;
import org.jspecify.annotations.NonNull;

import java.util.function.Supplier;

public class LocationWrapper extends LuaWrapper<Location> {

    protected LocationWrapper(@NonNull Location location) {
        super(location::clone);
    }

    @LuaMethod("x")
    public double getX() {
        return instance.x();
    }

    @LuaMethod("y")
    public double getY() {
        return instance.y();
    }

    @LuaMethod("z")
    public double getZ() {
        return instance.z();
    }

    @LuaMethod("yaw")
    public float getYaw() {
        return instance.yaw();
    }

    @LuaMethod("pitch")
    public float getPitch() {
        return instance.pitch();
    }
}
