package com.ryuwilliam.hardcorereset;

import com.ryuwilliam.hardcorereset.listener.PlayerDeathListener;
import com.ryuwilliam.hardcorereset.listener.PlayerJoinListener;
import com.ryuwilliam.hardcorereset.listener.PlayerPortalListener;
import com.ryuwilliam.hardcorereset.listener.PlayerRunListener;
import com.ryuwilliam.hardcorereset.manager.GameManager;
import com.ryuwilliam.hardcorereset.manager.StatsManager;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class HardcoreReset extends JavaPlugin {

    private GameManager gameManager;
    private StatsManager statsManager;

    @Override
    public void onEnable() {

        gameManager = new GameManager(this);
        gameManager.initialize();

        statsManager = new StatsManager(this);
        statsManager.load();

        getServer().getPluginManager().registerEvents(
                new PlayerDeathListener(this),
                this
        );

        getServer().getPluginManager().registerEvents(
                new PlayerJoinListener(this),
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

        if (command.getName().equalsIgnoreCase("muertes")) {
            return handleMuertesCommand(sender, args);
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
                    "§aContador de muertes limpiado. §7(jugadores afectados: " + clearedDeaths + ")"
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

    @Override
    public List<String> onTabComplete(
            CommandSender sender,
            Command command,
            String alias,
            String[] args
    ) {
        if (command.getName().equalsIgnoreCase("muertes")) {
            if (args.length == 1 && "top".startsWith(args[0].toLowerCase())) {
                return List.of("top");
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
}
