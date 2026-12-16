package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import io.gitlab.icestom.icestom.permission.TriState;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.command.builder.condition.CommandCondition;
import net.minestom.server.entity.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Permissions {

    private static final Logger log = LoggerFactory.getLogger(Permissions.class);

    public static boolean has2(CommandSender sender, String node, boolean defaultAllow) {
        if (sender instanceof ConsoleSender) return true;

        if (sender instanceof IceStomPlayer player) {
            TriState state = player.hasPermission(node);

            return defaultAllow ? state.defaultAllowed() : state.explicitlyAllowed();
        }

        log.warn("Unexpected instance passed to permission handler '{}'", sender.getClass());

        return false;
    }

    public static CommandCondition require(String node, boolean defaultAllow) {
        return (sender, _) -> has2(sender, node, defaultAllow);
    }
}
