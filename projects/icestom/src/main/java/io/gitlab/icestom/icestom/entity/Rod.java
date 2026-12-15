package io.gitlab.icestom.icestom.entity;

import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.metadata.display.BlockDisplayMeta;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.instance.InstanceTickEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

import java.lang.ref.WeakReference;

public class Rod extends Entity {

    private final WeakReference<Boat> boatRef;
    private EventListener<InstanceTickEvent> tickListener;

    public Rod(Boat boat) {
        super(EntityType.BLOCK_DISPLAY);
        this.boatRef = new WeakReference<>(boat);

        editEntityMeta(BlockDisplayMeta.class, meta -> {
            meta.setBlockState(Block.LIGHTNING_ROD);
            meta.setTranslation(new Vec(-0.5, 1, 0.5));
            meta.setLeftRotation(new float[]{1f, 0f, 0f, 0f});
        });

        Instance instance = boat.getInstance();
        if (instance != null) {
            this.tickListener = EventListener.of(InstanceTickEvent.class, event -> {
                Boat target = boatRef.get();
                if (target == null || target.isRemoved() || this.isRemoved()) {
                    remove(false);
                    return;
                }
                if (target.getInstance() != null) {
                    teleport(target.getPosition());
                }
            });
            instance.eventNode().addListener(this.tickListener);
        }
    }

    @Override
    public void remove(boolean permanent) {
        if (tickListener != null) {
            Instance instance = getInstance();
            if (instance != null) {
                instance.eventNode().removeListener(tickListener);
            }
            tickListener = null;
        }
        super.remove(permanent);
    }
}