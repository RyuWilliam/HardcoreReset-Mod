package com.ryuwilliam.hardcorereset.listener;

import com.ryuwilliam.hardcorereset.HardcoreReset;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Si un jugador se desconecta durante la ronda, el GameManager le da un
 * margen para volver; si no vuelve, la desconexión cuenta como muerte.
 */
public class PlayerQuitListener implements Listener {

    private final HardcoreReset plugin;

    public PlayerQuitListener(HardcoreReset plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        plugin.getGameManager().handleQuit(event.getPlayer(), event.getReason());
    }
}
