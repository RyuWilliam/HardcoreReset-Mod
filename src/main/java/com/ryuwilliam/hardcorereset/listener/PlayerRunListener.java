package com.ryuwilliam.hardcorereset.listener;

import com.ryuwilliam.hardcorereset.HardcoreReset;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/**
 * Mantiene la brújula apuntando al spawn del overworld de la run actual y
 * fuerza que los respawns ocurran en ese mismo mundo.
 */
public class PlayerRunListener implements Listener {

    private final HardcoreReset plugin;

    public PlayerRunListener(HardcoreReset plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Location spawn = plugin.getGameManager().getActiveSpawn();

        if (spawn == null) {
            return;
        }

        event.setRespawnLocation(spawn);

        // Al respawnear, la Location que usa la brújula puede haber quedado
        // apuntando al mundo viejo; se refresca un tick después.
        Bukkit.getScheduler().runTask(
                plugin,
                () -> plugin.getGameManager().updateCompass(event.getPlayer())
        );
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        // Cubre portales, teletransportes y cambios de dimensión.
        plugin.getGameManager().handleChangedWorld(event.getPlayer());
    }
}
