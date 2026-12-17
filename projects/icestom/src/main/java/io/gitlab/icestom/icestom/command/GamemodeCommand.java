package io.gitlab.icestom.icestom.command;

import io.gitlab.icestom.icestom.command.helper.FuzzyFinder;
import io.gitlab.icestom.icestom.command.helper.Permissions;
import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.player.PlayerGameModeRequestEvent;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public class GamemodeCommand extends Command {

    static {
        MinecraftServer.getGlobalEventHandler().addListener(PlayerGameModeRequestEvent.class, event -> {
            final Player player = event.getPlayer();

            if (player instanceof IceStomPlayer player1 && player1.hasPermission("icestom.gamemode_anywhere").explicitlyAllowed()) {
                player.setGameMode(event.getRequestedGameMode());
            }
        });
    }

    public GamemodeCommand() {
        super("gamemode");

        setCondition(Permissions.require("icestom.event", true));

        var gamemode = ArgumentType.String("gamemode").setSuggestionCallback((sender, context, suggestion) -> {
            String input = Arrays.stream(context.getInput().split(" ", -1))
                    .toList().getLast().toLowerCase();

            FuzzyFinder.fzf(Stream.of(
                    "creative",
                    "survival",
                    "adventure",
                    "spectator"
            ), input, 4).forEach(s -> suggestion.addEntry(new SuggestionEntry(s)));
        });

        setDefaultExecutor((commandSender, context) -> {
            if (!(commandSender instanceof Player player)) return;

            if (player.getGameMode() == GameMode.SPECTATOR) {
                MinecraftServer.getGlobalEventHandler()
                        .call(new PlayerGameModeRequestEvent(player, GameMode.ADVENTURE));
            } else {
                MinecraftServer.getGlobalEventHandler()
                        .call(new PlayerGameModeRequestEvent(player, GameMode.SPECTATOR));
            }
        });

        addSyntax((commandSender, commandContext) -> {
            String gamemode_arg = commandContext.get(gamemode);

            if (!(commandSender instanceof Player player)) return;


            @Nullable GameMode gameMode = getGamemode(gamemode_arg);

            if (gameMode != null) {
                if (player instanceof IceStomPlayer player1 && player1.hasPermission("icestom.gamemode_anywhere").explicitlyAllowed()) {
                    player.setGameMode(gameMode);
                } else {
                    MinecraftServer.getGlobalEventHandler()
                            .call(new PlayerGameModeRequestEvent(player, gameMode));
                }
            }
        }, gamemode);
    }

    private static @Nullable GameMode getGamemode(String str) {
        return switch (str.toLowerCase()) {
            case "0", "survival" -> GameMode.SURVIVAL;
            case "a", "adventure" -> GameMode.ADVENTURE;
            case "c", "creative" -> GameMode.CREATIVE;
            case "s", "spec", "spectator" -> GameMode.SPECTATOR;
            default -> null;
        };
    }
}
