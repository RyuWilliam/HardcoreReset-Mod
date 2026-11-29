package com.ryuwilliam.hardcorereset.listener;

import com.ryuwilliam.hardcorereset.HardcoreReset;
import com.ryuwilliam.hardcorereset.model.DeathInfo;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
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

        Player player = event.getEntity();
        event.setDeathMessage(null);

        Location location = player.getLocation();
        EntityDamageEvent last = player.getLastDamageCause();

        DeathInfo info = new DeathInfo(
                player.getUniqueId(),
                player.getName(),
                last == null ? "UNKNOWN" : last.getCause().name(),
                describeCause(player),
                player.getKiller() == null ? null : player.getKiller().getName(),
                dimensionLabel(player.getWorld()),
                location.getBlockX(),
                location.getBlockY(),
                location.getBlockZ(),
                System.currentTimeMillis()
        );

        plugin.getGameManager().restartRound(info);
    }

    private String describeCause(Player player) {
        EntityDamageEvent last = player.getLastDamageCause();

        if (last == null) {
            return "causa desconocida";
        }

        Player killer = player.getKiller();

        if (killer != null) {
            return last.getCause() == DamageCause.PROJECTILE
                    ? "disparado por " + killer.getName()
                    : "asesinado por " + killer.getName();
        }

        if (last instanceof EntityDamageByEntityEvent byEntity) {
            Entity damager = byEntity.getDamager();

            String attacker = damager instanceof Projectile projectile
                    && projectile.getShooter() instanceof Entity shooter
                    ? describeEntity(shooter)
                    : describeEntity(damager);

            switch (last.getCause()) {
                case PROJECTILE:
                    return "disparado por " + attacker;
                case ENTITY_EXPLOSION:
                    return "explotado por " + attacker;
                case ENTITY_ATTACK:
                case ENTITY_SWEEP_ATTACK:
                    return "atacado por " + attacker;
                default:
                    return "muerto por " + attacker;
            }
        }

        return describeCause(last.getCause());
    }

    private String describeCause(DamageCause cause) {
        return switch (cause) {
            case FALL -> "cayó desde una altura";
            case LAVA -> "murió en la lava";
            case FIRE, FIRE_TICK -> "se quemó";
            case DROWNING -> "se ahogó";
            case BLOCK_EXPLOSION -> "explotó";
            case VOID -> "cayó al vacío";
            case STARVATION -> "murió de hambre";
            case SUFFOCATION -> "se asfixió";
            case MAGIC -> "murió por magia";
            case POISON -> "murió envenenado";
            case WITHER -> "murió por el efecto Wither";
            case CONTACT -> "murió por contacto con un bloque";
            case CRAMMING -> "murió aplastado";
            case FLY_INTO_WALL -> "se estrelló contra una pared";
            case HOT_FLOOR -> "murió por magma";
            case LIGHTNING -> "fue alcanzado por un rayo";
            case FREEZE -> "se congeló";
            case SONIC_BOOM -> "murió por un sonic boom";
            case WORLD_BORDER -> "murió fuera del mundo";
            case THORNS -> "murió por espinas";
            case DRAGON_BREATH -> "murió por aliento de dragón";
            case FALLING_BLOCK -> "le cayó un bloque encima";
            default -> "murió (" + cause.name().toLowerCase().replace('_', ' ') + ")";
        };
    }

    private String describeEntity(Entity entity) {
        if (entity == null) {
            return "una entidad";
        }

        String type = entity.getType().name().toLowerCase().replace('_', ' ');
        String custom = entity.getCustomName();

        return custom == null || custom.isBlank() ? type : custom;
    }

    private String dimensionLabel(World world) {
        return switch (world.getEnvironment()) {
            case NETHER -> "Nether";
            case THE_END -> "End";
            default -> "Overworld";
        };
    }
}
