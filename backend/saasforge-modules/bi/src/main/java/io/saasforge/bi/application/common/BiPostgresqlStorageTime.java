package io.saasforge.bi.application.common;

import java.time.Instant;
import java.util.Objects;

public final class BiPostgresqlStorageTime {

    private BiPostgresqlStorageTime() {
    }

    public static Instant roundToMicroseconds(Instant value) {
        Instant required = Objects.requireNonNull(value, "value");
        int roundedMicros = (required.getNano() + 500) / 1_000;
        if (roundedMicros == 1_000_000) {
            return Instant.ofEpochSecond(Math.addExact(required.getEpochSecond(), 1L));
        }
        return Instant.ofEpochSecond(
                required.getEpochSecond(), roundedMicros * 1_000L);
    }
}
