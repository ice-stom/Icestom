package io.gitlab.icestom.icestom.command;

import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;

public class StopCommand extends Command {
    public StopCommand() {
        super("stop");

        setCondition(Permissions.require("icestom.command.stop", false));

        setDefaultExecutor((commandSender, _) -> {
            MinecraftServer.stopCleanly();
        });
    }
}
