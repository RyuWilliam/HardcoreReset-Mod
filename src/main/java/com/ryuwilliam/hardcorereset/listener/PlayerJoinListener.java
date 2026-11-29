package com.ryuwilliam.hardcorereset.listener;

import com.ryuwilliam.hardcorereset.HardcoreReset;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Asegura que, si alguien entra al servidor a mitad de ronda, aparezca en el
 * mundo de la ronda activa y no en un mundo viejo.
 */
public class PlayerJoinListener implements Listener {

    private final HardcoreReset plugin;

    public PlayerJoinListener(HardcoreReset plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        if (plugin.getConfig().getBoolean("show-deaths-in-join", true)) {
            String base = event.getJoinMessage();
            int deaths = plugin.getStatsManager().getDeaths(player.getUniqueId());

            event.setJoinMessage(
                    (base == null ? "" : base) + " §7(" + deaths + " muertes)"
            );
        }

        // Un tick después, cuando el jugador ya está completamente dentro.
        Bukkit.getScheduler().runTask(
                plugin,
                () -> {
                    plugin.getGameManager().handleJoin(player);
                    plugin.getStatsManager().updateTabList(player);
                }
        );
    }
}
