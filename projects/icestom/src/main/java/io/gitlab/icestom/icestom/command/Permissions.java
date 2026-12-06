package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.condition.CommandCondition;
import net.minestom.server.entity.Player;

public final class Permissions {

    public static final String EVENT_RUN = "icestom.event.run";
    public static final String EVENT_CREATE = "icestom.event.create";
    public static final String EVENT_STAGE = "icestom.event.stage";
    public static final String EVENT_GRID = "icestom.event.grid";
    public static final String EVENT_SIGNUPS = "icestom.event.signups";
    public static final String EVENT_GHOST = "icestom.event.ghost";
    public static final String EVENT_DISQUALIFY = "icestom.event.disqualify";
    public static final String EVENT_ROSTER = "icestom.event.roster";
    public static final String EVENT_COUNTDOWN = "icestom.event.countdown";
    public static final String EVENT_READYCHECK = "icestom.event.readycheck";

    private Permissions() {}

    public static boolean has(CommandSender sender, String node) {
        return !(sender instanceof Player) || (sender instanceof IceStomPlayer player && player.hasPermission(node));
    }

    public static CommandCondition require(String node) {
        return (sender, _) -> has(sender, node);
    }
}
