package com.ryuwilliam.hardcorereset.manager;

import com.ryuwilliam.hardcorereset.HardcoreReset;
import com.ryuwilliam.hardcorereset.model.DeathInfo;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent.QuitReason;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public class GameManager {

    private static final String CFG_ROUND = "round";
    private static final String CFG_WORLD = "active-world";
    private static final String CFG_SEED = "seed";
    private static final String CFG_DELETE_OLD = "delete-old-worlds";
    private static final String CFG_DELAY = "restart-delay-ticks";
    private static final String CFG_COUNTDOWN = "countdown-seconds";
    private static final String CFG_SOUND = "death-sound";
    private static final String CFG_HARDCORE = "hardcore";
    private static final String CFG_LOGOUT_DEATH = "logout-death-seconds";

    private static final double FULL_HEALTH = 20.0;

    private static final String DEFAULT_WORLD = "world";
    private static final String NETHER_SUFFIX = "_nether";
    private static final String END_SUFFIX = "_the_end";
    private static final String RUN_ID_NAMESPACE = "hardcorereset";

    private static final int CLEANUP_INITIAL_DELAY_TICKS = 100;
    private static final int CLEANUP_RETRY_PERIOD_TICKS = 20;
    private static final long CLEANUP_TIMEOUT_MILLIS = 30_000L;

    private static final int LOGOUT_TICKET_RADIUS_CHUNKS = 3;
    private static final double LOGOUT_MOB_RADIUS = 64.0;

    // Punto de llegada vanilla al End (plataforma de obsidiana).
    private static final int END_PLATFORM_X = 100;
    private static final int END_PLATFORM_Y = 49;
    private static final int END_PLATFORM_Z = 0;

    private final HardcoreReset plugin;
    private final NamespacedKey runIdKey;

    private boolean restarting = false;
    private int round = 1;
    private int roundGeneration = 0;
    private long currentSeed;
    private boolean hardcore = false;

    // Jugadores que están en pleno respawn forzado de una muerte hardcore.
    // finishRoundTransition lo consulta para no competir con ese respawn.
    private final Set<UUID> hardcoreRespawns = ConcurrentHashMap.newKeySet();

    // Desconexiones durante la ronda: si no vuelven antes del límite, mueren.
    private final Map<UUID, PendingLogout> logoutDeaths = new ConcurrentHashMap<>();

    // Chunks mantenidos cargados/tickeando mientras corre un contador.
    private final Map<ChunkKey, Integer> chunkTickets = new ConcurrentHashMap<>();

    private record ChunkKey(String world, int x, int z) {
    }

    private record PendingLogout(
            BukkitTask task,
            int generation,
            DeathInfo info,
            BossBar bar,
            long deadlineMillis,
            long totalMillis,
            List<ChunkKey> tickets
    ) {
    }

    // Desconexión legal con /disconnect: cuenta atrás y autorización de salida.
    private final Map<UUID, LegalLogout> legalLogouts = new ConcurrentHashMap<>();
    private final Set<UUID> safeLogouts = ConcurrentHashMap.newKeySet();

    private record LegalLogout(
            BukkitTask task,
            BossBar bar,
            long deadlineMillis,
            long totalMillis,
            int generation
    ) {
    }

    // Guardamos SOLO el nombre del mundo. Nunca un World ni una Location entre
    // runs: los resolvemos con Bukkit.getWorld(...) cada vez que hacen falta.
    private String activeWorldName = DEFAULT_WORLD;

    public GameManager(HardcoreReset plugin) {
        this.plugin = plugin;
        this.runIdKey = new NamespacedKey(RUN_ID_NAMESPACE, "run-id");
    }

    /* --------------------------------------------------------------------- */
    /* Arranque                                                              */
    /* --------------------------------------------------------------------- */

    public void initialize() {
        plugin.saveDefaultConfig();

        // 0 es un valor válido: lo deja así /run reset antes de generar la ronda 1.
        round = Math.max(0, plugin.getConfig().getInt(CFG_ROUND, 1));
        activeWorldName = plugin.getConfig().getString(CFG_WORLD, DEFAULT_WORLD);
        currentSeed = plugin.getConfig().getLong(CFG_SEED, 0L);
        hardcore = plugin.getConfig().getBoolean(CFG_HARDCORE, false);

        if (activeWorldName == null || activeWorldName.isBlank()) {
            activeWorldName = DEFAULT_WORLD;
        }

        World active = Bukkit.getWorld(activeWorldName);

        if (active == null) {
            // Si el mundo guardado ya existe en disco se carga tal cual (la
            // partida continúa donde estaba). Si no existe, se crea.
            active = createOrLoadWorld(activeWorldName, currentSeed, World.Environment.NORMAL);
        }

        if (active == null) {
            plugin.getLogger().severe(
                    "No se pudo cargar el mundo activo '" + activeWorldName
                            + "'. Usando '" + DEFAULT_WORLD + "'."
            );
            activeWorldName = DEFAULT_WORLD;
            active = Bukkit.getWorld(DEFAULT_WORLD);
        }

        if (active == null) {
            plugin.getLogger().severe(
                    "El mundo por defecto tampoco existe. El plugin no puede continuar."
            );
            return;
        }

        currentSeed = active.getSeed();
        applyHardcore(active);
        saveState();

        // Crea/carga el Nether y el End de esta run para que los portales no
        // caigan en los mundos vanilla compartidos (the_nether / the_end).
        ensureRunDimensions(activeWorldName, currentSeed);

        // Recupera mundos huérfanos de rondas anteriores que no se pudieron
        // borrar (por ejemplo, si la limpieza se quedó sin reintentos).
        sweepOrphanWorlds();

        // Recupera el cronómetro de la ronda si el servidor se reinició a mitad.
        plugin.getStatsManager().resumeRound(round, activeWorldName, currentSeed);

        plugin.getLogger().info(
                "GameManager iniciado. Ronda: " + round
                        + " | Mundo: " + activeWorldName
                        + " | Seed: " + currentSeed
                        + " | Hardcore: " + hardcore
        );
    }

    /* --------------------------------------------------------------------- */
    /* Fin de ronda                                                          */
    /* --------------------------------------------------------------------- */

    /**
     * Cierra la ronda a causa de una muerte: registra estadísticas, anuncia el
     * contexto de la muerte y lanza la cuenta atrás hacia el mundo nuevo.
     */
    public void restartRound(DeathInfo info) {
        cancelAllLogoutDeaths();

        if (restarting) {
            plugin.getLogger().info(
                    "Muerte de " + info.victimName()
                            + " ignorada: ya hay una transición de ronda en curso."
            );
            return;
        }

        restarting = true;

        plugin.getLogger().info(
                "Transición de ronda iniciada por la muerte de " + info.victimName()
                        + " (" + info.causeLabel() + ") en " + info.dimension() + "."
        );

        StatsManager.RoundEndResult result = plugin.getStatsManager()
                .recordRoundEnd(info, System.currentTimeMillis());

        Player victim = Bukkit.getPlayer(info.victimId());

        if (victim != null) {
            plugin.getStatsManager().updateTabList(victim);
            victim.sendTitle(
                    "§c§lHas muerto",
                    "§eTú acabaste la ronda",
                    10,
                    60,
                    20
            );
        }

        broadcastDeath(info, result);

        // Sacar a los muertos de la pantalla de muerte lo antes posible.
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.isDead()) {
                    player.spigot().respawn();
                }
            }
        });

        startCountdownThenGenerate();
    }

    /**
     * Gestiona la desconexión de un jugador durante la ronda.
     *
     * - DISCONNECTED (cierre del cliente / Guardar y salir): cierra la ronda
     *   al instante.
     * - TIMED_OUT (caída de internet/ping): da un margen para reconectar; si
     *   no vuelve, cuenta como muerte.
     * - KICKED / ERRONEOUS_STATE: no cuentan.
     */
    public void handleQuit(Player player, QuitReason reason) {
        if (Bukkit.getServer().isStopping()) {
            return;
        }

        UUID playerId = player.getUniqueId();

        if (safeLogouts.remove(playerId)) {
            cancelLegalDisconnect(playerId);
            plugin.getLogger().info("Desconexión legal de " + player.getName() + ".");
            return;
        }

        cancelLegalDisconnect(playerId);

        int seconds = plugin.getConfig().getInt(CFG_LOGOUT_DEATH, 120);

        if (seconds <= 0
                || !plugin.isEnabled()
                || restarting
                || round <= 0
                || player.isDead()
                || !isRunWorld(player.getWorld().getName())) {
            return;
        }

        if (reason == QuitReason.KICKED || reason == QuitReason.ERRONEOUS_STATE) {
            plugin.getLogger().info(
                    "Salida de " + player.getName() + " (" + reason
                            + "); no cuenta como desconexión."
            );
            return;
        }

        if (reason == QuitReason.DISCONNECTED) {
            cancelLogoutDeath(playerId, false);

            DeathInfo info = buildDisconnectInfo(player, "cerró la conexión");

            plugin.getLogger().info(
                    "Cierre de conexión de " + player.getName()
                            + " durante la ronda; se reinicia la ronda."
            );

            restartRound(info);
            return;
        }

        // TIMED_OUT (o una razón desconocida): margen para reconectar.
        DeathInfo info = buildDisconnectInfo(player, "perdió la conexión");

        cancelLogoutDeath(playerId, false);

        List<ChunkKey> tickets = keepLogoutAreaLoaded(player.getWorld(), player.getLocation());
        makeNearbyMobsPersistent(player.getWorld(), player.getLocation());

        long totalMillis = seconds * 1000L;
        long deadline = System.currentTimeMillis() + totalMillis;

        BossBar bar = Bukkit.createBossBar(
                logoutBarTitle(player.getName(), seconds),
                BarColor.RED,
                BarStyle.SOLID
        );
        bar.setProgress(1.0);
        addBarToOnlinePlayers(bar);

        BukkitTask task = Bukkit.getScheduler().runTaskTimer(
                plugin,
                () -> tickLogoutDeath(playerId),
                20L,
                20L
        );

        logoutDeaths.put(
                playerId,
                new PendingLogout(
                        task,
                        roundGeneration,
                        info,
                        bar,
                        deadline,
                        totalMillis,
                        tickets
                )
        );

        plugin.getLogger().info(
                "Timeout de red de " + player.getName() + " durante la ronda " + round
                        + "; si no vuelve en " + seconds + "s, contará como muerte."
        );
    }

    private DeathInfo buildDisconnectInfo(Player player, String causeLabel) {
        Location location = player.getLocation();

        return new DeathInfo(
                player.getUniqueId(),
                player.getName(),
                "DISCONNECT",
                causeLabel,
                null,
                dimensionLabel(player.getWorld()),
                location.getBlockX(),
                location.getBlockY(),
                location.getBlockZ(),
                System.currentTimeMillis()
        );
    }

    /**
     * Inicia la desconexión legal: el jugador debe permanecer en la ronda
     * durante el contador. Si lo completa, podrá salir sin penalización.
     */
    public void requestLegalDisconnect(Player player) {
        int seconds = plugin.getConfig().getInt(CFG_LOGOUT_DEATH, 120);

        if (seconds <= 0) {
            player.sendMessage(
                    "§eLa penalización por desconexión está desactivada; puedes salir cuando quieras."
            );
            return;
        }

        if (!isRunWorld(player.getWorld().getName())) {
            player.sendMessage(
                    "§eNo estás en una ronda activa; puedes desconectarte sin penalización."
            );
            return;
        }

        if (restarting || round <= 0) {
            player.sendMessage(
                    "§eLa ronda ya está terminando; puedes desconectarte sin penalización."
            );
            return;
        }

        UUID playerId = player.getUniqueId();

        if (safeLogouts.contains(playerId)) {
            player.sendMessage(
                    "§aYa tienes la desconexión legal completada. Puedes salir sin penalización."
            );
            return;
        }

        LegalLogout active = legalLogouts.get(playerId);

        if (active != null) {
            player.sendMessage(
                    "§eYa estás en cuenta atrás de desconexión legal: §f"
                            + formatSeconds(ceilSeconds(
                                    active.deadlineMillis() - System.currentTimeMillis()
                            ))
                            + "§e. Usa §f/disconnect cancel§e para cancelarla."
            );
            return;
        }

        long totalMillis = seconds * 1000L;
        long deadline = System.currentTimeMillis() + totalMillis;

        BossBar bar = Bukkit.createBossBar(
                legalBarTitle(seconds),
                BarColor.BLUE,
                BarStyle.SOLID
        );
        bar.setProgress(1.0);
        bar.addPlayer(player);

        BukkitTask task = Bukkit.getScheduler().runTaskTimer(
                plugin,
                () -> tickLegalDisconnect(playerId),
                20L,
                20L
        );

        legalLogouts.put(
                playerId,
                new LegalLogout(task, bar, deadline, totalMillis, roundGeneration)
        );

        player.sendMessage(
                "§aDesconexión legal iniciada: §f" + seconds
                        + "s§a. Si sales antes, se aplicará la penalización."
        );
        plugin.getLogger().info(
                "Desconexión legal iniciada por " + player.getName()
                        + " (" + seconds + "s)."
        );
    }

    public void cancelLegalDisconnectRequest(Player player) {
        UUID playerId = player.getUniqueId();
        boolean safe = safeLogouts.remove(playerId);
        LegalLogout legal = legalLogouts.get(playerId);

        if (legal == null && !safe) {
            player.sendMessage("§eNo tienes una desconexión legal en curso.");
            return;
        }

        cancelLegalDisconnect(playerId);
        player.sendMessage("§eDesconexión legal cancelada. Sigues jugando normalmente.");
        plugin.getLogger().info("Desconexión legal cancelada por " + player.getName() + ".");
    }

    private void tickLegalDisconnect(UUID playerId) {
        LegalLogout legal = legalLogouts.get(playerId);

        if (legal == null) {
            return;
        }

        Player player = Bukkit.getPlayer(playerId);

        if (player == null) {
            cancelLegalDisconnect(playerId);
            return;
        }

        if (restarting || roundGeneration != legal.generation()) {
            cancelLegalDisconnect(playerId);
            return;
        }

        long remaining = legal.deadlineMillis() - System.currentTimeMillis();

        if (remaining <= 0) {
            legalLogouts.remove(playerId);
            legal.task().cancel();
            legal.bar().removeAll();
            safeLogouts.add(playerId);

            plugin.getLogger().info(
                    "Desconexión legal completada por " + player.getName()
                            + "; expulsando sin ban."
            );
            player.kick(Component.text(
                    "Desconexión legal completada. Puedes volver cuando quieras."
            ));
            return;
        }

        legal.bar().setProgress(
                Math.max(0.0, Math.min(1.0, remaining / (double) legal.totalMillis()))
        );
        legal.bar().setTitle(legalBarTitle(ceilSeconds(remaining)));
    }

    private void cancelLegalDisconnect(UUID playerId) {
        LegalLogout legal = legalLogouts.remove(playerId);

        if (legal == null) {
            return;
        }

        legal.task().cancel();
        legal.bar().removeAll();
    }

    private String legalBarTitle(long secondsRemaining) {
        return "§aDesconexión legal: §f" + formatSeconds(secondsRemaining);
    }

    private void tickLogoutDeath(UUID playerId) {
        PendingLogout pending = logoutDeaths.get(playerId);

        if (pending == null) {
            return;
        }

        if (Bukkit.getPlayer(playerId) != null) {
            cancelLogoutDeath(playerId, true);
            return;
        }

        if (restarting || roundGeneration != pending.generation()) {
            plugin.getLogger().info(
                    "Contador de desconexión de " + pending.info().victimName()
                            + " descartado: la ronda ya cambió."
            );
            cancelLogoutDeath(playerId, false);
            return;
        }

        long remaining = pending.deadlineMillis() - System.currentTimeMillis();

        if (remaining <= 0) {
            logoutDeaths.remove(playerId);
            pending.task().cancel();
            pending.bar().removeAll();
            releaseLogoutArea(pending.tickets());

            plugin.getLogger().info(
                    "Muerte por desconexión: " + pending.info().victimName()
                            + " no volvió a tiempo."
            );

            restartRound(pending.info());
            return;
        }

        pending.bar().setProgress(
                Math.max(0.0, Math.min(1.0, remaining / (double) pending.totalMillis()))
        );
        pending.bar().setTitle(
                logoutBarTitle(pending.info().victimName(), ceilSeconds(remaining))
        );
        addBarToOnlinePlayers(pending.bar());
    }

    private boolean cancelLogoutDeath(UUID playerId, boolean notifyPlayer) {
        PendingLogout pending = logoutDeaths.remove(playerId);

        if (pending == null) {
            return false;
        }

        pending.task().cancel();
        pending.bar().removeAll();
        releaseLogoutArea(pending.tickets());

        if (notifyPlayer && pending.generation() == roundGeneration) {
            plugin.getLogger().info(
                    "Desconexión de " + pending.info().victimName()
                            + " cancelada: volvió a tiempo."
            );

            Player online = Bukkit.getPlayer(playerId);

            if (online != null) {
                online.sendMessage(
                        "§aHas vuelto a tiempo. La cuenta de desconexión se canceló."
                );
            }
        }

        return true;
    }

    public void cancelAllLogoutDeaths() {
        for (PendingLogout pending : logoutDeaths.values()) {
            pending.task().cancel();
            pending.bar().removeAll();
            releaseLogoutArea(pending.tickets());
        }

        logoutDeaths.clear();
        chunkTickets.clear();

        for (LegalLogout legal : legalLogouts.values()) {
            legal.task().cancel();
            legal.bar().removeAll();
        }

        legalLogouts.clear();
        safeLogouts.clear();
    }

    public boolean cancelLogoutCounter(UUID playerId) {
        boolean canceled = false;

        if (logoutDeaths.containsKey(playerId)) {
            cancelLogoutDeath(playerId, false);
            canceled = true;
        }

        if (legalLogouts.containsKey(playerId)) {
            cancelLegalDisconnect(playerId);
            canceled = true;
        }

        if (safeLogouts.remove(playerId)) {
            canceled = true;
        }

        return canceled;
    }

    public int cancelAllLogoutCounters() {
        int count = logoutDeaths.size() + legalLogouts.size() + safeLogouts.size();
        cancelAllLogoutDeaths();
        return count;
    }

    private List<ChunkKey> keepLogoutAreaLoaded(World world, Location location) {
        List<ChunkKey> tickets = new ArrayList<>();
        int centerX = location.getBlockX() >> 4;
        int centerZ = location.getBlockZ() >> 4;

        for (int dx = -LOGOUT_TICKET_RADIUS_CHUNKS; dx <= LOGOUT_TICKET_RADIUS_CHUNKS; dx++) {
            for (int dz = -LOGOUT_TICKET_RADIUS_CHUNKS; dz <= LOGOUT_TICKET_RADIUS_CHUNKS; dz++) {
                int chunkX = centerX + dx;
                int chunkZ = centerZ + dz;
                ChunkKey key = new ChunkKey(world.getName(), chunkX, chunkZ);
                int count = chunkTickets.merge(key, 1, Integer::sum);

                if (count == 1) {
                    world.addPluginChunkTicket(chunkX, chunkZ, plugin);
                }

                tickets.add(key);
            }
        }

        return tickets;
    }

    private void releaseLogoutArea(List<ChunkKey> tickets) {
        if (tickets == null) {
            return;
        }

        for (ChunkKey key : tickets) {
            Integer remaining = chunkTickets.merge(key, -1, Integer::sum);

            if (remaining == null || remaining > 0) {
                continue;
            }

            chunkTickets.remove(key);
            World world = Bukkit.getWorld(key.world());

            if (world != null) {
                world.removePluginChunkTicket(key.x(), key.z(), plugin);
            }
        }
    }

    private void makeNearbyMobsPersistent(World world, Location location) {
        for (Entity entity : world.getNearbyEntities(
                location,
                LOGOUT_MOB_RADIUS,
                LOGOUT_MOB_RADIUS,
                LOGOUT_MOB_RADIUS
        )) {
            if (entity instanceof Mob mob) {
                mob.setPersistent(true);
            }
        }
    }

    private String logoutBarTitle(String playerName, long secondsRemaining) {
        return "§e" + playerName + " §7se desconectó §8| §c"
                + formatSeconds(secondsRemaining) + " §7para morir";
    }

    private void addBarToOnlinePlayers(BossBar bar) {
        for (Player online : Bukkit.getOnlinePlayers()) {
            bar.addPlayer(online);
        }
    }

    private long ceilSeconds(long millis) {
        return (millis + 999L) / 1000L;
    }

    private String formatSeconds(long seconds) {
        long total = Math.max(0L, seconds);
        return String.format("%02d:%02d", total / 60L, total % 60L);
    }

    private String dimensionLabel(World world) {
        return switch (world.getEnvironment()) {
            case NETHER -> "Nether";
            case THE_END -> "End";
            default -> "Overworld";
        };
    }

    private void broadcastDeath(DeathInfo info, StatsManager.RoundEndResult result) {
        Bukkit.broadcastMessage("");
        Bukkit.broadcastMessage("§c§l¡PARTIDA TERMINADA!");
        Bukkit.broadcastMessage(
                "§c" + info.victimName() + " ha muerto §7(" + info.causeLabel() + ")§c."
        );
        Bukkit.broadcastMessage(
                "§7Mundo: §f" + info.dimension()
                        + " §7| Ubicación: §f"
                        + info.x() + ", " + info.y() + ", " + info.z()
        );
        Bukkit.broadcastMessage(
                "§7Muertes de " + info.victimName() + ": §f" + result.totalDeaths()
        );
        Bukkit.broadcastMessage(
                "§7La ronda " + result.roundNumber() + " duró: §f"
                        + StatsManager.formatDuration(result.durationMillis())
        );

        if (result.newRecord()) {
            Bukkit.broadcastMessage(
                    "§e§l¡Nuevo récord de supervivencia! §7("
                            + StatsManager.formatDuration(result.bestMillis()) + ")"
            );
        }

        Bukkit.broadcastMessage("§ePreparando una nueva ronda...");
        Bukkit.broadcastMessage("");
    }

    private void startCountdownThenGenerate() {
        int seconds = Math.max(0, plugin.getConfig().getInt(CFG_COUNTDOWN, 3));

        if (seconds <= 0) {
            int delay = Math.max(1, plugin.getConfig().getInt(CFG_DELAY, 40));
            Bukkit.getScheduler().runTaskLater(plugin, this::generateNewWorld, delay);
            return;
        }

        String sound = plugin.getConfig().getString(CFG_SOUND, "entity.ender_dragon.growl");

        for (int i = seconds; i >= 1; i--) {
            int remaining = i;
            long delay = (long) (seconds - i) * 20L;

            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    player.sendTitle(
                            "§c§l" + remaining,
                            "§eNueva ronda en...",
                            0,
                            25,
                            5
                    );
                    playSound(player, sound);
                }
            }, delay);
        }

        Bukkit.getScheduler().runTaskLater(
                plugin,
                this::generateNewWorld,
                (long) seconds * 20L
        );
    }

    private void playSound(Player player, String sound) {
        if (sound == null || sound.isBlank()) {
            return;
        }

        player.playSound(player.getLocation(), sound, 1f, 1f);
    }

    private void generateNewWorld() {
        cancelAllLogoutDeaths();

        int newRound = round + 1;

        String previousWorldName = activeWorldName;

        plugin.getLogger().info(
                "Generando mundo para la ronda " + newRound
                        + " (hardcore=" + hardcore + ")."
        );

        long seed;
        String worldName;

        // Nombre único: nunca reutilizamos una carpeta de una ronda anterior.
        // Esto era el fallo original: al reiniciar el servidor la ronda volvía
        // a 1 y "round_2" ya existía, por lo que Paper cargaba el mundo viejo
        // (semilla vieja + construcciones/cambios) en vez de generar uno nuevo.
        do {
            seed = ThreadLocalRandom.current().nextLong();
            worldName = "round_" + newRound + "_" + seed;
        } while (seed == currentSeed
                || Bukkit.getWorld(worldName) != null
                || worldFolderExists(worldName));

        World newWorld;

        try {
            newWorld = createOrLoadWorld(worldName, seed, World.Environment.NORMAL);
        } catch (Exception exception) {
            plugin.getLogger().severe(
                    "No se pudo generar el nuevo mundo: " + exception.getMessage()
            );
            exception.printStackTrace();
            restarting = false;
            Bukkit.broadcastMessage("§cNo se pudo generar la nueva ronda. Se mantiene la actual.");
            return;
        }

        if (newWorld == null) {
            plugin.getLogger().severe("No se pudo crear el mundo '" + worldName + "'.");
            restarting = false;
            Bukkit.broadcastMessage("§cNo se pudo generar la nueva ronda. Se mantiene la actual.");
            return;
        }

        if (newWorld.getSeed() != seed) {
            plugin.getLogger().warning(
                    "El mundo '" + worldName + "' se cargó con una semilla distinta ("
                            + newWorld.getSeed() + " != " + seed
                            + "). Se aborta para no reutilizar un mundo viejo."
            );
            restarting = false;
            Bukkit.broadcastMessage("§cNo se pudo generar la nueva ronda. Se mantiene la actual.");
            return;
        }

        Location spawn = findSpawn(newWorld);

        newWorld.setSpawnLocation(spawn);
        applyHardcore(newWorld);

        plugin.getLogger().info(
                "Mundo de la ronda " + newRound + " creado: " + worldName
                        + " (seed=" + seed + ", hardcore=" + hardcore + ")."
        );

        // El Nether y el End de esta ronda se crean bajo demanda al cruzar un
        // portal (ver ensure*Dimension). Así el reinicio solo genera el
        // overworld y no bloquea el servidor creando tres mundos de golpe.
        activeWorldName = worldName;
        currentSeed = newWorld.getSeed();
        round = newRound;
        roundGeneration++;
        saveState();

        // Arranca el cronómetro de la nueva ronda y suma la ronda a cada uno.
        plugin.getStatsManager().startRound(round, worldName, currentSeed);

        finishRoundTransition(worldName, previousWorldName, new HashSet<>(), 0);
    }

    /**
     * Mueve a todos los jugadores al nuevo mundo. Si alguno sigue muerto
     * (respawn pendiente) se reintenta unos ticks después.
     *
     * Solo se pasan nombres entre ticks; los World/Location se resuelven
     * dentro del método para no quedarnos con objetos de una run vieja.
     */
    private void finishRoundTransition(
            String newWorldName,
            String previousWorldName,
            Set<UUID> processed,
            int attempt
    ) {
        World newWorld = Bukkit.getWorld(newWorldName);

        if (newWorld == null) {
            plugin.getLogger().severe(
                    "El mundo de la nueva ronda '" + newWorldName + "' ya no está cargado."
            );
            restarting = false;
            return;
        }

        boolean pending = false;

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (processed.contains(player.getUniqueId())) {
                continue;
            }

            if (player.isDead()) {
                if (hardcoreRespawns.contains(player.getUniqueId())) {
                    plugin.getLogger().info(
                            "Jugador " + player.getName()
                                    + " pendiente de respawn hardcore; se reintenta en el siguiente tick."
                    );
                    pending = true;
                    continue;
                }

                player.spigot().respawn();
                pending = true;
                continue;
            }

            movePlayerToRound(player);
            processed.add(player.getUniqueId());

            plugin.getLogger().info(
                    "Jugador " + player.getName() + " movido a la ronda " + round
                            + " (" + newWorldName + ", intento " + attempt + ")."
            );
        }

        if (pending && attempt < 20) {
            Bukkit.getScheduler().runTaskLater(
                    plugin,
                    () -> finishRoundTransition(
                            newWorldName,
                            previousWorldName,
                            processed,
                            attempt + 1
                    ),
                    2L
            );
            return;
        }

        // Último intento para los que sigan muertos.
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (processed.contains(player.getUniqueId())) {
                continue;
            }
            if (player.isDead()) {
                player.spigot().respawn();
            }
            movePlayerToRound(player);
            processed.add(player.getUniqueId());

            plugin.getLogger().info(
                    "Jugador " + player.getName() + " movido a la ronda " + round
                            + " (" + newWorldName + ", intento final)."
            );
        }

        Bukkit.broadcastMessage("§a¡Nueva ronda iniciada! §7(Ronda " + round + ")");

        plugin.getLogger().info(
                "Ronda " + round + " iniciada. Mundo: " + newWorldName
                        + " | Seed: " + currentSeed
                        + " | Jugadores movidos: " + processed.size()
        );

        restarting = false;

        scheduleOldWorldCleanup(previousWorldName);
    }

    void movePlayerToRound(Player player) {
        Location spawn = getActiveSpawn();

        if (spawn == null) {
            plugin.getLogger().warning(
                    "No hay spawn activo; no se puede mover a " + player.getName() + "."
            );
            return;
        }

        resetPlayer(player);

        // Un jugador que venía de espectador (muerte hardcore) vuelve limpio.
        player.setGameMode(GameMode.SURVIVAL);
        player.setHealth(Math.min(FULL_HEALTH, player.getMaxHealth()));

        // Limpia cama/ancla de la run anterior y fuerza el spawn de la nueva.
        player.setRespawnLocation(null, true);
        player.teleport(spawn);
        player.setRespawnLocation(spawn, true);

        // La brújula apunta siempre al spawn del overworld de ESTA run.
        player.setCompassTarget(spawn);
        player.setPortalCooldown(0);

        // A partir de aquí este jugador pertenece a la run actual.
        setStoredRunId(player, round);
        hardcoreRespawns.remove(player.getUniqueId());

        schedulePostTransitionCleanup(player);

        player.sendTitle(
                "§a§lRONDA " + round,
                "§e¡Una nueva aventura comienza!",
                10,
                60,
                20
        );
    }

    /**
     * Despierta al jugador y cierra cualquier contenedor abierto. Sin esto,
     * dormir puede bloquear el teleport entre mundos y el cursor de un cofre
     * puede sobrevivir al reset y duplicar el ítem.
     */
    private void wakeAndCloseContainers(Player player) {
        if (player.isSleeping()) {
            plugin.getLogger().info(
                    "Despertando a " + player.getName()
                            + " para moverlo a la nueva ronda (estaba dormido)."
            );
            player.wakeup(false);
        }

        player.closeInventory();
        player.setItemOnCursor(null);
    }

    /**
     * Limpieza defensiva: si una transacción de cofre llega en el mismo tick
     * del cambio de mundo, se descarta un tick después.
     */
    private void schedulePostTransitionCleanup(Player player) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) {
                return;
            }

            player.closeInventory();
            player.setItemOnCursor(null);
            player.getInventory().clear();
            player.getInventory().setItemInOffHand(null);
        });
    }

    /* --------------------------------------------------------------------- */
    /* Reset de jugador                                                      */
    /* --------------------------------------------------------------------- */

    private void resetPlayer(Player player) {
        wakeAndCloseContainers(player);

        player.getInventory().clear();
        player.getInventory().setItemInOffHand(null);
        player.getEnderChest().clear();

        player.setLevel(0);
        player.setExp(0f);
        player.setTotalExperience(0);

        player.resetMaxHealth();
        player.setHealth(Math.min(FULL_HEALTH, player.getMaxHealth()));
        player.setFoodLevel(20);
        player.setSaturation(5f);
        player.setExhaustion(0f);
        player.setAbsorptionAmount(0);
        player.setRemainingAir(player.getMaximumAir());

        player.setFireTicks(0);
        player.setFallDistance(0f);
        player.setVelocity(new Vector(0, 0, 0));

        player.setGameMode(GameMode.SURVIVAL);
        player.setFlying(false);
        player.setAllowFlight(false);
        player.setInvulnerable(false);

        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) {
            player.removePotionEffect(effect.getType());
        }

        resetAdvancements(player);
    }

    /**
     * Los advancements viven en <mundo_principal>/advancements/<uuid>.json.
     * Como el mundo principal no se borra, hay que revocarlos por código.
     */
    private void resetAdvancements(Player player) {
        Iterator<Advancement> iterator = Bukkit.advancementIterator();

        while (iterator.hasNext()) {
            Advancement advancement = iterator.next();
            AdvancementProgress progress = player.getAdvancementProgress(advancement);

            for (String criteria : new ArrayList<>(progress.getAwardedCriteria())) {
                progress.revokeCriteria(criteria);
            }
        }
    }

    /* --------------------------------------------------------------------- */
    /* Mundos                                                                */
    /* --------------------------------------------------------------------- */

    private World createOrLoadWorld(String name, long seed, World.Environment environment) {
        World existing = Bukkit.getWorld(name);
        if (existing != null) {
            applyHardcore(existing);
            return existing;
        }

        WorldCreator creator = new WorldCreator(name)
                .environment(environment)
                .generateStructures(true);

        if (seed != 0L) {
            creator.seed(seed);
        }

        World world = Bukkit.createWorld(creator);

        if (world != null && world.getEnvironment() != environment) {
            plugin.getLogger().warning(
                    "El mundo '" + name + "' se cargó con entorno " + world.getEnvironment()
                            + " en vez de " + environment + "."
            );
        }

        applyHardcore(world);

        return world;
    }

    /**
     * Aplica el flag hardcore configurado al mundo. Se usa tanto en el mundo de
     * la ronda como en sus dimensiones Nether/End.
     */
    private void applyHardcore(World world) {
        if (world == null || world.isHardcore() == hardcore) {
            return;
        }

        world.setHardcore(hardcore);

        plugin.getLogger().info(
                "Hardcore " + (hardcore ? "activado" : "desactivado")
                        + " en el mundo '" + world.getName() + "'."
        );
    }

    /**
     * Crea/carga los tres mundos de una run:
     *   <run>            NORMAL
     *   <run>_nether     NETHER
     *   <run>_the_end    THE_END
     */
    private void ensureRunDimensions(String baseName, long seed) {
        if (baseName == null || baseName.equals(DEFAULT_WORLD)) {
            return;
        }

        String netherName = baseName + NETHER_SUFFIX;
        String endName = baseName + END_SUFFIX;

        World nether = createOrLoadWorld(netherName, seed, World.Environment.NETHER);
        World end = createOrLoadWorld(endName, seed, World.Environment.THE_END);

        if (nether == null) {
            plugin.getLogger().warning("No se pudo crear/cargar el Nether de la run: " + netherName);
        }

        if (end == null) {
            plugin.getLogger().warning("No se pudo crear/cargar el End de la run: " + endName);
        } else {
            prepareEndPlatform(end);
        }

        plugin.getLogger().info(
                "Dimensiones de la run: " + baseName + " [NORMAL]"
                        + " | " + netherName + " ["
                        + (nether == null ? "ERROR" : nether.getEnvironment()) + "]"
                        + " | " + endName + " ["
                        + (end == null ? "ERROR" : end.getEnvironment()) + "]"
        );
    }

    /** Plataforma de llegada al End, igual que la vanilla en 100/49/0. */
    private void prepareEndPlatform(World end) {
        if (end.getBlockAt(END_PLATFORM_X, END_PLATFORM_Y, END_PLATFORM_Z)
                .getType() == Material.OBSIDIAN) {
            return;
        }

        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                end.getBlockAt(END_PLATFORM_X + dx, END_PLATFORM_Y, END_PLATFORM_Z + dz)
                        .setType(Material.OBSIDIAN, false);

                for (int dy = 1; dy <= 3; dy++) {
                    end.getBlockAt(
                            END_PLATFORM_X + dx,
                            END_PLATFORM_Y + dy,
                            END_PLATFORM_Z + dz
                    ).setType(Material.AIR, false);
                }
            }
        }

        end.setSpawnLocation(END_PLATFORM_X, END_PLATFORM_Y + 1, END_PLATFORM_Z);
    }

    public Location getEndArrivalLocation(World end) {
        prepareEndPlatform(end);

        Location location = end.getSpawnLocation().clone();
        location.setYaw(90f);
        location.setPitch(0f);

        return location;
    }

    private Location findSpawn(World world) {
        Location spawn = world.getSpawnLocation().clone();

        int y = world.getHighestBlockYAt(spawn.getBlockX(), spawn.getBlockZ());

        spawn.setY(y + 1);
        spawn.setPitch(0f);
        spawn.setYaw(spawn.getYaw());

        return spawn;
    }

    private boolean worldFolderExists(String name) {
        List<Path> candidates = new ArrayList<>();

        Path container = Bukkit.getWorldContainer().toPath();
        candidates.add(container.resolve(name));
        candidates.add(container.resolve("dimensions").resolve("minecraft").resolve(name));

        World main = Bukkit.getWorld(DEFAULT_WORLD);
        if (main != null) {
            candidates.add(main.getWorldPath()
                    .resolve("dimensions").resolve("minecraft").resolve(name));
        }

        for (Path candidate : candidates) {
            if (Files.exists(candidate)) {
                return true;
            }
        }

        return false;
    }

    private void scheduleOldWorldCleanup(String previousWorldName) {
        if (previousWorldName == null
                || previousWorldName.equals(activeWorldName)
                || previousWorldName.equals(DEFAULT_WORLD)) {
            return;
        }

        boolean delete = plugin.getConfig().getBoolean(CFG_DELETE_OLD, true);

        List<String> oldWorlds = List.of(
                previousWorldName,
                previousWorldName + NETHER_SUFFIX,
                previousWorldName + END_SUFFIX
        );

        Set<String> warned = new HashSet<>();
        long deadline = System.currentTimeMillis() + CLEANUP_TIMEOUT_MILLIS;
        BukkitTask[] timer = new BukkitTask[1];

        // Dar tiempo a que los jugadores terminen de salir del mundo anterior.
        // Si alguno sigue dentro, se reintenta cada segundo hasta vaciarlo.
        timer[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            boolean pending = false;

            for (String oldWorldName : oldWorlds) {
                World oldWorld = Bukkit.getWorld(oldWorldName);

                if (oldWorld == null) {
                    continue;
                }

                if (!oldWorld.getPlayers().isEmpty()) {
                    pending = true;

                    if (warned.add(oldWorldName)) {
                        plugin.getLogger().warning(
                                "El mundo anterior '" + oldWorldName
                                        + "' todavía tiene jugadores; se reintentará."
                        );
                    }

                    continue;
                }

                Path folder = oldWorld.getWorldPath();
                boolean unloaded = Bukkit.unloadWorld(oldWorld, false);

                if (!unloaded) {
                    pending = true;

                    if (warned.add(oldWorldName)) {
                        plugin.getLogger().warning(
                                "No se pudo descargar el mundo anterior '" + oldWorldName
                                        + "'; se reintentará."
                        );
                    }

                    continue;
                }

                if (!delete) {
                    continue;
                }

                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                    try {
                        deleteDirectory(folder);
                        plugin.getLogger().info(
                                "Mundo anterior eliminado: " + folder
                        );
                    } catch (IOException exception) {
                        plugin.getLogger().warning(
                                "No se pudo eliminar el mundo anterior '" + folder
                                        + "': " + exception.getMessage()
                        );
                    }
                });
            }

            if (!pending) {
                cancelTask(timer[0]);
                return;
            }

            if (System.currentTimeMillis() >= deadline) {
                plugin.getLogger().warning(
                        "Se agotó el tiempo de limpieza de los mundos anteriores de '"
                                + previousWorldName + "'. Pendientes: "
                                + describePendingWorlds(oldWorlds)
                );
                cancelTask(timer[0]);
            }
        }, CLEANUP_INITIAL_DELAY_TICKS, CLEANUP_RETRY_PERIOD_TICKS);
    }

    private void cancelTask(BukkitTask task) {
        if (task != null) {
            task.cancel();
        }
    }

    private String describePendingWorlds(List<String> names) {
        List<String> pending = new ArrayList<>();

        for (String name : names) {
            if (Bukkit.getWorld(name) != null) {
                pending.add(name);
            }
        }

        return pending.isEmpty() ? "ninguno" : String.join(", ", pending);
    }

    /**
     * Recorre el directorio de dimensiones y elimina los mundos que no
     * pertenecen a la ronda activa. Recupera huérfanos de cualquier origen,
     * incluidos los que dejó el bug de limpieza anterior.
     */
    private void sweepOrphanWorlds() {
        if (activeWorldName == null || activeWorldName.isBlank()) {
            plugin.getLogger().warning(
                    "Barrido de mundos huérfanos cancelado: active-world está vacío."
            );
            return;
        }

        Set<String> keep = new HashSet<>();
        keep.add(DEFAULT_WORLD);
        keep.add("overworld");
        keep.add("the_nether");
        keep.add("the_end");
        keep.add(activeWorldName);
        keep.add(netherWorldName());
        keep.add(endWorldName());

        World main = Bukkit.getWorld(DEFAULT_WORLD);

        if (main == null && !Bukkit.getWorlds().isEmpty()) {
            main = Bukkit.getWorlds().get(0);
        }

        if (main != null) {
            keep.add(main.getName());

            Path mainPath = main.getWorldPath();

            if (mainPath != null && mainPath.getFileName() != null) {
                keep.add(mainPath.getFileName().toString());
            }
        }

        if (!keep.contains(activeWorldName)) {
            plugin.getLogger().warning(
                    "Barrido de mundos huérfanos cancelado: la ronda activa '"
                            + activeWorldName + "' no está protegida."
            );
            return;
        }

        Set<Path> dimensionDirs = findDimensionDirectories();

        if (dimensionDirs.isEmpty()) {
            plugin.getLogger().warning(
                    "Barrido de mundos huérfanos cancelado: no se encontró ningún "
                            + "directorio dimensions/minecraft."
            );
            return;
        }

        for (Path directory : dimensionDirs) {
            plugin.getLogger().info(
                    "Barrido de mundos huérfanos: escaneando " + directory
            );
        }

        Set<Path> orphans = new LinkedHashSet<>();
        int scanned = 0;

        for (Path directory : dimensionDirs) {
            if (!Files.isDirectory(directory)) {
                plugin.getLogger().warning(
                        "Barrido de mundos huérfanos: no es un directorio válido: " + directory
                );
                continue;
            }

            try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
                for (Path child : stream) {
                    if (!Files.isDirectory(child)) {
                        continue;
                    }

                    scanned++;

                    String name = child.getFileName().toString();

                    if (isProtectedWorld(name, keep)) {
                        continue;
                    }

                    orphans.add(child);
                }
            } catch (IOException exception) {
                plugin.getLogger().warning(
                        "No se pudo revisar el directorio de dimensiones '" + directory
                                + "': " + exception.getMessage()
                );
            }
        }

        plugin.getLogger().info(
                "Barrido de mundos huérfanos: directorios=" + dimensionDirs.size()
                        + ", mundos=" + scanned
                        + ", huérfanos=" + orphans.size() + "."
        );

        if (orphans.isEmpty()) {
            plugin.getLogger().info(
                    "Barrido de mundos huérfanos: no hay nada que eliminar."
            );
            return;
        }

        boolean delete = plugin.getConfig().getBoolean(CFG_DELETE_OLD, true);

        for (Path folder : orphans) {
            String name = folder.getFileName().toString();

            if (isProtectedWorld(name, keep)) {
                plugin.getLogger().warning(
                        "Barrido de mundos huérfanos: se omite '" + name
                                + "' porque pertenece a la ronda activa o al servidor."
                );
                continue;
            }

            World world = Bukkit.getWorld(name);

            if (world != null) {
                if (!world.getPlayers().isEmpty()) {
                    plugin.getLogger().warning(
                            "El mundo huérfano '" + name
                                    + "' todavía tiene jugadores; no se elimina al arrancar."
                    );
                    continue;
                }

                if (!Bukkit.unloadWorld(world, false)) {
                    plugin.getLogger().warning(
                            "No se pudo descargar el mundo huérfano '" + name + "'."
                    );
                    continue;
                }
            }

            if (!delete) {
                plugin.getLogger().info(
                        "Mundo huérfano detectado (no se elimina por delete-old-worlds=false): "
                                + folder
                );
                continue;
            }

            plugin.getLogger().info(
                    "Barrido de arranque: eliminando mundo huérfano '" + name + "'."
            );

            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    deleteDirectory(folder);
                    plugin.getLogger().info(
                            "Mundo huérfano eliminado: " + folder
                    );
                } catch (IOException exception) {
                    plugin.getLogger().warning(
                            "No se pudo eliminar el mundo huérfano '" + folder
                                    + "': " + exception.getMessage()
                    );
                }
            });
        }
    }

    private Set<Path> findDimensionDirectories() {
        Set<Path> directories = new LinkedHashSet<>();
        Path container = Bukkit.getWorldContainer()
                .toPath()
                .toAbsolutePath()
                .normalize();

        Path preferred = container
                .resolve(DEFAULT_WORLD)
                .resolve("dimensions")
                .resolve("minecraft")
                .toAbsolutePath()
                .normalize();

        if (Files.isDirectory(preferred)) {
            directories.add(preferred);
            return directories;
        }

        plugin.getLogger().warning(
                "No existe el directorio de dimensiones '" + preferred
                        + "'; se buscarán carpetas dimensions/minecraft bajo "
                        + container + "."
        );

        try (DirectoryStream<Path> levels = Files.newDirectoryStream(container)) {
            for (Path level : levels) {
                if (!Files.isDirectory(level)) {
                    continue;
                }

                Path candidate = level
                        .resolve("dimensions")
                        .resolve("minecraft")
                        .toAbsolutePath()
                        .normalize();

                if (Files.isDirectory(candidate)) {
                    directories.add(candidate);
                }
            }
        } catch (IOException exception) {
            plugin.getLogger().warning(
                    "No se pudo buscar dimensions/minecraft bajo '" + container
                            + "': " + exception.getMessage()
            );
        }

        return directories;
    }

    private boolean isProtectedWorld(String name, Set<String> keep) {
        return keep.contains(name)
                || name.equals(activeWorldName)
                || name.equals(DEFAULT_WORLD)
                || name.equals("overworld")
                || name.equals("the_nether")
                || name.equals("the_end")
                || name.equals(netherWorldName())
                || name.equals(endWorldName());
    }

    private void deleteDirectory(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }

        // walkFileTree borra sobre la marcha (sin bufferizar todas las rutas,
        // que con mundos grandes puede suponer mucha memoria).
        Files.walkFileTree(path, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes)
                    throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException exception)
                    throws IOException {
                Files.deleteIfExists(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /* --------------------------------------------------------------------- */
    /* Persistencia / consultas                                              */
    /* --------------------------------------------------------------------- */

    public void saveState() {
        plugin.getConfig().set(CFG_ROUND, round);
        plugin.getConfig().set(CFG_WORLD, activeWorldName);
        plugin.getConfig().set(CFG_SEED, currentSeed);
        plugin.getConfig().set(CFG_HARDCORE, hardcore);
        plugin.saveConfig();
    }

    /**
     * /run reset deja el contador en 0 para que el siguiente mundo sea la
     * ronda 1 y lo persiste.
     */
    public int resetRunCounter() {
        int previous = round;

        round = 0;
        saveState();

        // Los jugadores conectados siguen en la misma run; solo actualizamos
        // su run ID para que al reconectar no se les trate como run vieja.
        for (Player player : Bukkit.getOnlinePlayers()) {
            setStoredRunId(player, 0);
        }

        return previous;
    }

    /* --------------------------------------------------------------------- */
    /* Entrada / respawn / brújula                                           */
    /* --------------------------------------------------------------------- */

    public void handleJoin(Player player) {
        if (player.isOnline()) {
            cancelLogoutDeath(player.getUniqueId(), true);
        }

        World active = getActiveWorld();

        if (active == null) {
            return;
        }

        Location spawn = active.getSpawnLocation();

        boolean hasRunId = player.getPersistentDataContainer()
                .has(runIdKey, PersistentDataType.INTEGER);

        int storedRunId = hasRunId
                ? player.getPersistentDataContainer()
                        .getOrDefault(runIdKey, PersistentDataType.INTEGER, 0)
                : 0;

        boolean sameRunWorld = isRunWorld(player.getWorld().getName());

        // Tras /run reset el contador vale 0: no reseteamos a quien sigue en
        // el mundo activo, solo le ponemos el ID al día.
        if (round == 0 && sameRunWorld) {
            setStoredRunId(player, 0);
            player.setCompassTarget(spawn);
            return;
        }

        // Si está en un mundo de esta run y ya tiene el ID actual, se respeta
        // su ubicación (esto incluye estar desconectado en Nether o End).
        // Si no tenía ID (migración desde la versión anterior) también se
        // respeta su posición actual.
        if (sameRunWorld && (!hasRunId || storedRunId == round)) {
            if (!hasRunId) {
                setStoredRunId(player, round);
            }
            player.setCompassTarget(spawn);
            return;
        }

        // Run vieja, mundo borrado o jugador nuevo: reset completo.
        if (player.isDead()) {
            player.spigot().respawn();
            Bukkit.getScheduler().runTask(plugin, () -> sendToRunSpawn(player, true));
            return;
        }

        sendToRunSpawn(player, true);
    }

    private void sendToRunSpawn(Player player, boolean reset) {
        Location spawn = getActiveSpawn();

        if (spawn == null) {
            return;
        }

        if (reset) {
            resetPlayer(player);
        }

        player.setRespawnLocation(null, true);
        player.teleport(spawn);
        player.setRespawnLocation(spawn, true);
        player.setCompassTarget(spawn);
        player.setPortalCooldown(0);
        setStoredRunId(player, round);
    }

    public void handleChangedWorld(Player player) {
        if (isRunWorld(player.getWorld().getName())) {
            updateCompass(player);
        }
    }

    public void updateCompass(Player player) {
        Location spawn = getActiveSpawn();

        if (spawn != null) {
            player.setCompassTarget(spawn);
        }
    }

    private void setStoredRunId(Player player, int runId) {
        player.getPersistentDataContainer().set(runIdKey, PersistentDataType.INTEGER, runId);
    }

    /* --------------------------------------------------------------------- */
    /* Portales                                                              */
    /* --------------------------------------------------------------------- */

    /**
     * Devuelve el mundo destino del portal del Nether, o null si el portal no
     * pertenece a la run activa.
     */
    public String resolveNetherTarget(String sourceWorldName) {
        if (DEFAULT_WORLD.equals(activeWorldName)) {
            return null;
        }

        if (sourceWorldName.equals(activeWorldName)) {
            return ensureNetherDimension();
        }

        if (sourceWorldName.equals(netherWorldName())) {
            return activeWorldName;
        }

        return null;
    }

    /** Equivalente para el portal del End. */
    public String resolveEndTarget(String sourceWorldName) {
        if (DEFAULT_WORLD.equals(activeWorldName)) {
            return null;
        }

        if (sourceWorldName.equals(activeWorldName)) {
            return ensureEndDimension();
        }

        if (sourceWorldName.equals(endWorldName())) {
            return activeWorldName;
        }

        return null;
    }

    /** Crea (si hace falta) el Nether de la ronda activa. */
    private String ensureNetherDimension() {
        String name = netherWorldName();
        World nether = Bukkit.getWorld(name);

        if (nether == null) {
            nether = createOrLoadWorld(name, currentSeed, World.Environment.NETHER);
        }

        applyHardcore(nether);

        return name;
    }

    /** Crea (si hace falta) el End de la ronda activa y su plataforma. */
    private String ensureEndDimension() {
        String name = endWorldName();
        World end = Bukkit.getWorld(name);

        if (end == null) {
            end = createOrLoadWorld(name, currentSeed, World.Environment.THE_END);
        }

        if (end != null) {
            applyHardcore(end);
            prepareEndPlatform(end);
        }

        return name;
    }

    public boolean isRunWorld(String worldName) {
        if (worldName == null) {
            return false;
        }

        if (DEFAULT_WORLD.equals(activeWorldName)) {
            return worldName.equals(DEFAULT_WORLD)
                    || worldName.equals("the_nether")
                    || worldName.equals("the_end");
        }

        return worldName.equals(activeWorldName)
                || worldName.equals(netherWorldName())
                || worldName.equals(endWorldName());
    }

    public String netherWorldName() {
        return DEFAULT_WORLD.equals(activeWorldName)
                ? "the_nether"
                : activeWorldName + NETHER_SUFFIX;
    }

    public String endWorldName() {
        return DEFAULT_WORLD.equals(activeWorldName)
                ? "the_end"
                : activeWorldName + END_SUFFIX;
    }

    /* --------------------------------------------------------------------- */
    /* Consultas                                                             */
    /* --------------------------------------------------------------------- */

    public boolean isRestarting() {
        return restarting;
    }

    public boolean isHardcore() {
        return hardcore;
    }

    /** Indica si el mundo indicado (o el modo configurado) es hardcore. */
    public boolean isHardcoreWorld(World world) {
        return hardcore || (world != null && world.isHardcore());
    }

    /**
     * Registra un jugador que el listener va a respawnear por una muerte
     * hardcore, para que finishRoundTransition no compita con ese respawn.
     */
    public void markHardcoreRespawn(UUID playerId) {
        if (playerId != null) {
            hardcoreRespawns.add(playerId);
        }
    }

    public World getActiveWorld() {
        return Bukkit.getWorld(activeWorldName);
    }

    public Location getActiveSpawn() {
        World world = getActiveWorld();
        return world == null ? null : world.getSpawnLocation();
    }

    public int getRound() {
        return round;
    }

    public long getCurrentSeed() {
        return currentSeed;
    }

    public String getActiveWorldName() {
        return activeWorldName;
    }

    /**
     * Inicia una nueva ronda manualmente. Usa el mismo proceso que una muerte
     * (anuncio + cuenta atrás + mundo nuevo), sin registrar víctima. No
     * reinicia el servidor: solo la ronda.
     */
    public void forceNewRound() {
        if (restarting) {
            return;
        }

        restarting = true;
        cancelAllLogoutDeaths();

        Bukkit.broadcastMessage("");
        Bukkit.broadcastMessage("§c§lREINICIANDO RONDA");
        Bukkit.broadcastMessage("§ePreparando una nueva ronda...");
        Bukkit.broadcastMessage("");

        // Sacar a los muertos de la pantalla de muerte lo antes posible.
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player.isDead()) {
                    player.spigot().respawn();
                }
            }
        });

        startCountdownThenGenerate();
    }
}
