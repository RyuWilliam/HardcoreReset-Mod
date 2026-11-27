package com.ryuwilliam.hardcorereset;

import com.ryuwilliam.hardcorereset.listener.PlayerDeathListener;
import com.ryuwilliam.hardcorereset.listener.PlayerJoinListener;
import com.ryuwilliam.hardcorereset.listener.PlayerPortalListener;
import com.ryuwilliam.hardcorereset.listener.PlayerRunListener;
import com.ryuwilliam.hardcorereset.manager.GameManager;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Collections;
import java.util.List;

public final class HardcoreReset extends JavaPlugin {

    private GameManager gameManager;

    @Override
    public void onEnable() {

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
                new PlayerRunListener(this),
                this
        );

        getServer().getPluginManager().registerEvents(
                new PlayerPortalListener(this),
                this
        );

        getLogger().info(
                "HardcoreReset habilitado correctamente."
        );
    }

    @Override
    public void onDisable() {
        if (gameManager != null) {
            gameManager.saveState();
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("run")) {
            return handleRunCommand(sender, args);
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
            int previous = gameManager.resetRunCounter();
            sender.sendMessage(
                    "§aContador de runs reiniciado a §f0§a. §7(antes: " + previous + ")"
            );
            return true;
        }

        sender.sendMessage("§eUso: §f/run reset");
        return true;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender,
            Command command,
            String alias,
            String[] args
    ) {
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
}
