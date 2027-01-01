package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.command.helper.FuzzyFinder;
import io.gitlab.icestom.icestom.command.helper.Permissions;
import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import io.gitlab.icestom.icestom.instance.PlayerHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.Argument;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.Player;

import java.util.Arrays;

public class PlayerCommand extends Command {

    public PlayerCommand() {
        super("player");

        setCondition(Permissions.require("icestom.command.player", false));

        Argument<String> playerArg = ArgumentType.Word("player")
                .setSuggestionCallback((sender, context, suggestion) -> {
                    String input = Arrays.stream(context.getInput().split(" ", -1))
                            .toList().getLast().toLowerCase();

                    FuzzyFinder.fzf(MinecraftServer.getConnectionManager().getOnlinePlayers()
                                    .stream()
                                    .map(Player::getUsername)
                                    .sorted(String.CASE_INSENSITIVE_ORDER),
                            input, 10).forEach(track -> suggestion.addEntry(new SuggestionEntry(track)));
                });

        addSyntax((sender, context) -> {

            Player target = findPlayer(sender, context.get(playerArg));
            if (target == null) return;

            String username = target.getUsername();
            String instanceName = String.format("%s(%s)", target.getInstance().getClass().getSimpleName(), target.getInstance().getDimensionName());

            Component enterButton = Component.translatable("command.player.info.enter_button")
                    .clickEvent(ClickEvent.runCommand("/player " + username + " enter"));

            Integer obu_version = ((IceStomPlayer) target).getOpenBoatUtilsVersion();

            sender.sendMessage(Component.translatable("command.player.info",
                    target.getName(),
                    Component.text(username),
                    Component.text(instanceName),
                    obu_version != null ? Component.text("Protocol ").append(Component.text(obu_version)) : Component.text("no"),
                    enterButton));
        }, playerArg);

        addSyntax((sender, context) -> {
            enter(sender, context.get(playerArg));
        }, playerArg, ArgumentType.Literal("enter"));
    }

    private void enter(CommandSender sender, String name) {
        if (!(sender instanceof Player self)) {
            sender.sendMessage(Component.translatable("command.generic.must_be_player"));
            return;
        }

        Player target = findPlayer(sender, name);
        if (target == null) return;

        if (target.getInstance() == null) {
            sender.sendMessage(Component.translatable("command.player.not_in_instance",
                    Component.text(target.getUsername())));
            return;
        }

        if (self.getInstance() == target.getInstance()) {
            sender.sendMessage(Component.translatable("command.player.already_in_instance"));
            return;
        }

        self.setInstance(target.getInstance());
    }

    private Player findPlayer(CommandSender sender, String name) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUsername(name);
        if (player == null) {
            sender.sendMessage(Component.translatable("command.player.not_online",
                    Component.text(name)));
        }
        return player;
    }
}