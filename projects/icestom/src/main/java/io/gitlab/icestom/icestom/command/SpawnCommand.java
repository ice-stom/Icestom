package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.instance.PlayerHolder;
import io.gitlab.icestom.icestom.instance.SpawnInstance;
import io.gitlab.icestom.icestom.timetrial.TimeTrialManager;
import io.gitlab.icestom.icestom.timetrial.TimeTrialingInstance;
import net.kyori.adventure.text.Component;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;

public class SpawnCommand extends Command {

    private static final TimeTrialManager timeTrialManager = IceStom.getInstance().getTimeTrialManager();

    public SpawnCommand() {
        super("spawn");

        setCondition(Permissions.require("icestom.command.settings", true));

        setDefaultExecutor((commandSender, commandContext) -> {
            if (!(commandSender instanceof Player player)) {
                commandSender.sendMessage(Component.translatable("command.generic.must_be_player"));
                return;
            }

            player.getInventory().clear();

            Instance instance = player.getInstance();

            if (instance instanceof SpawnInstance spawnInstance) {
                spawnInstance.resetPlayer(player);
            } else if (instance instanceof TimeTrialingInstance) {
                // TODO: handle this properly?
                IceStom.getInstance().getSpawnInstance().consume(player);
            } else if (instance instanceof PlayerHolder playerHolder) {
                playerHolder.drop(player);
                IceStom.getInstance().getSpawnInstance().consume(player);
            }
        });
    }
}
