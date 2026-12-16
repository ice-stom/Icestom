package io.gitlab.icestom.icestom.command;

import net.minestom.server.command.builder.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TrackCommand extends Command {
    public TrackCommand() {
        super("track", "t");

        setCondition(Permissions.require("icestom.command.track", true));

        addSubcommand(new InfoCommand());
        addSubcommand(new TimesCommand());
    }
}
