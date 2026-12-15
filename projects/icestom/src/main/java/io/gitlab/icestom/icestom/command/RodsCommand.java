package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import io.gitlab.icestom.icestom.instance.BoatInstance;
import net.kyori.adventure.text.Component;
import net.minestom.server.command.builder.Command;

public class RodsCommand extends Command {
    public RodsCommand() {
        super("rods");

        setDefaultExecutor((sender, context) -> {
            if (!(sender instanceof IceStomPlayer player)) {
                sender.sendMessage(Component.translatable("command.generic.must_be_player"));
                return;
            }

            boolean newValue = player.preference(BoatInstance.RODS, !player.preference(BoatInstance.RODS));

            if (player.getInstance() instanceof BoatInstance boatInstance) {
                boatInstance.refreshRods();
            }

            sender.sendMessage(Component.translatable(
                    newValue ? "command.rods.rods_enabled" : "command.rods.rods_disabled"));
        });
    }
}