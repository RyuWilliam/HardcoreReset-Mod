
package com.ryuwilliam.hardcorereset.listener;

import com.ryuwilliam.hardcorereset.HardcoreReset;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;

public class PlayerDeathListener implements Listener {

    private final HardcoreReset plugin;

    public PlayerDeathListener(HardcoreReset plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {

        if (plugin.getGameManager().isRestarting()) {
            // Ya se está preparando la siguiente ronda: no encadenar otra.
            event.setDeathMessage(null);
            return;
        }

        String playerName = event.getEntity().getName();

        event.setDeathMessage(null);

        plugin.getServer().broadcastMessage(
                "§c" + playerName + " ha muerto."
        );

        plugin.getGameManager().restartRound();
    }
}
