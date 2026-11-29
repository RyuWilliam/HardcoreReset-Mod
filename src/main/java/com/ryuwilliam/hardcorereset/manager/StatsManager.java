package com.ryuwilliam.hardcorereset.manager;

import com.ryuwilliam.hardcorereset.HardcoreReset;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Lleva la cuenta de muertes por jugador. Se guarda en deaths.yml dentro de la
 * carpeta del plugin, así sobrevive a los reinicios del servidor y a los
 * reinicios de ronda (los mundos se borran, esto no).
 */
public class StatsManager {

    private static final String ROOT = "players";

    private final HardcoreReset plugin;
    private final File file;

    private final Map<UUID, Integer> deaths = new LinkedHashMap<>();
    private final Map<UUID, String> names = new HashMap<>();

    public StatsManager(HardcoreReset plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "deaths.yml");
    }

    public void load() {
        deaths.clear();
        names.clear();

        if (!file.exists()) {
            return;
        }

        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection section = config.getConfigurationSection(ROOT);

        if (section == null) {
            return;
        }

        for (String key : section.getKeys(false)) {
            UUID id;

            try {
                id = UUID.fromString(key);
            } catch (IllegalArgumentException exception) {
                continue;
            }

            int count = section.getInt(key + ".deaths", 0);
            String name = section.getString(key + ".name", "");

            deaths.put(id, count);

            if (name != null && !name.isBlank()) {
                names.put(id, name);
            }
        }
    }

    public void save() {
        YamlConfiguration config = new YamlConfiguration();

        for (Map.Entry<UUID, Integer> entry : deaths.entrySet()) {
            String path = ROOT + "." + entry.getKey();
            config.set(path + ".name", names.getOrDefault(entry.getKey(), ""));
            config.set(path + ".deaths", entry.getValue());
        }

        File folder = file.getParentFile();

        if (folder != null && !folder.exists()) {
            folder.mkdirs();
        }

        try {
            config.save(file);
        } catch (IOException exception) {
            plugin.getLogger().warning(
                    "No se pudo guardar deaths.yml: " + exception.getMessage()
            );
        }
    }

    /** Suma una muerte al jugador, actualiza su nombre y persiste. */
    public int incrementDeaths(Player player) {
        UUID id = player.getUniqueId();
        names.put(id, player.getName());

        int total = deaths.merge(id, 1, Integer::sum);
        save();

        return total;
    }

    public int getDeaths(UUID id) {
        return deaths.getOrDefault(id, 0);
    }

    /**
     * Borra el contador de muertes de todos los jugadores y lo persiste.
     * Devuelve cuántos jugadores tenían registro.
     */
    public int clearDeaths() {
        int affected = deaths.size();

        deaths.clear();
        names.clear();
        save();

        return affected;
    }

    public String getName(UUID id) {
        return names.getOrDefault(id, id.toString());
    }

    /** Pinta en la lista de Tab el nombre con su contador de muertes. */
    public void updateTabList(Player player) {
        int count = getDeaths(player.getUniqueId());

        player.setPlayerListName(
                "§f" + player.getName() + " §7- §c" + count + " muertes"
        );
    }

    public void updateTabListAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            updateTabList(player);
        }
    }

    public UUID findIdByName(String name) {
        for (Map.Entry<UUID, String> entry : names.entrySet()) {
            if (entry.getValue().equalsIgnoreCase(name)) {
                return entry.getKey();
            }
        }

        return null;
    }

    /** Devuelve las muertes ordenadas de mayor a menor, limitadas a {@code limit}. */
    public List<Map.Entry<UUID, Integer>> getTop(int limit) {
        List<Map.Entry<UUID, Integer>> entries = new ArrayList<>(deaths.entrySet());
        entries.sort(Map.Entry.<UUID, Integer>comparingByValue().reversed());

        if (entries.size() > limit) {
            return new ArrayList<>(entries.subList(0, limit));
        }

        return entries;
    }
}
