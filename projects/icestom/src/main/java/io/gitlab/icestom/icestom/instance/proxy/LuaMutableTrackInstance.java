package io.gitlab.icestom.icestom.instance.proxy;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.instance.TrackInstance;
import net.hollowcube.luau.LuaError;
import net.minestom.server.instance.block.Block;

public class LuaMutableTrackInstance extends LuaInstanceContainer {

    private final boolean writeable;

    public LuaMutableTrackInstance(TrackInstance instance) {
        super(instance.getInstanceContainer());

        writeable = IceStom.getInstance().getTrackLibrary().isExclusive(instance.getTicket().getTrackInstanceId());
    }

    @Override
    public boolean getWriteable() {
        return writeable;
    }

    @Override
    public void setBlock(int x, int y, int z, String material) throws UnwritableWorldException {
        if (!writeable) throw new UnwritableWorldException();

        Block block;
        try {
            block = Block.fromState(material);
        } catch (IllegalArgumentException e) {
            throw new LuaError("Invalid block " + material);
        }

        if (block == null) throw new LuaError("Unknown block " + material);

        unref(instance).setBlock(x, y, z, block);
    }
}
