package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.instance.PlayerHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

public class PlayerCommand extends Command {

    public PlayerCommand() {
        super("player");

        setCondition((sender, commandString) -> Permissions.has(sender, "icestom.command.player"));

        setDefaultExecutor((sender, context) ->
                sender.sendMessage(Component.text("Usage: /player <name>", NamedTextColor.RED)));

        Argument<String> playerArg = ArgumentType.Word("player")
                .setSuggestionCallback((sender, context, suggestion) -> {
                    for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                        suggestion.addEntry(new SuggestionEntry(p.getUsername()));
                    }
                });

        addSyntax((sender, context) -> {

            Player target = findPlayer(sender, context.get(playerArg));
            if (target == null) return;

            String username = target.getUsername();
            String instanceName = String.format("%s(%s)", target.getInstance().getClass().getSimpleName(), target.getInstance().getDimensionName());

            Component enterButton = Component.text("[Enter Instance]", NamedTextColor.GOLD)
                    .clickEvent(ClickEvent.runCommand("/player " + username + " enter"));

            sender.sendMessage(Component.text()
                    .append(Component.text("Player: ", NamedTextColor.GRAY))
                    .append(Component.text(username, NamedTextColor.WHITE))
                    .appendNewline()
                    .append(Component.text("Instance: ", NamedTextColor.GRAY))
                    .append(Component.text(instanceName, NamedTextColor.WHITE))
                    .appendNewline()
                    .append(enterButton)
                    .build());
        }, playerArg);

        addSyntax((sender, context) -> {
            enter(sender, context.get(playerArg));
        }, playerArg, ArgumentType.Literal("enter"));
    }

    private void enter(CommandSender sender, String name) {
        if (!(sender instanceof Player self)) {
            sender.sendMessage(Component.text("Only players can enter an instance.", NamedTextColor.RED));
            return;
        }

        Player target = findPlayer(sender, name);
        if (target == null) return;

        if (target.getInstance() == null) {
            sender.sendMessage(Component.text(target.getUsername() + " is not in an instance.", NamedTextColor.RED));
            return;
        }
        if (self.getInstance() == target.getInstance()) {
            sender.sendMessage(Component.text("You are already in that instance.", NamedTextColor.RED));
            return;
        }

        if (self.getInstance() instanceof PlayerHolder holder) {
            holder.drop(self);
        }

        if (target.getInstance() instanceof PlayerHolder holder) {
            holder.consume(self);
        } else {
            self.setInstance(target.getInstance());
        }
    }

    private Player findPlayer(CommandSender sender, String name) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);
        if (player == null) {
            sender.sendMessage(Component.text("Player '" + name + "' is not online.", NamedTextColor.RED));
        }
        return player;
    }
}