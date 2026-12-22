package io.saasforge.bi.application.port;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public enum BiScalarType {
    NULL(Void.class),
    STRING(String.class),
    BOOLEAN(Boolean.class),
    INTEGER(Long.class),
    DECIMAL(BigDecimal.class),
    DATE(LocalDate.class),
    INSTANT(Instant.class);

    private final Class<?> carrierType;

    BiScalarType(Class<?> carrierType) {
        this.carrierType = carrierType;
    }

    /**
     * Validates exact, lossless carriers: NULL/null, STRING/String, BOOLEAN/Boolean,
     * INTEGER/Long, DECIMAL/BigDecimal, DATE/LocalDate, and INSTANT/Instant.
     */
    public static void validate(BiScalarType type, Object value) {
        if (type == NULL) {
            if (value != null) {
                throw new IllegalArgumentException("NULL scalar requires a null value");
            }
            return;
        }
        if (value == null || value.getClass() != type.carrierType) {
            throw new IllegalArgumentException(
                    type + " scalar requires exact " + type.carrierType.getSimpleName() + " carrier");
        }
    }
}
