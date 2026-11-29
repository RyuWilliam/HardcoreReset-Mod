package com.ryuwilliam.hardcorereset.model;

/**
 * Muerte guardada en el historial de un jugador.
 */
public record DeathRecord(
        long timestamp,
        String causeKey,
        String causeLabel,
        String killer,
        String dimension,
        int x,
        int y,
        int z
) {
}
