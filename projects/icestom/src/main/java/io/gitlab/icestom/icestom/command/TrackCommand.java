package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.command.helper.Permissions;
import net.minestom.server.command.builder.Command;

public class TrackCommand extends Command {
    public TrackCommand() {
        super("track", "t");

        setCondition(Permissions.require("icestom.command.track", true));

        addSubcommand(new InfoCommand());
        addSubcommand(new TimesCommand());
    }
}
