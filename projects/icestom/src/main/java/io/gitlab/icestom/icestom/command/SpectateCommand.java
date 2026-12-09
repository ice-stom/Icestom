package io.gitlab.icestom.icestom.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.tag.Tag;

public class SpectateCommand extends Command {

    private static final Tag<GameMode> PREVIOUS_GAMEMODE = Tag.Transient("icestom:spectate_previous_gamemode");

    public SpectateCommand() {
        super("spectate", "spec");

        setCondition((sender, commandString) -> Permissions.has(sender, "icestom.spectate"));

        Argument<String> playerArg = ArgumentType.Word("player")
                .setSuggestionCallback((sender, context, suggestion) -> {
                    if (!(sender instanceof Player self)) return;
                    for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                        if (p != self && p.getInstance() == self.getInstance()) {
                            suggestion.addEntry(new SuggestionEntry(p.getUsername()));
                        }
                    }
                });

        addSyntax((sender, context) -> {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(Component.text("Only players can use this command.", NamedTextColor.RED));
                return;
            }

            String name = context.get(playerArg);
            Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);

            if (target == null) {
                player.sendMessage(Component.text("Player '" + name + "' is not online.", NamedTextColor.RED));
                return;
            }
            if (target == player) {
                player.sendMessage(Component.text("You can't spectate yourself.", NamedTextColor.RED));
                return;
            }
            if (target.getInstance() != player.getInstance()) {
                player.sendMessage(Component.text(target.getUsername() + " is in a different instance.", NamedTextColor.RED));
                return;
            }

            if (!player.hasTag(PREVIOUS_GAMEMODE)) {
                player.setTag(PREVIOUS_GAMEMODE, player.getGameMode());
            }

            player.setGameMode(GameMode.SPECTATOR);
            player.teleport(target.getPosition());
            player.spectate(target);
        }, playerArg);
    }
}