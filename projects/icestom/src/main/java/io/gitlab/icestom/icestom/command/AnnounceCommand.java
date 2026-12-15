package io.gitlab.icestom.icestom.command;

import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.sound.SoundEvent;

public class AnnounceCommand extends Command {

    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private static final String FORMAT = """
            <gray>-----------------------------------------</gray>

            <b><yellow>ANNOUNCEMENT</yellow></b>

            <message>

            <gray>-----------------------------------------</gray>""";

    private static final Sound ANNOUNCE_SOUND = Sound.sound(
            SoundEvent.BLOCK_BEACON_POWER_SELECT,
            Sound.Source.MASTER,
            1f,
            1f
    );

    public AnnounceCommand() {
        super("announce", "broadcast");

        var message = ArgumentType.StringArray("message");

        setCondition((sender, commandString) -> Permissions.has(sender, "icestom.command.announce"));

        setDefaultExecutor((sender, context) ->
                sender.sendMessage(Component.text("Usage: /announce <message>", NamedTextColor.RED)));

        addSyntax((sender, context) -> {
            String text = String.join(" ", context.get(message));

            Component announcement = MINI.deserialize(
                    FORMAT,
                    Placeholder.unparsed("message", text)
            );

            MinecraftServer.getConnectionManager()
                    .getOnlinePlayers()
                    .forEach(player -> {
                        player.sendMessage(announcement);
                        player.playSound(ANNOUNCE_SOUND);
                    });
        }, message);
    }
}