package io.gitlab.icestom.icestom.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

public class TeleportCommand extends Command {

    public TeleportCommand() {
        super("teleport", "tp");

        setCondition((sender, commandString) -> Permissions.has(sender, "icestom.command.teleport"));

        Argument<String> playerArg = ArgumentType.Word("player")
                .setSuggestionCallback((sender, context, suggestion) -> {
                    for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                        if (sender instanceof Player self && p.getInstance() != self.getInstance()) continue;
                        suggestion.addEntry(new SuggestionEntry(p.getUsername()));
                    }
                });

        Argument<String> targetArg = ArgumentType.Word("target")
                .setSuggestionCallback((sender, context, suggestion) -> {
                    for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                        if (sender instanceof Player self && p.getInstance() != self.getInstance()) continue;
                        suggestion.addEntry(new SuggestionEntry(p.getUsername()));
                    }
                });

        addSyntax((sender, context) -> {
            if (!(sender instanceof Player self)) {
                sender.sendMessage(Component.text("Only players can teleport themselves. Use /tp <player> <target>.", NamedTextColor.RED));
                return;
            }

            Player target = findPlayer(sender, context.get(playerArg));
            if (target == null) return;

            if (!sameInstance(sender, self, target)) return;

            self.teleport(target.getPosition());
            sender.sendMessage(Component.text("Teleported to " + target.getUsername() + ".", NamedTextColor.GREEN));
        }, playerArg);

        addSyntax((sender, context) -> {
            Player player = findPlayer(sender, context.get(playerArg));
            if (player == null) return;

            Player target = findPlayer(sender, context.get(targetArg));
            if (target == null) return;

            if (!sameInstance(sender, player, target)) return;

            player.teleport(target.getPosition());
            sender.sendMessage(Component.text(
                    "Teleported " + player.getUsername() + " to " + target.getUsername() + ".", NamedTextColor.GREEN));
        }, playerArg, targetArg);
    }

    private Player findPlayer(CommandSender sender, String name) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);
        if (player == null) {
            sender.sendMessage(Component.text("Player '" + name + "' is not online.", NamedTextColor.RED));
        }
        return player;
    }

    private boolean sameInstance(CommandSender sender, Player a, Player b) {
        if (a.getInstance() == null || a.getInstance() != b.getInstance()) {
            sender.sendMessage(Component.text(
                    a.getUsername() + " and " + b.getUsername() + " are not in the same instance.", NamedTextColor.RED));
            return false;
        }
        return true;
    }
}