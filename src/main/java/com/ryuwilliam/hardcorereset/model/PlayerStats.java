package com.ryuwilliam.hardcorereset.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Estadísticas acumuladas de un jugador.
 */
public class PlayerStats {

    private final UUID id;
    private String name;
    private int deaths;
    private int roundsPlayed;
    private int streak;
    private int bestStreak;
    private final Map<String, Integer> causes = new LinkedHashMap<>();
    private final List<DeathRecord> history = new ArrayList<>();

    public PlayerStats(UUID id, String name) {
        this.id = id;
        this.name = name == null ? "" : name;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name == null ? "" : name;
    }

    public int getDeaths() {
        return deaths;
    }

    public void setDeaths(int deaths) {
        this.deaths = Math.max(0, deaths);
    }

    public int getRoundsPlayed() {
        return roundsPlayed;
    }

    public void setRoundsPlayed(int roundsPlayed) {
        this.roundsPlayed = Math.max(0, roundsPlayed);
    }

    public int getStreak() {
        return streak;
    }

    public void setStreak(int streak) {
        this.streak = Math.max(0, streak);
    }

    public int getBestStreak() {
        return bestStreak;
    }

    public void setBestStreak(int bestStreak) {
        this.bestStreak = Math.max(0, bestStreak);
    }

    public Map<String, Integer> getCauses() {
        return causes;
    }

    public void putCause(String causeKey, int amount) {
        if (causeKey != null && !causeKey.isBlank()) {
            causes.put(causeKey, amount);
        }
    }

    public List<DeathRecord> getHistory() {
        return history;
    }

    public void addHistory(DeathRecord record) {
        if (record != null) {
            history.add(record);
        }
    }

    /** Suma una muerte, su causa y la añade al historial (limitado). */
    public void addDeath(DeathRecord record, int maxHistory) {
        deaths++;
        causes.merge(record.causeKey(), 1, Integer::sum);
        history.add(record);

        while (history.size() > Math.max(1, maxHistory)) {
            history.remove(0);
        }
    }

    /** Incrementa la racha por haber sobrevivido la ronda. */
    public void onSurvivedRound() {
        streak++;
        bestStreak = Math.max(bestStreak, streak);
    }

    public void reset() {
        deaths = 0;
        roundsPlayed = 0;
        streak = 0;
        bestStreak = 0;
        causes.clear();
        history.clear();
    }
}
