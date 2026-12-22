package io.saasforge.common.persistence;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** PostgreSQL timestamp contract: truncate to microseconds before validation and JDBC conversion. */
public final class DatabaseTimestampPrecision {
    private DatabaseTimestampPrecision() { }

    public static Instant microseconds(Instant value) {
        return Objects.requireNonNull(value, "instant").truncatedTo(ChronoUnit.MICROS);
    }
}
