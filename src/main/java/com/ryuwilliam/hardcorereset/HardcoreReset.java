package com.ryuwilliam.hardcorereset;

import com.ryuwilliam.hardcorereset.listener.PlayerDeathListener;
import com.ryuwilliam.hardcorereset.listener.PlayerJoinListener;
import com.ryuwilliam.hardcorereset.listener.PlayerPortalListener;
import com.ryuwilliam.hardcorereset.listener.PlayerQuitListener;
import com.ryuwilliam.hardcorereset.listener.PlayerRunListener;
import com.ryuwilliam.hardcorereset.manager.GameManager;
import com.ryuwilliam.hardcorereset.manager.StatsManager;
import com.ryuwilliam.hardcorereset.model.DeathRecord;
import com.ryuwilliam.hardcorereset.model.PlayerStats;
import com.ryuwilliam.hardcorereset.model.RoundRecord;

import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.Configuration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class HardcoreReset extends JavaPlugin {

    private GameManager gameManager;
    private StatsManager statsManager;

    @Override
    public void onEnable() {

        saveDefaultConfig();
        applyConfigDefaults();

        statsManager = new StatsManager(this);
        statsManager.load();

        gameManager = new GameManager(this);
        gameManager.initialize();

        getServer().getPluginManager().registerEvents(
                new PlayerDeathListener(this),
                this
        );

        getServer().getPluginManager().registerEvents(
                new PlayerJoinListener(this),
                this
        );

        getServer().getPluginManager().registerEvents(
                new PlayerQuitListener(this),
                this
        );

        getServer().getPluginManager().registerEvents(
                new PlayerRunListener(this),
                this
        );

        getServer().getPluginManager().registerEvents(
                new PlayerPortalListener(this),
                this
        );

        statsManager.updateTabListAll();

        getLogger().info(
                "HardcoreReset habilitado correctamente."
        );
    }

    @Override
    public void onDisable() {
        if (gameManager != null) {
            gameManager.cancelAllLogoutDeaths();
            gameManager.saveState();
        }

        if (statsManager != null) {
            statsManager.save();
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("run")) {
            return handleRunCommand(sender, args);
        }

        if (command.getName().equalsIgnoreCase("deaths")) {
            return handleMuertesCommand(sender, args);
        }

        if (command.getName().equalsIgnoreCase("stats")) {
            return handleStatsCommand(sender, args);
        }

        if (command.getName().equalsIgnoreCase("round")) {
            return handleRondaCommand(sender);
        }

        if (command.getName().equalsIgnoreCase("rounds")) {
            return handleRondasCommand(sender);
        }

        if (command.getName().equalsIgnoreCase("disconnect")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("§eEste comando solo lo puede usar un jugador.");
                return true;
            }

            if (args.length > 0 && args[0].equalsIgnoreCase("cancel")) {
                gameManager.cancelLegalDisconnectRequest(player);
                return true;
            }

            gameManager.requestLegalDisconnect(player);
            return true;
        }

        if (command.getName().equalsIgnoreCase("disconnectadmin")) {
            if (!sender.hasPermission("hardcorereset.admin")) {
                sender.sendMessage("§cNo tienes permiso para usar este comando.");
                return true;
            }

            if (args.length != 1) {
                sender.sendMessage("§eUso: §f/disconnectadmin <jugador|all>");
                return true;
            }

            if (args[0].equalsIgnoreCase("all")) {
                int canceled = gameManager.cancelAllLogoutCounters();
                sender.sendMessage(
                        "§aContadores de desconexión cancelados: §f" + canceled
                );
                return true;
            }

            Player online = getServer().getPlayerExact(args[0]);
            UUID playerId;
            String playerName;

            if (online != null) {
                playerId = online.getUniqueId();
                playerName = online.getName();
            } else {
                OfflinePlayer offline = getServer().getOfflinePlayer(args[0]);

                if (!offline.hasPlayedBefore() && !offline.isOnline()) {
                    sender.sendMessage(
                            "§cNo se encontró el jugador '" + args[0] + "'."
                    );
                    return true;
                }

                playerId = offline.getUniqueId();
                playerName = offline.getName() == null ? args[0] : offline.getName();
            }

            boolean canceled = gameManager.cancelLogoutCounter(playerId);

            if (!canceled) {
                sender.sendMessage(
                        "§eNo hay contadores de desconexión activos para "
                                + playerName + "."
                );
                return true;
            }

            sender.sendMessage(
                    "§aContadores de desconexión cancelados para " + playerName + "."
            );

            if (online != null) {
                online.sendMessage(
                        "§eUn administrador ha cancelado tu contador de desconexión."
                );
            }

            return true;
        }

        if (!command.getName().equalsIgnoreCase("hcr")) {
            return false;
        }

        if (!sender.hasPermission("hardcorereset.admin")) {
            sender.sendMessage("§cNo tienes permiso para usar este comando.");
            return true;
        }

        if (args.length == 0 || args[0].equalsIgnoreCase("info")) {
            sender.sendMessage("§eRonda actual: §f" + gameManager.getRound());
            sender.sendMessage("§eMundo activo: §f" + gameManager.getActiveWorldName());
            sender.sendMessage("§eNether: §f" + gameManager.netherWorldName());
            sender.sendMessage("§eEnd: §f" + gameManager.endWorldName());
            sender.sendMessage("§eSeed: §f" + gameManager.getCurrentSeed());
            return true;
        }

        if (args[0].equalsIgnoreCase("start") || args[0].equalsIgnoreCase("new")) {
            if (gameManager.isRestarting()) {
                sender.sendMessage("§cYa se está preparando una nueva ronda.");
                return true;
            }
            sender.sendMessage("§aForzando el inicio de una nueva ronda...");
            gameManager.forceNewRound();
            return true;
        }

        sender.sendMessage("§eUso: §f/hcr [info|start]");
        return true;
    }

    private boolean handleRunCommand(CommandSender sender, String[] args) {
        if (!sender.hasPermission("runs.admin")) {
            sender.sendMessage("§cNo tienes permiso para usar este comando.");
            return true;
        }

        if (args.length == 1 && args[0].equalsIgnoreCase("reset")) {
            if (gameManager.isRestarting()) {
                sender.sendMessage("§cYa se está preparando una nueva ronda.");
                return true;
            }

            int clearedDeaths = statsManager.clearDeaths();
            statsManager.updateTabListAll();

            sender.sendMessage(
                    "§aEstadísticas y contadores limpiados. §7(jugadores afectados: " + clearedDeaths + ")"
            );
            sender.sendMessage("§aForzando una nueva ronda desde la §f1§a...");

            gameManager.resetRunCounter();
            gameManager.forceNewRound();

            return true;
        }

        sender.sendMessage("§eUso: §f/run reset");
        return true;
    }

    private boolean handleMuertesCommand(CommandSender sender, String[] args) {
        if (args.length == 0) {
            if (sender instanceof Player player) {
                sender.sendMessage(
                        "§eTus muertes: §f" + statsManager.getDeaths(player.getUniqueId())
                );
            } else {
                showDeathTop(sender);
            }

            return true;
        }

        if (args[0].equalsIgnoreCase("top")) {
            showDeathTop(sender);
            return true;
        }

        UUID id = statsManager.findIdByName(args[0]);

        if (id == null) {
            sender.sendMessage("§cNo hay muertes registradas para '" + args[0] + "'.");
            return true;
        }

        sender.sendMessage(
                "§eMuertes de §f" + statsManager.getName(id) + "§e: §f"
                        + statsManager.getDeaths(id)
        );
        return true;
    }

    private void showDeathTop(CommandSender sender) {
        List<Map.Entry<UUID, Integer>> top = statsManager.getTop(10);

        if (top.isEmpty()) {
            sender.sendMessage("§eTodavía no hay muertes registradas.");
            return;
        }

        sender.sendMessage("§e§lTop de muertes:");

        int position = 1;

        for (Map.Entry<UUID, Integer> entry : top) {
            sender.sendMessage(
                    "§7" + position + ". §f" + statsManager.getName(entry.getKey())
                            + " §7- §f" + entry.getValue()
            );
            position++;
        }
    }

    private boolean handleStatsCommand(CommandSender sender, String[] args) {
        UUID id;

        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("§eUso: §f/stats <jugador>");
                return true;
            }

            id = player.getUniqueId();
        } else {
            id = statsManager.findIdByName(args[0]);

            if (id == null) {
                sender.sendMessage("§cNo hay datos de '" + args[0] + "'.");
                return true;
            }
        }

        PlayerStats stats = statsManager.getStats(id);

        if (stats == null) {
            sender.sendMessage("§eTodavía no hay estadísticas de ese jugador.");
            return true;
        }

        sender.sendMessage("§e§lEstadísticas de §f" + stats.getName());
        sender.sendMessage(
                "§eMuertes: §f" + stats.getDeaths()
                        + " §7| §eRondas jugadas: §f" + stats.getRoundsPlayed()
        );
        sender.sendMessage(
                "§eRacha actual: §f" + stats.getStreak()
                        + " §7(mejor: §f" + stats.getBestStreak() + "§7)"
        );

        if (!stats.getCauses().isEmpty()) {
            List<Map.Entry<String, Integer>> causes = new ArrayList<>(stats.getCauses().entrySet());
            causes.sort(Map.Entry.<String, Integer>comparingByValue().reversed());

            StringBuilder builder = new StringBuilder();
            int shown = 0;

            for (Map.Entry<String, Integer> cause : causes) {
                if (shown++ >= 3) {
                    break;
                }

                if (builder.length() > 0) {
                    builder.append(", ");
                }

                builder.append(cause.getKey().toLowerCase().replace('_', ' '))
                        .append(" ")
                        .append(cause.getValue());
            }

            sender.sendMessage("§eCausas: §f" + builder);
        }

        if (!stats.getHistory().isEmpty()) {
            DeathRecord last = stats.getHistory().get(stats.getHistory().size() - 1);
            sender.sendMessage(
                    "§eÚltima muerte: §f" + last.causeLabel()
                            + " §7en §f" + last.dimension()
                            + " §7(" + last.x() + ", " + last.y() + ", " + last.z() + ")"
            );
        }

        return true;
    }

    private boolean handleRondaCommand(CommandSender sender) {
        int alive = 0;

        for (Player player : getServer().getOnlinePlayers()) {
            if (!player.isDead()) {
                alive++;
            }
        }

        sender.sendMessage("§e§lRonda actual: §f" + gameManager.getRound());
        sender.sendMessage("§eSeed: §f" + gameManager.getCurrentSeed());
        sender.sendMessage(
                "§eDuración: §f" + StatsManager.formatDuration(statsManager.getCurrentDurationMillis())
        );
        sender.sendMessage(
                "§eJugadores en línea: §f" + getServer().getOnlinePlayers().size()
                        + " §7(vivos: §f" + alive + "§7)"
        );

        RoundRecord best = statsManager.getBestRound();

        if (best != null) {
            sender.sendMessage(
                    "§eRécord de ronda: §f" + StatsManager.formatDuration(best.durationMillis())
                            + " §7(Ronda " + best.round() + ")"
            );
        }

        return true;
    }

    private boolean handleRondasCommand(CommandSender sender) {
        List<RoundRecord> recent = statsManager.getRecentRounds(10);

        if (recent.isEmpty()) {
            sender.sendMessage("§eTodavía no hay rondas terminadas.");
            return true;
        }

        sender.sendMessage("§e§lHistorial de rondas §7(últimas " + recent.size() + ")");

        RoundRecord best = statsManager.getBestRound();

        if (best != null) {
            sender.sendMessage(
                    "§eRécord: §f" + StatsManager.formatDuration(best.durationMillis())
                            + " §7(Ronda " + best.round() + ")"
            );
        }

        int position = 1;

        for (int i = recent.size() - 1; i >= 0; i--) {
            RoundRecord record = recent.get(i);
            sender.sendMessage(
                    "§7" + position + ". §eRonda " + record.round() + " §7- §f"
                            + StatsManager.formatDuration(record.durationMillis())
                            + " §7- seed §f" + record.seed()
                            + " §7- §f" + record.victimName()
                            + " §7(" + record.causeLabel() + ")"
            );
            position++;
        }

        return true;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender,
            Command command,
            String alias,
            String[] args
    ) {
        if (command.getName().equalsIgnoreCase("deaths")) {
            if (args.length == 1 && "top".startsWith(args[0].toLowerCase())) {
                return List.of("top");
            }

            return Collections.emptyList();
        }

        if (command.getName().equalsIgnoreCase("disconnectadmin")) {
            if (!sender.hasPermission("hardcorereset.admin")) {
                return Collections.emptyList();
            }

            if (args.length == 1) {
                List<String> names = new ArrayList<>();
                names.add("all");

                for (Player player : getServer().getOnlinePlayers()) {
                    names.add(player.getName());
                }

                names.removeIf(
                        name -> !name.toLowerCase().startsWith(args[0].toLowerCase())
                );
                return names;
            }

            return Collections.emptyList();
        }

        if (!command.getName().equalsIgnoreCase("run")) {
            return Collections.emptyList();
        }

        if (!sender.hasPermission("runs.admin")) {
            return Collections.emptyList();
        }

        if (args.length == 1 && "reset".startsWith(args[0].toLowerCase())) {
            return List.of("reset");
        }

        return Collections.emptyList();
    }

    public GameManager getGameManager() {
        return gameManager;
    }

    public StatsManager getStatsManager() {
        return statsManager;
    }

    /**
     * Añade al config.yml las claves nuevas que falten sin sobrescribir las
     * que el servidor ya tenga configuradas.
     */
    private void applyConfigDefaults() {
        Configuration config = getConfig();
        boolean changed = false;

        changed |= ensure(config, "restart-delay-ticks", 40);
        changed |= ensure(config, "delete-old-worlds", true);
        changed |= ensure(config, "countdown-seconds", 3);
        changed |= ensure(config, "hardcore", false);
        changed |= ensure(config, "death-sound", "entity.ender_dragon.growl");
        changed |= ensure(config, "show-deaths-in-join", true);
        changed |= ensure(config, "death-history-size", 10);
        changed |= ensure(config, "round-history-size", 50);
        changed |= ensure(config, "logout-death-seconds", 120);

        if (changed) {
            saveConfig();
        }
    }

    private static boolean ensure(Configuration config, String key, Object defaultValue) {
        if (config.contains(key)) {
            return false;
        }

        config.set(key, defaultValue);
        return true;
    }
}
