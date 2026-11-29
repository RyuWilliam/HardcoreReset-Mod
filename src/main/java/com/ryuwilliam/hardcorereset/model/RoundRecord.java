package com.ryuwilliam.hardcorereset.model;

/**
 * Ronda terminada, guardada en el historial global.
 */
public record RoundRecord(
        int round,
        String worldName,
        long seed,
        long startedAt,
        long endedAt,
        long durationMillis,
        String victimName,
        String causeLabel,
        String killer,
        String dimension,
        int x,
        int y,
        int z
) {
}
