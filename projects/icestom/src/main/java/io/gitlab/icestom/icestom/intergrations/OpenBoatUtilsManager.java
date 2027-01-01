package io.gitlab.icestom.icestom.intergrations;

import io.github.openboatutils.protocol.OBUChannel;
import io.github.openboatutils.protocol.OBUPacket;
import io.github.openboatutils.protocol.TamperVerifier;
import io.github.openboatutils.protocol.channels.OBUSettingsPacket;
import io.github.openboatutils.protocol.impl.DataOutputStreamWriter;
import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.config.IceStomConfig;
import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import io.gitlab.icestom.icestom.ui.event.GenericErrorMessageEvent;
import io.gitlab.icestom.icestom.ui.event.GenericWarningMessageEvent;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventHandler;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.network.packet.client.common.ClientPongPacket;
import net.minestom.server.network.packet.server.common.PingPacket;
import net.minestom.server.network.packet.server.common.PluginMessagePacket;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class OpenBoatUtilsManager implements EventHandler<Event> {

    // https://openboatutils.github.io/developers/versions.html
    // openboatutils:configuration was introduced in this version
    private static final short MIN_OPENBOATUTILS_VERSION = 19;
    private static final short MIN_VERIFIER_VERSION = 23;
    private static final int PING_ID = 0x484F4C44;

    private static final Logger log = LoggerFactory.getLogger(OpenBoatUtilsManager.class);

    private final PluginMessagePacket joinSettingPacket;
    private final EventNode<Event> eventNode = EventNode.all("openboatutils");
    private final @Nullable TamperVerifier verifier;

    /** State for players currently in their first configuration. */
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    private static final class Session {
        final CompletableFuture<Void> pong = new CompletableFuture<>();
        final CompletableFuture<Void> verified = new CompletableFuture<>();
        volatile boolean challengeSent;
        volatile TamperVerifier.@Nullable Challenge challenge; // null once answered
    }

    public OpenBoatUtilsManager() {
        var config = IceStomConfig.getConfig().openboatutils;
        try {
            joinSettingPacket = writeOBUPacket(
                    new OBUSettingsPacket.Compound(new OBUSettingsPacket.CompoundPayload(List.of(
                            new OBUSettingsPacket.InterpolationCompatibility(config.interpolation_compatibility),
                            new OBUSettingsPacket.ResetOnWorldLoad(false),
                            new OBUSettingsPacket.ResendVersion())
                    )));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        if (config.verifier.enabled) {
            Path buildDir = Path.of(config.verifier.build_folder);
            Path masterKey = Path.of(config.verifier.master_key);
            log.info("Enabling OpenBoatUtils verification! Build dir: {}, key: {}", buildDir, masterKey);
            try {
                verifier = new TamperVerifier(buildDir, masterKey);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        } else {
            verifier = null;
        }

        MinecraftServer.getPacketListenerManager()
                .setConfigurationListener(ClientPongPacket.class, this::handleConfigurationPong);

        eventNode.addListener(AsyncPlayerConfigurationEvent.class, this::playerConfiguration);
        eventNode.addListener(PlayerPluginMessageEvent.class, this::pluginMessage);
        eventNode.addListener(PlayerSpawnEvent.class, this::playerSpawn);
        eventNode.addListener(PlayerDisconnectEvent.class, this::playerDisconnect);
    }

    private void handleConfigurationPong(ClientPongPacket packet, Player player) {
        if (packet.id() != PING_ID) return;
        var session = sessions.get(player.getUuid());
        if (session != null) session.pong.complete(null);
    }

    private void playerConfiguration(AsyncPlayerConfigurationEvent event) {
        // The mod allows one tamper check per join, so reconfiguration is not checked again
        if (!event.isFirstConfig()) return;

        final IceStomPlayer player = (IceStomPlayer) event.getPlayer();
        final UUID uuid = player.getUuid();
        final var config = IceStomConfig.getConfig().openboatutils;
        final var session = new Session();
        sessions.put(uuid, session);

        try {
            player.sendPacket(new PingPacket(PING_ID));
            session.pong.orTimeout(4, TimeUnit.SECONDS).join();
            if (!player.isOnline()) return;

            if (player.getOpenBoatUtilsVersion() == null) {
                if (config.require_installed) {
                    player.kick(Component.translatable("message.openboatutils.required_on_this_server"));
                }
                return;
            }

            if (session.challengeSent) {
                try {
                    session.verified.orTimeout(4, TimeUnit.SECONDS).join();
                } catch (CompletionException e) {
                    if (config.verifier.require_verification) {
                        player.kick(Component.translatable("message.openboatutils.verifier_ignored"));
                    }
                }
            }
        } catch (CompletionException e) {
            player.kick(Component.translatable("message.icestom.failed_transaction"));
        } finally {
            sessions.remove(uuid, session);
        }
    }

    private void pluginMessage(PlayerPluginMessageEvent event) {
        final IceStomPlayer player = (IceStomPlayer) event.getPlayer();
        final var session = sessions.get(player.getUuid());
        if (session == null) return;

        final String channel = event.getIdentifier();
        if (OBUChannel.CONFIGURATION.getChannel().equals(channel)) {
            configurationMessage(player, session, event.getMessage());
        } else if (OBUChannel.CHALLENGE_CONFIGURATION.getChannel().equals(channel)) {
            challengeResponse(player, session, event.getMessage());
        }
    }

    private void configurationMessage(IceStomPlayer player, Session session, byte[] message) {
        if (player.getOpenBoatUtilsVersion() != null) return;
        final var config = IceStomConfig.getConfig().openboatutils;

        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(message));
            if (in.readShort() != 0) return;
            int version = in.readInt();

            boolean tooOldToVerify = verifier != null && config.verifier.require_verification
                    && version < MIN_VERIFIER_VERSION;

            if (version < MIN_OPENBOATUTILS_VERSION) {
                if (config.require_installed || tooOldToVerify) {
                    player.kick(Component.translatable("message.openboatutils.outdated_version"));
                } else {
                    player.eventNode().addListener(EventListener.builder(PlayerSpawnEvent.class)
                            .handler(event -> MinecraftServer.getGlobalEventHandler().call(new GenericErrorMessageEvent(player,
                                    Component.translatable("message.openboatutils.outdated_version"))))
                                .expireCount(1)
                            .build());
                }
                return;
            }

            if (tooOldToVerify) {
                player.kick(Component.translatable("message.openboatutils.outdated_version"));
                return;
            }

            boolean unstable = in.readBoolean();
            if (unstable && !allowUnstable(player)) return;

            player.setOpenBoatUtilsVersion(version);

            if (verifier != null && version >= MIN_VERIFIER_VERSION) {
                var challenge = verifier.challenge(OBUChannel.Phase.CONFIGURATION);
                session.challenge = challenge;
                session.challengeSent = true;
                player.sendPacket(writeOBUPacket(challenge));
            }
        } catch (IOException e) {
            player.kick(Component.translatable("message.openboatutils.generic_failed_configuration"));
        }
    }

    /** Returns false if the player was kicked. */
    private boolean allowUnstable(IceStomPlayer player) {
        var permission = player.hasPermission("icestom.openboatutils.allow_unstable");

        // block anyone that has this negated
        if (!permission.defaultAllowed()) {
            player.kick(Component.translatable("message.openboatutils.block_unstable"));
            return false;
        }

        if (IceStomConfig.getConfig().openboatutils.block_unstable && !permission.explicitlyAllowed()) {
            if (!IceStom.ICESTOM_DEV_MODE) {
                player.kick(Component.translatable("message.openboatutils.block_unstable"));
                return false;
            }

            player.eventNode().addListener(EventListener.builder(PlayerSpawnEvent.class)
                    .handler(event -> MinecraftServer.getGlobalEventHandler().call(new GenericWarningMessageEvent(player,
                            Component.translatable("message.openboatutils.development_unstable"))))
                    .expireCount(1)
                    .build());
        } else {
            player.eventNode().addListener(EventListener.builder(PlayerSpawnEvent.class)
                    .handler(event -> MinecraftServer.getGlobalEventHandler().call(new GenericWarningMessageEvent(player,
                            Component.translatable("message.openboatutils.warning_unstable"))))
                    .expireCount(1)
                    .build());
        }
        return true;
    }

    private void challengeResponse(IceStomPlayer player, Session session, byte[] message) {
        var challenge = session.challenge;
        if (verifier == null || challenge == null) return; // unsolicited or duplicate
        session.challenge = null;

        var result = verifier.verify(challenge, player.getUuid(), message);
        var config = IceStomConfig.getConfig().openboatutils.verifier;

        switch (result.status()) {
            case VERIFIED -> session.verified.complete(null);
            case BAD_PROOF -> reject(player, session, "message.openboatutils.verifier_bad_proof");
            case UNCERTIFIED_KEY -> reject(player, session, "message.openboatutils.verifier_third_party");
            case UNKNOWN_BUILD -> {
                if (config.require_verification) {
                    player.kick(Component.translatable("message.openboatutils.verifier_unknown_build"));
                } else {
                    session.verified.complete(null);
                }
            }
            case MALFORMED -> player.kick(Component.translatable("message.openboatutils.verifier_malformed"));
        }
    }

    private void reject(Player player, Session session, String reason) {
        var config = IceStomConfig.getConfig().openboatutils.verifier;
        if (config.silent_mode) {
            session.verified.complete(null);
        } else {
            player.kick(Component.translatable(config.stealth_mode
                    ? "message.openboatutils.verifier_generic" : reason));
        }
    }

    // The mod resets its settings on joining the play phase, so send them after that
    private void playerSpawn(PlayerSpawnEvent event) {
        if (!event.isFirstSpawn()) return;
        final IceStomPlayer player = (IceStomPlayer) event.getPlayer();
        if (player.getOpenBoatUtilsVersion() != null) player.sendPacket(joinSettingPacket);
    }

    private void playerDisconnect(PlayerDisconnectEvent event) {
        var session = sessions.remove(event.getPlayer().getUuid());
        if (session == null) return;
        session.pong.complete(null);
        session.verified.complete(null);
    }

    public @NonNull EventNode<Event> eventNode() {
        return eventNode;
    }

    public static PluginMessagePacket writeOBUPacket(OBUPacket packet) throws IOException {
        DataOutputStreamWriter writer = new DataOutputStreamWriter();
        try {
            packet.write(writer);
        } catch (IOException e) {
            log.error("Failed to write OpenBoatUtils plugin message", e);
            throw e;
        }
        return new PluginMessagePacket(packet.getChannel().getChannel(), writer.toBytes());
    }
}