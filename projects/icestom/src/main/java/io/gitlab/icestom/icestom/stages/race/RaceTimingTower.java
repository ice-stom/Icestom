package io.gitlab.icestom.icestom.stages.race;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.ordering.Tower;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;

import java.util.List;

public class RaceTimingTower extends Tower<RaceStage.RaceParticipant> {
    public static final Key DELTA = Key.key(IceStom.NAMESPACE, "delta");
    public static final Key PITS = Key.key(IceStom.NAMESPACE, "pits");

    public RaceTimingTower() {
        super(List.of(
                new TowerColumn<>(Key.key(IceStom.NAMESPACE, "position"), Component.text("Pos"), entry -> entry.getIndex() + 1),
                new TowerColumn<>(DELTA, Component.text("Delta"), entry -> entry.getPrevious() == null ? null : entry.getItem().getGapTo(entry.getPrevious().getItem())),
                new TowerColumn<>(Key.key(IceStom.NAMESPACE, "name"), Component.text("Name"), entry -> entry.getItem().getDisplayName()),
                new TowerColumn<>(PITS, Component.text("Pits"), entry -> entry.getItem().getCompletedPitCount())
        ));
    }
}
