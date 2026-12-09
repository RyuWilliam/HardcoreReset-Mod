package com.ryuwilliam.hardcorereset.manager;

import com.ryuwilliam.hardcorereset.HardcoreReset;
import com.ryuwilliam.hardcorereset.model.DeathInfo;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.advancement.Advancement;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GameManagerTest {

    private HardcoreReset plugin;
    private StatsManager statsManager;
    private BukkitScheduler scheduler;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach
    void setUp() {
        plugin = mock(HardcoreReset.class);
        statsManager = mock(StatsManager.class);

        doReturn("HardcoreReset").when(plugin).getName();
        when(plugin.getLogger()).thenReturn(Logger.getLogger("HardcoreResetTest"));
        when(plugin.getStatsManager()).thenReturn(statsManager);

        YamlConfiguration config = new YamlConfiguration();
        config.set("countdown-seconds", 0);
        config.set("restart-delay-ticks", 1);
        when(plugin.getConfig()).thenReturn(config);

        bukkit = mockStatic(Bukkit.class);

        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        this.scheduler = scheduler;
        when(Bukkit.getScheduler()).thenReturn(scheduler);
        when(Bukkit.getOnlinePlayers())
                .thenAnswer(invocation -> Collections.<Player>emptyList());
        when(Bukkit.advancementIterator())
                .thenReturn(Collections.<Advancement>emptyIterator());
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
    }

    @Test
    void restartRoundIsIdempotent() {
        when(statsManager.recordRoundEnd(any(DeathInfo.class), anyLong()))
                .thenReturn(new StatsManager.RoundEndResult(1, 1, 1000L, false, 0L));

        DeathInfo info = new DeathInfo(
                UUID.randomUUID(),
                "Alice",
                "FALL",
                "cayó desde una altura",
                null,
                "Overworld",
                0,
                64,
                0,
                System.currentTimeMillis()
        );

        GameManager manager = new GameManager(plugin);

        manager.restartRound(info);
        manager.restartRound(info);

        verify(statsManager, times(1)).recordRoundEnd(any(DeathInfo.class), anyLong());
        assertTrue(manager.isRestarting());
    }

    @Test
    void movePlayerToRoundResetsSpectatorToCleanSurvival() {
        World world = mock(World.class);
        Location spawn = new Location(world, 10, 64, 20);

        when(Bukkit.getWorld("world")).thenReturn(world);
        when(world.getSpawnLocation()).thenReturn(spawn);

        Player player = mockPlayer();

        GameManager manager = new GameManager(plugin);
        manager.movePlayerToRound(player);

        verify(player, atLeastOnce()).setGameMode(GameMode.SURVIVAL);
        verify(player, atLeastOnce()).setHealth(20.0);
        verify(player).setFoodLevel(20);
        verify(player).setFireTicks(0);
        verify(player).teleport(spawn);
        verify(player).setRespawnLocation(null, true);
        verify(player).setRespawnLocation(spawn, true);
        verify(player).setCompassTarget(spawn);
        verify(player).setPortalCooldown(0);
        verify(player).setFlying(false);
        verify(player).setAllowFlight(false);
        verify(player).setInvulnerable(false);
        verify(player.getInventory()).clear();
        verify(player.getEnderChest()).clear();
        verify(player).removePotionEffect(null);
        verify(player).closeInventory();
        verify(player).setItemOnCursor(null);
    }

    @Test
    void movePlayerToRoundWakesSleepingPlayer() {
        World world = mock(World.class);
        Location spawn = new Location(world, 0, 64, 0);

        when(Bukkit.getWorld("world")).thenReturn(world);
        when(world.getSpawnLocation()).thenReturn(spawn);

        Player player = mockPlayer();
        when(player.isSleeping()).thenReturn(true);

        new GameManager(plugin).movePlayerToRound(player);

        verify(player).wakeup(false);
        verify(player).closeInventory();
        verify(player).setItemOnCursor(null);
    }

    @Test
    void postTransitionCleanupDiscardsLateContainerTransaction() {
        World world = mock(World.class);
        Location spawn = new Location(world, 0, 64, 0);

        when(Bukkit.getWorld("world")).thenReturn(world);
        when(world.getSpawnLocation()).thenReturn(spawn);

        Player player = mockPlayer();

        new GameManager(plugin).movePlayerToRound(player);

        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler).runTask(eq(plugin), task.capture());

        task.getValue().run();

        verify(player.getInventory(), times(2)).clear();
        verify(player, times(2)).closeInventory();
        verify(player, times(2)).setItemOnCursor(null);
    }

    private Player mockPlayer() {
        Player player = mock(Player.class);
        PlayerInventory inventory = mock(PlayerInventory.class);
        Inventory enderChest = mock(Inventory.class);
        PersistentDataContainer container = mock(PersistentDataContainer.class);
        Player.Spigot spigot = mock(Player.Spigot.class);

        PotionEffect effect = mock(PotionEffect.class);
        when(effect.getType()).thenReturn(null);

        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn("Tester");
        when(player.isOnline()).thenReturn(true);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getEnderChest()).thenReturn(enderChest);
        when(player.getPersistentDataContainer()).thenReturn(container);
        when(player.getMaxHealth()).thenReturn(20.0);
        when(player.getGameMode()).thenReturn(GameMode.SPECTATOR);
        when(player.getActivePotionEffects()).thenReturn(List.of(effect));
        when(player.spigot()).thenReturn(spigot);

        return player;
    }
}
