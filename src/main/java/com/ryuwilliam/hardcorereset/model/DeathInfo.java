package com.ryuwilliam.hardcorereset.model;

import java.util.UUID;

/**
 * Datos de una muerte concreta, tal como llegan desde PlayerDeathListener.
 */
public record DeathInfo(
        UUID victimId,
        String victimName,
        String causeKey,
        String causeLabel,
        String killer,
        String dimension,
        int x,
        int y,
        int z,
        long timestamp
) {

    public DeathRecord toRecord() {
        return new DeathRecord(
                timestamp,
                causeKey,
                causeLabel,
                killer,
                dimension,
                x,
                y,
                z
        );
    }
}
