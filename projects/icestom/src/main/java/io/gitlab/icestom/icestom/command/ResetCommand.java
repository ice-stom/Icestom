package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.command.helper.Permissions;
import io.gitlab.icestom.icestom.stages.race.RaceStage;
import io.gitlab.icestom.icestom.timetrial.TimeTrialingInstance;
import net.kyori.adventure.text.Component;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;

public class ResetCommand extends Command {
    public ResetCommand() {
        super("reset");

        setCondition(Permissions.require("icestom.command.reset", true));

        setDefaultExecutor((commandSender, commandContext) -> {
            if (!(commandSender instanceof Player player)) {
                commandSender.sendMessage(Component.translatable("command.generic.must_be_player"));
                return;
            }

            if (player.getInstance() instanceof RaceStage raceStage) {
                if (!raceStage.resetToLastCheckpoint(player)) {
                    commandSender.sendMessage(Component.translatable("command.reset.not_allowed"));
                }
                return;
            }

            if (!(player.getInstance() instanceof TimeTrialingInstance timeTrialingInstance)) {
                commandSender.sendMessage(Component.translatable("command.reset.not_timetrialing"));
                return;
            }

            if (!timeTrialingInstance.allowsManualReset()) {
                commandSender.sendMessage(Component.translatable("command.reset.not_allowed"));
                return;
            }

            timeTrialingInstance.resetPlayer(player);
        });
    }
}
