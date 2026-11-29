package com.ryuwilliam.hardcorereset.manager;

import com.ryuwilliam.hardcorereset.HardcoreReset;
import com.ryuwilliam.hardcorereset.model.DeathInfo;
import com.ryuwilliam.hardcorereset.model.DeathRecord;
import com.ryuwilliam.hardcorereset.model.PlayerStats;
import com.ryuwilliam.hardcorereset.model.RoundRecord;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persiste estadísticas por jugador (muertes, causas, rachas, historial) y el
 * historial de rondas en stats.yml. Migra los datos de deaths.yml si existen.
 */
public class StatsManager {

    private static final String ROOT_PLAYERS = "players";
    private static final String ROOT_ROUNDS = "rounds";
    private static final String ROOT_CURRENT = "current-round";

    private final HardcoreReset plugin;
    private final File file;
    private final File legacyFile;

    private final Map<UUID, PlayerStats> players = new LinkedHashMap<>();
    private final List<RoundRecord> rounds = new ArrayList<>();

    private int currentRound;
    private String currentWorldName = "";
    private long currentSeed;
    private long currentRoundStartedAt;

    private int historySize = 10;
    private int roundHistorySize = 50;

    public StatsManager(HardcoreReset plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "stats.yml");
        this.legacyFile = new File(plugin.getDataFolder(), "deaths.yml");
    }

    /* --------------------------------------------------------------------- */
    /* Carga / guardado                                                      */
    /* --------------------------------------------------------------------- */

    public void load() {
        players.clear();
        rounds.clear();

        historySize = Math.max(1, plugin.getConfig().getInt("death-history-size", 10));
        roundHistorySize = Math.max(1, plugin.getConfig().getInt("round-history-size", 50));

        if (!file.exists()) {
            migrateLegacyDeaths();
            return;
        }

        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);

        loadPlayers(config);
        loadRounds(config);
        loadCurrentRound(config);
    }

    private void loadPlayers(YamlConfiguration config) {
        ConfigurationSection section = config.getConfigurationSection(ROOT_PLAYERS);

        if (section == null) {
            return;
        }

        for (String key : section.getKeys(false)) {
            UUID id = parseUuid(key);

            if (id == null) {
                continue;
            }

            ConfigurationSection ps = section.getConfigurationSection(key);

            if (ps == null) {
                continue;
            }

            PlayerStats stats = new PlayerStats(id, ps.getString("name", ""));
            stats.setDeaths(ps.getInt("deaths", 0));
            stats.setRoundsPlayed(ps.getInt("rounds-played", 0));
            stats.setStreak(ps.getInt("streak", 0));
            stats.setBestStreak(ps.getInt("best-streak", 0));

            ConfigurationSection causes = ps.getConfigurationSection("causes");

            if (causes != null) {
                for (String cause : causes.getKeys(false)) {
                    stats.putCause(cause, causes.getInt(cause, 0));
                }
            }

            for (Map<?, ?> map : ps.getMapList("history")) {
                stats.addHistory(readDeathRecord(map));
            }

            players.put(id, stats);
        }
    }

    private void loadRounds(YamlConfiguration config) {
        for (Map<?, ?> map : config.getMapList(ROOT_ROUNDS)) {
            rounds.add(readRoundRecord(map));
        }
    }

    private void loadCurrentRound(YamlConfiguration config) {
        currentRound = config.getInt(ROOT_CURRENT + ".round", 0);
        currentWorldName = config.getString(ROOT_CURRENT + ".world", "");
        currentSeed = config.getLong(ROOT_CURRENT + ".seed", 0L);
        currentRoundStartedAt = config.getLong(ROOT_CURRENT + ".started-at", 0L);
    }

    private void migrateLegacyDeaths() {
        if (!legacyFile.exists()) {
            return;
        }

        YamlConfiguration legacy = YamlConfiguration.loadConfiguration(legacyFile);
        ConfigurationSection section = legacy.getConfigurationSection(ROOT_PLAYERS);

        if (section != null) {
            for (String key : section.getKeys(false)) {
                UUID id = parseUuid(key);

                if (id == null) {
                    continue;
                }

                PlayerStats stats = new PlayerStats(id, section.getString(key + ".name", ""));
                stats.setDeaths(section.getInt(key + ".deaths", 0));
                players.put(id, stats);
            }
        }

        save();
    }

    public void save() {
        YamlConfiguration config = new YamlConfiguration();

        for (PlayerStats stats : players.values()) {
            String path = ROOT_PLAYERS + "." + stats.getId();
            config.set(path + ".name", stats.getName());
            config.set(path + ".deaths", stats.getDeaths());
            config.set(path + ".rounds-played", stats.getRoundsPlayed());
            config.set(path + ".streak", stats.getStreak());
            config.set(path + ".best-streak", stats.getBestStreak());

            for (Map.Entry<String, Integer> cause : stats.getCauses().entrySet()) {
                config.set(path + ".causes." + cause.getKey(), cause.getValue());
            }

            List<Map<String, Object>> history = new ArrayList<>();

            for (DeathRecord record : stats.getHistory()) {
                history.add(writeDeathRecord(record));
            }

            config.set(path + ".history", history);
        }

        List<Map<String, Object>> roundList = new ArrayList<>();

        for (RoundRecord record : rounds) {
            roundList.add(writeRoundRecord(record));
        }

        config.set(ROOT_ROUNDS, roundList);

        config.set(ROOT_CURRENT + ".round", currentRound);
        config.set(ROOT_CURRENT + ".world", currentWorldName);
        config.set(ROOT_CURRENT + ".seed", currentSeed);
        config.set(ROOT_CURRENT + ".started-at", currentRoundStartedAt);

        File folder = file.getParentFile();

        if (folder != null && !folder.exists()) {
            folder.mkdirs();
        }

        try {
            config.save(file);
        } catch (IOException exception) {
            plugin.getLogger().warning(
                    "No se pudo guardar stats.yml: " + exception.getMessage()
            );
        }
    }

    /* --------------------------------------------------------------------- */
    /* Rondas                                                                */
    /* --------------------------------------------------------------------- */

    /**
     * Marca el inicio de una ronda nueva. Suma una ronda jugada a cada jugador
     * conectado y reinicia el cronómetro.
     */
    public void startRound(int round, String worldName, long seed) {
        currentRound = round;
        currentWorldName = worldName == null ? "" : worldName;
        currentSeed = seed;
        currentRoundStartedAt = System.currentTimeMillis();

        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerStats stats = getOrCreate(player.getUniqueId(), player.getName());
            stats.setRoundsPlayed(stats.getRoundsPlayed() + 1);
        }

        save();
    }

    /**
     * Restaura la ronda activa al arrancar el servidor. Si coincide con la
     * guardada se conserva el cronómetro; si no, empieza a contar desde ahora.
     */
    public void resumeRound(int round, String worldName, long seed) {
        String name = worldName == null ? "" : worldName;

        boolean same = currentRound == round
                && currentWorldName.equals(name)
                && currentSeed == seed
                && currentRoundStartedAt > 0;

        if (same) {
            return;
        }

        currentRound = round;
        currentWorldName = name;
        currentSeed = seed;
        currentRoundStartedAt = System.currentTimeMillis();
        save();
    }

    /**
     * Registra la muerte que termina la ronda: suma la muerte, guarda la ronda
     * en el historial y actualiza las rachas (víctima a 0, resto +1).
     */
    public RoundEndResult recordRoundEnd(DeathInfo info, long endedAt) {
        PlayerStats victim = getOrCreate(info.victimId(), info.victimName());
        victim.setName(info.victimName());
        victim.addDeath(info.toRecord(), historySize);

        long startedAt = currentRoundStartedAt > 0 ? currentRoundStartedAt : endedAt;
        long duration = Math.max(0L, endedAt - startedAt);

        long previousBest = getBestDuration();

        rounds.add(new RoundRecord(
                currentRound,
                currentWorldName,
                currentSeed,
                startedAt,
                endedAt,
                duration,
                info.victimName(),
                info.causeLabel(),
                info.killer(),
                info.dimension(),
                info.x(),
                info.y(),
                info.z()
        ));

        while (rounds.size() > roundHistorySize) {
            rounds.remove(0);
        }

        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerStats stats = getOrCreate(player.getUniqueId(), player.getName());

            if (player.getUniqueId().equals(info.victimId())) {
                stats.setStreak(0);
            } else {
                stats.onSurvivedRound();
            }
        }

        save();

        long best = Math.max(previousBest, duration);
        boolean newRecord = previousBest > 0 && duration > previousBest;

        return new RoundEndResult(
                victim.getDeaths(),
                currentRound,
                duration,
                newRecord,
                best
        );
    }

    public long getCurrentDurationMillis() {
        if (currentRoundStartedAt <= 0) {
            return 0L;
        }

        return Math.max(0L, System.currentTimeMillis() - currentRoundStartedAt);
    }

    public RoundRecord getBestRound() {
        RoundRecord best = null;

        for (RoundRecord record : rounds) {
            if (best == null || record.durationMillis() > best.durationMillis()) {
                best = record;
            }
        }

        return best;
    }

    private long getBestDuration() {
        long best = 0L;

        for (RoundRecord record : rounds) {
            best = Math.max(best, record.durationMillis());
        }

        return best;
    }

    public List<RoundRecord> getRecentRounds(int limit) {
        int from = Math.max(0, rounds.size() - Math.max(1, limit));
        return new ArrayList<>(rounds.subList(from, rounds.size()));
    }

    public int getCurrentRound() {
        return currentRound;
    }

    public long getCurrentSeed() {
        return currentSeed;
    }

    public String getCurrentWorldName() {
        return currentWorldName;
    }

    /* --------------------------------------------------------------------- */
    /* Jugadores                                                             */
    /* --------------------------------------------------------------------- */

    public PlayerStats getStats(UUID id) {
        return players.get(id);
    }

    public PlayerStats getStatsByName(String name) {
        if (name == null) {
            return null;
        }

        for (PlayerStats stats : players.values()) {
            if (stats.getName().equalsIgnoreCase(name)) {
                return stats;
            }
        }

        return null;
    }

    public int getDeaths(UUID id) {
        PlayerStats stats = players.get(id);
        return stats == null ? 0 : stats.getDeaths();
    }

    public String getName(UUID id) {
        PlayerStats stats = players.get(id);

        if (stats == null || stats.getName().isBlank()) {
            return id.toString();
        }

        return stats.getName();
    }

    public UUID findIdByName(String name) {
        PlayerStats stats = getStatsByName(name);
        return stats == null ? null : stats.getId();
    }

    /** Borra todas las estadísticas de jugadores y el historial de rondas. */
    public int clearDeaths() {
        int affected = players.size();

        for (PlayerStats stats : players.values()) {
            stats.reset();
        }

        players.clear();
        rounds.clear();
        currentRoundStartedAt = 0L;
        save();

        return affected;
    }

    /** Muertes ordenadas de mayor a menor, limitadas a {@code limit}. */
    public List<Map.Entry<UUID, Integer>> getTop(int limit) {
        List<Map.Entry<UUID, Integer>> entries = new ArrayList<>();

        for (PlayerStats stats : players.values()) {
            entries.add(Map.entry(stats.getId(), stats.getDeaths()));
        }

        entries.sort(Map.Entry.<UUID, Integer>comparingByValue().reversed());

        if (entries.size() > limit) {
            return new ArrayList<>(entries.subList(0, limit));
        }

        return entries;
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

    private PlayerStats getOrCreate(UUID id, String name) {
        PlayerStats stats = players.get(id);

        if (stats == null) {
            stats = new PlayerStats(id, name);
            players.put(id, stats);
        } else if (name != null && !name.isBlank()) {
            stats.setName(name);
        }

        return stats;
    }

    /* --------------------------------------------------------------------- */
    /* Utilidades                                                            */
    /* --------------------------------------------------------------------- */

    public static String formatDuration(long millis) {
        long totalSeconds = Math.max(0L, millis / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;

        if (hours > 0) {
            return hours + "h " + minutes + "m " + seconds + "s";
        }

        if (minutes > 0) {
            return minutes + "m " + seconds + "s";
        }

        return seconds + "s";
    }

    private static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static Map<String, Object> writeDeathRecord(DeathRecord record) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("timestamp", record.timestamp());
        map.put("cause-key", record.causeKey());
        map.put("cause", record.causeLabel());
        map.put("killer", record.killer() == null ? "" : record.killer());
        map.put("dimension", record.dimension());
        map.put("x", record.x());
        map.put("y", record.y());
        map.put("z", record.z());
        return map;
    }

    private static DeathRecord readDeathRecord(Map<?, ?> map) {
        return new DeathRecord(
                getLong(map, "timestamp", 0L),
                getString(map, "cause-key", ""),
                getString(map, "cause", ""),
                getString(map, "killer", ""),
                getString(map, "dimension", ""),
                getInt(map, "x", 0),
                getInt(map, "y", 0),
                getInt(map, "z", 0)
        );
    }

    private static Map<String, Object> writeRoundRecord(RoundRecord record) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("round", record.round());
        map.put("world", record.worldName());
        map.put("seed", record.seed());
        map.put("started-at", record.startedAt());
        map.put("ended-at", record.endedAt());
        map.put("duration-millis", record.durationMillis());
        map.put("victim", record.victimName());
        map.put("cause", record.causeLabel());
        map.put("killer", record.killer() == null ? "" : record.killer());
        map.put("dimension", record.dimension());
        map.put("x", record.x());
        map.put("y", record.y());
        map.put("z", record.z());
        return map;
    }

    private static RoundRecord readRoundRecord(Map<?, ?> map) {
        return new RoundRecord(
                getInt(map, "round", 0),
                getString(map, "world", ""),
                getLong(map, "seed", 0L),
                getLong(map, "started-at", 0L),
                getLong(map, "ended-at", 0L),
                getLong(map, "duration-millis", 0L),
                getString(map, "victim", ""),
                getString(map, "cause", ""),
                getString(map, "killer", ""),
                getString(map, "dimension", ""),
                getInt(map, "x", 0),
                getInt(map, "y", 0),
                getInt(map, "z", 0)
        );
    }

    private static long getLong(Map<?, ?> map, String key, long defaultValue) {
        Object value = map.get(key);
        return value instanceof Number number ? number.longValue() : defaultValue;
    }

    private static int getInt(Map<?, ?> map, String key, int defaultValue) {
        Object value = map.get(key);
        return value instanceof Number number ? number.intValue() : defaultValue;
    }

    private static String getString(Map<?, ?> map, String key, String defaultValue) {
        Object value = map.get(key);
        return value == null ? defaultValue : value.toString();
    }

    /** Resultado de cerrar una ronda, para los anuncios. */
    public record RoundEndResult(
            int totalDeaths,
            int roundNumber,
            long durationMillis,
            boolean newRecord,
            long bestMillis
    ) {
    }
}
