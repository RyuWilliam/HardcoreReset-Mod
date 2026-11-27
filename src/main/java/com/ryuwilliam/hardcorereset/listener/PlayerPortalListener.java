package com.ryuwilliam.hardcorereset.listener;

import com.ryuwilliam.hardcorereset.HardcoreReset;
import com.ryuwilliam.hardcorereset.manager.GameManager;
import io.papermc.paper.event.entity.EntityPortalReadyEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.PortalType;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Redirige los portales de la run a sus propios mundos de Nether/End.
 *
 * En Paper 26.3 los portales vanilla eligen siempre the_nether/the_end del
 * nivel principal. EntityPortalReadyEvent permite cambiar el mundo destino
 * antes de que se calcule la escala 8:1 y se busque/crea el portal.
 */
public class PlayerPortalListener implements Listener {

    private final HardcoreReset plugin;

    public PlayerPortalListener(HardcoreReset plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPortalReady(EntityPortalReadyEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }

        if (event.getPortalType() != PortalType.NETHER) {
            return;
        }

        GameManager manager = plugin.getGameManager();
        String targetName = manager.resolveNetherTarget(
                event.getEntity().getWorld().getName()
        );

        if (targetName == null) {
            return;
        }

        World target = Bukkit.getWorld(targetName);

        if (target != null) {
            event.setTargetWorld(target);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPlayerPortal(PlayerPortalEvent event) {
        GameManager manager = plugin.getGameManager();
        String sourceName = event.getFrom().getWorld().getName();

        if (event.getCause() == PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) {
            // Refuerzo: si por lo que sea el destino no quedó en el mundo de
            // la run, lo corregimos sin tocar las coordenadas (ya escaladas).
            String targetName = manager.resolveNetherTarget(sourceName);

            if (targetName == null) {
                return;
            }

            World target = Bukkit.getWorld(targetName);
            Location to = event.getTo();

            if (target == null || to == null) {
                return;
            }

            if (!to.getWorld().equals(target)) {
                event.setTo(new Location(
                        target,
                        to.getX(),
                        to.getY(),
                        to.getZ(),
                        to.getYaw(),
                        to.getPitch()
                ));
            }

            event.setCanCreatePortal(true);
            return;
        }

        if (event.getCause() == PlayerTeleportEvent.TeleportCause.END_PORTAL) {
            String targetName = manager.resolveEndTarget(sourceName);

            if (targetName == null) {
                return;
            }

            World target = Bukkit.getWorld(targetName);

            if (target == null) {
                return;
            }

            if (targetName.equals(manager.getActiveWorldName())) {
                // Salida del End: spawn del overworld de la run.
                event.setTo(target.getSpawnLocation());
            } else {
                // Entrada al End: plataforma de obsidiana de esta run.
                event.setTo(manager.getEndArrivalLocation(target));
            }
        }
    }
}
