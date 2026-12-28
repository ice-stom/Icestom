package io.gitlab.icestom.icestom;

import io.gitlab.icestom.icestom.command.*;
import io.gitlab.icestom.icestom.config.IceStomConfig;
import io.gitlab.icestom.icestom.console.Console;
import io.gitlab.icestom.icestom.database.PreferenceDatabase;
import io.gitlab.icestom.icestom.database.TimetrialDatabase;
import io.gitlab.icestom.icestom.database.preference.PreferenceRegistry;
import io.gitlab.icestom.icestom.database.sqlite.SQLiteTimetrialDatabase;
import io.gitlab.icestom.icestom.debug.PerfHud;
import io.gitlab.icestom.icestom.entity.Boat;
import io.gitlab.icestom.icestom.entity.IceStomPlayer;
import io.gitlab.icestom.icestom.event.EventManager;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.event.stage.StageOption;
import io.gitlab.icestom.icestom.event.stage.StageRegistry;
import io.gitlab.icestom.icestom.event.stage.StageSchema;
import io.gitlab.icestom.icestom.instance.Transferable;
import io.gitlab.icestom.icestom.instance.DefaultSpawnInstance;
import io.gitlab.icestom.icestom.instance.SpawnInstance;
import io.gitlab.icestom.icestom.intergrations.IceStomModManager;
import io.gitlab.icestom.icestom.intergrations.OpenBoatUtilsManager;
import io.gitlab.icestom.icestom.permission.PermissionHandler;
import io.gitlab.icestom.icestom.permission.TriState;
import io.gitlab.icestom.icestom.plugins.PluginManager;
import io.gitlab.icestom.icestom.stages.qualifying.QualifyingStage;
import io.gitlab.icestom.icestom.stages.race.RaceStage;
import io.gitlab.icestom.icestom.stages.PodiumStage;
import io.gitlab.icestom.icestom.stages.PracticeStage;
import io.gitlab.icestom.icestom.timetrial.TimeTrialManager;
import io.gitlab.icestom.icestom.timetrial.TimeTrialingInstance;
import io.gitlab.icestom.icestom.track.library.TrackLibrary;
import io.gitlab.icestom.icestom.ui.interfaces.InterfaceManager;
import io.gitlab.icestom.icestom.intergrations.BodkinBoatHudInterface;
import io.gitlab.icestom.icestom.ui.interfaces.VanillaInterface;
import io.gitlab.icestom.icestom.ui.translation.TranslationManager;
import io.gitlab.icestom.icestom.web.PanelServer;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandManager;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityStatuses;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.EventListener;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.*;
import net.minestom.server.extras.lan.OpenToLAN;
import net.minestom.server.instance.*;
import net.minestom.server.network.packet.client.ClientPacket;
import net.minestom.server.network.packet.client.common.ClientPluginMessagePacket;
import net.minestom.server.network.packet.server.play.EntityStatusPacket;
import net.minestom.server.network.packet.server.play.EntityVelocityPacket;
import net.minestom.server.network.packet.server.play.VehicleMovePacket;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

import static io.gitlab.icestom.icestom.ui.interfaces.InterfaceManager.getHolder;

public class IceStom {

    public static final String NAMESPACE = "icestom";
    public static final String VERSION;

    public static final boolean ICESTOM_DEV_MODE = Boolean.parseBoolean(System.getProperty("icestom.dev"));

    private static final Logger log = LoggerFactory.getLogger(IceStom.class);

    public static final Path RECORDINGS_PATH = Path.of("recordings");

    private static IceStom instance;

    private final InterfaceManager.InterfaceHolder interfaceHolder;

    private final MinecraftServer minecraftServer;

    private final PluginManager pluginManager;

    private final PreferenceRegistry preferenceRegistry;
    private final TranslationManager translationManager;
    private final TrackLibrary trackLibrary;
    private final StageRegistry stageRegistry;
    private final TimeTrialManager timeTrialManager;
    private final OpenBoatUtilsManager openBoatUtilsManager;
    private final IceStomModManager icestomModManager;
    private final EventManager eventManager;

    private final Instance spawnInstance;
    private Supplier<SpawnInstance> spawnProvider = DefaultSpawnInstance::new;

    private Function<Key, Boat> boatProvider = Boat::new;
    private PermissionHandler permissionProvider = (uuid, string) -> TriState.UNSET;

    private final TimetrialDatabase timetrialDatabase;
    private final PreferenceDatabase preferenceDatabase;

    private final PerfHud perfHud = new PerfHud();

    private PanelServer panelServer;

    private boolean registerDefaultInterface = true;

    static {
        Properties properties = new Properties();

        try (InputStream input = IceStom.class
                .getClassLoader()
                .getResourceAsStream("version.properties")) {

            if (input == null) {
                throw new IllegalStateException("version.properties not found");
            }

            properties.load(input);
        } catch (IOException e) {
            log.warn("Failed to fetch version.properties");
        }

        VERSION = properties.getProperty("version");
    }

    IceStom() throws PluginManager.PluginLoadException, IOException {
        instance = this;

        log.info("Hello from IceStom!");
        if (ICESTOM_DEV_MODE) log.warn("IceStom is in development mode.");

        boolean _ = RECORDINGS_PATH.toFile().mkdirs();

        IceStomConfig config = IceStomConfig.loadConfig();

        System.setProperty("minestom.chunk-view-distance", String.valueOf(config.minestom.chunk_view_distance));
        System.setProperty("minestom.entity-view-distance", String.valueOf(config.minestom.entity_view_distance));
        System.setProperty("minestom.dispatcher-threads", String.valueOf(config.minestom.dispatcher_threads));

        Auth auth = switch (config.auth.forwarding) {
            case NONE -> config.auth.online_mode ? new Auth.Online() : new Auth.Offline();
            case VELOCITY -> new Auth.Velocity(config.auth.velocity_secret);
            case BUNGEE -> new Auth.Bungee(Set.copyOf(config.auth.bungeeguard_secrets));
        };

        minecraftServer = MinecraftServer.init(auth);

        MinecraftServer.setCompressionThreshold(config.minestom.compression_threshold);
        MinecraftServer.setBrandName(String.format("IceStom (%s)", MinecraftServer.getBrandName()));
        MinecraftServer.getConnectionManager().setPlayerProvider(IceStomPlayer::new);

        preferenceRegistry = new PreferenceRegistry();
        translationManager = new TranslationManager(getClass());

        trackLibrary = new TrackLibrary();
        trackLibrary.init();

        stageRegistry = new StageRegistry();
        stageRegistry.register(Key.key(NAMESPACE, "practice"), PracticeStage.class, PracticeStage::create,
                StageSchema.of(
                        "Practice",
                        "Free running on a track. Ends when you tell it to.",
                        StageOption.track("track", "Track", "Which track to practice on")
                ));
        stageRegistry.register(Key.key(NAMESPACE, "race"), RaceStage.class, RaceStage::create,
                StageSchema.of(
                        "Race",
                        "A gridded race. You start the countdown and wave the chequered flag.",
                        StageOption.track("track", "Track", "Which track to race on"),
                        StageOption.number("laps", "Laps", "How many laps to complete", 3, 1d, null),
                        StageOption.number("pits", "Pit stops", "How many pit stops are required", 0, 0d, null),
                        StageOption.bool("collisions", "Collisions", "Whether players collide with each other (needs OpenBoatUtils)", true),
                        StageOption.bool("allow_exclusive", "Allow Exclusive", "Allow this track to request its own world data (required for tracks that mutate the world)", false),
                        StageOption.number("ghosting_delta", "Ghosting delta", "Seconds a driver has to be behind before the drivers ahead stop seeing them. 0 is disabled.", 0, 0d, null),
                        StageOption.number("heats", "Heats", "How many heats, 0 for unlimited", 0, 0d, null),
                        StageOption.number("heat_size", "Heat size", "Most drivers per heat, 0 for unlimited", 0, 0d, null),
                        StageOption.choice("heat_fill", "Heat seeding", "What to order by: previous heat, time trial or random", "results",
                                "results", "time_trial", "random"),
                        StageOption.choice("heat_split", "Heat split", "Fill: best drivers fill heat 1, the rest overflow into the next. Even: equal blocks (top half, bottom half). Zipper: 1st to heat 1, 2nd to heat 2, and so on", "fill",
                                "fill", "even", "zipper"),
                        StageOption.choice("heat_order", "Heat order", "Which heat races first", "first_to_last",
                                "first_to_last", "last_to_first"),
                        StageOption.number("promote", "Promote", "The top x also race in the next heat", 0, 0d, null)
                ));
        stageRegistry.register(Key.key(NAMESPACE, "qualifying"), QualifyingStage.class, QualifyingStage::create,
                StageSchema.of(
                        "Qualifying",
                        "Timed laps ranked by lap time. You start the session; it ends on time or once everyone has set their laps.",
                        StageOption.track("track", "Track", "Which track to qualify on"),
                        StageOption.number("duration", "Duration", "Session length in minutes, 0 for no time limit", 10, 0d, null),
                        StageOption.number("laps", "Laps", "Laps each player can set, 0 for no lap limit", 0, 0d, null),
                        StageOption.choice("ranking", "Ranking", "How a lap time is picked from a player's laps", "fastest",
                                "fastest", "nth_fastest", "consecutive", "best_laps"),
                        StageOption.number("ranking_laps", "Ranking laps", "Which fastest lap (nth_fastest), or how many laps (consecutive, best_laps)", 1, 1d, null),
                        StageOption.choice("reset", "Reset", "When a player returns to the start", "on_request",
                                "after_lap", "on_request", "never"),
                        StageOption.number("heats", "Heats", "How many heats, 0 for unlimited", 0, 0d, null),
                        StageOption.number("heat_size", "Heat size", "Most drivers per heat, 0 for unlimited", 0, 0d, null),
                        StageOption.choice("heat_fill", "Heat seeding", "What to order by: previous heat, time trial or random", "results",
                                "results", "time_trial", "random"),
                        StageOption.choice("heat_split", "Heat split", "Fill: best drivers fill heat 1, the rest overflow into the next. Even: equal blocks (top half, bottom half). Zipper: 1st to heat 1, 2nd to heat 2, and so on", "fill",
                                "fill", "even", "zipper"),
                        StageOption.choice("heat_order", "Heat order", "Which heat races first", "first_to_last",
                                "first_to_last", "last_to_first"),
                        StageOption.number("promote", "Promote", "The top x also race in the next heat", 0, 0d, null)
                ));
        stageRegistry.register(Key.key(NAMESPACE, "podium"), PodiumStage.class, PodiumStage::create,
                StageSchema.of(
                        "Podium",
                        "Puts everyone on the podium in finishing order.",
                        StageOption.track("track", "Track", "Which track holds the podium locations")
                ));

        timeTrialManager = new TimeTrialManager();
        openBoatUtilsManager = new OpenBoatUtilsManager();

        MinecraftServer.getPacketListenerManager().setConfigurationListener(ClientPluginMessagePacket.class, (packet, player) -> {
            MinecraftServer.getGlobalEventHandler().call(new PlayerPluginMessageEvent(player, packet.channel(), packet.data()));
        });

        icestomModManager = new IceStomModManager();

        eventManager = new EventManager(Path.of("events"));

        var database = switch (config.database.type) {
            case "sqlite" -> {
                try {
                    yield new SQLiteTimetrialDatabase(Path.of("db"));
                } catch (Exception e) {
                    throw new RuntimeException("Failed to init SQLite: " + e);
                }
            }
            default -> throw new RuntimeException("Unknown database type: " + config.database.type);
        };

        // TODO: make it so you can choose for each
        timetrialDatabase = database;
        preferenceDatabase = database;

        pluginManager = new PluginManager(Path.of("plugins"));
        pluginManager.loadPlugins();

        if (registerDefaultInterface) {
            VanillaInterface vanillaInterface = new VanillaInterface();

            InterfaceManager.register(IceStom.class, vanillaInterface);
            InterfaceManager.register(TimeTrialingInstance.class, vanillaInterface);
            InterfaceManager.register(RaceStage.class, vanillaInterface);

            BodkinBoatHudInterface bodkinBoatHudInterface = new BodkinBoatHudInterface();

            InterfaceManager.register(IceStom.class, bodkinBoatHudInterface);
            InterfaceManager.register(TimeTrialingInstance.class, bodkinBoatHudInterface);
        }

        GlobalEventHandler globalEventHandler = MinecraftServer.getGlobalEventHandler();
        globalEventHandler.addChild(pluginManager.eventNode());

        interfaceHolder = getHolder(IceStom.class, this);

        globalEventHandler.addChild(openBoatUtilsManager.eventNode());
        globalEventHandler.addChild(icestomModManager.eventNode());
        globalEventHandler.addChild(perfHud.eventNode());
        globalEventHandler.addChild(InterfaceManager.EVENT_NODE);

        globalEventHandler.addListener(PlayerSpawnEvent.class, event -> {
            final IceStomPlayer player = (IceStomPlayer) event.getPlayer();

            player.setGameMode(GameMode.ADVENTURE);
            player.sendPacket(new EntityStatusPacket(
                    player.getEntityId(),
                    (byte) (EntityStatuses.Player.PERMISSION_LEVEL_0 + 2))
            );

            interfaceHolder.startWatching(player);

            if (!player.hasPermission("icestom.perfhud").explicitlyAllowed() && !ICESTOM_DEV_MODE) return;

            perfHud.addViewer(player);
        });

        globalEventHandler.addListener(PlayerDisconnectEvent.class,playerDisconnectEvent -> {
            final Player player = playerDisconnectEvent.getPlayer();

            interfaceHolder.stopWatching(player);

            if (player.getInstance() instanceof Transferable transferable) {
                transferable.release(player);
            }
        });

        globalEventHandler.addListener(PlayerPacketOutEvent.class, playerPacketOutEvent -> {
            Player player = playerPacketOutEvent.getPlayer();

            if (playerPacketOutEvent.getPacket() instanceof EntityVelocityPacket(int entityId, Vec _)) {
                Instance instanceContainer = player.getInstance();

                if (instanceContainer == null) return; // we can get unlucky when people leave

                Entity entity = instanceContainer.getEntityById(entityId);

                if (entity instanceof Boat) {
                    playerPacketOutEvent.setCancelled(true);
                }
            }

            if (playerPacketOutEvent.getPacket() instanceof VehicleMovePacket) {
                playerPacketOutEvent.setCancelled(true);
            }
        });

        spawnInstance = (Instance) spawnProvider.get();

        CommandManager commandManager = MinecraftServer.getCommandManager();
        commandManager.register(new DebugCommand());
        commandManager.register(new StopCommand());
    }

    public void setRegisterDefaultInterface(boolean registerDefaultInterface) {
        this.registerDefaultInterface = registerDefaultInterface;
    }

    @SuppressWarnings("UnstableApiUsage")
    public void startStandard() {
        CommandManager commandManager = MinecraftServer.getCommandManager();
        commandManager.register(new BoatCommand());
        commandManager.register(new TimeTrialCommand());
        commandManager.register(new SettingCommand());
        commandManager.register(new TrackCommand());
        commandManager.register(new TimesCommand());
        commandManager.register(new SpawnCommand());
        commandManager.register(new EventCommand());
        commandManager.register(new ResetCommand());
        commandManager.register(new GamemodeCommand());
        commandManager.register(new PanelCommand());

        InstanceManager instanceManager = MinecraftServer.getInstanceManager();
        instanceManager.registerInstance(spawnInstance);

        ((SpawnInstance) spawnInstance).init();

        GlobalEventHandler globalEventHandler = MinecraftServer.getGlobalEventHandler();

        globalEventHandler.addListener(AsyncPlayerConfigurationEvent.class, event -> {
            final Player player = event.getPlayer();

            EventStage stage = eventManager.findParticipatingStage(player);

            if (stage != null) {
                player.eventNode().addListener(EventListener.builder(PlayerSpawnEvent.class)
                        .expireCount(1)
                        .handler(_ -> {
                            player.scheduler().scheduleNextTick(() -> stage.acceptTransfer(player));
                        })
                        .build());

                event.setSpawningInstance(stage.getTransferDestination());

                return;
            }

            event.setSpawningInstance(spawnInstance);
            player.setRespawnPoint(((SpawnInstance) spawnInstance).spawnLocation(player));

            if (ICESTOM_DEV_MODE) {
                player.eventNode().addListener(EventListener.builder(PlayerSpawnEvent.class)
                        .expireCount(1)
                        .handler(_ -> event.getPlayer().sendMessage(Component.translatable("message.icestom.dev_mode_warning")))
                        .build());
            }
        });

        if (ICESTOM_DEV_MODE) {
            OpenToLAN.open();
        }

        IceStomConfig config = IceStomConfig.getConfig();

        log.info("Starting IceStom server on {}:{}", config.network.bind, config.network.port);

        pluginManager.startPlugins();

        minecraftServer.start(config.network.bind, config.network.port);

        MinecraftServer.getPacketListenerManager().setConfigurationListener(ClientPacket.class, (packet, player) -> {
            log.info("{}", packet);
        });


        startPanel();

        Console console = new Console();
        Thread consoleThread = new Thread(console::start, "console");
        consoleThread.setDaemon(true);
        consoleThread.start();

        MinecraftServer.getSchedulerManager().buildShutdownTask(console::stop);
    }

    public void setSpawnProvider(Supplier<SpawnInstance> spawnProvider) {
        this.spawnProvider = spawnProvider;
    }

    public void setBoatProvider(Function<Key, Boat> boatProvider) {
        this.boatProvider = boatProvider;
    }

    public void setPermissionProvider(PermissionHandler permissionHandler) {
        this.permissionProvider = permissionHandler;
    }

    public PermissionHandler getPermissionProvider() {
        return permissionProvider;
    }

    public Function<Key, Boat> getBoatProvider() { return boatProvider; }

    public TrackLibrary getTrackLibrary() { return trackLibrary; }
    public TimeTrialManager getTimeTrialManager() { return timeTrialManager; }
    public StageRegistry getStageRegistry() { return stageRegistry; }
    public TranslationManager getTranslationManager() { return translationManager; }
    public SpawnInstance getSpawnInstance() { return (SpawnInstance) spawnInstance; }
    public TimetrialDatabase getTimetrialDatabase() { return timetrialDatabase; }
    public PreferenceDatabase getPreferenceDatabase() { return preferenceDatabase; }
    public EventManager getEventManager() { return eventManager; }
    public PreferenceRegistry getPreferenceRegistry() { return preferenceRegistry; }
    public @Nullable PanelServer getPanelServer() { return panelServer; }

    private void startPanel() {
        IceStomConfig.WebConfigSection web = IceStomConfig.getWebConfig();

        if (!web.enabled) return;

        try {
            panelServer = new PanelServer(web);
            panelServer.start();
        } catch (IOException e) {
            panelServer = null;
            log.error("Failed to start the event panel on {}:{}", web.bind, web.port, e);
            return;
        }

        MinecraftServer.getSchedulerManager().buildShutdownTask(panelServer::stop);
    }

    static void main(String[] args) throws IOException, PluginManager.PluginLoadException {
        instance = new IceStom();

        instance.startStandard();
    }

    public static IceStom getInstance() {
        return instance;
    }
}