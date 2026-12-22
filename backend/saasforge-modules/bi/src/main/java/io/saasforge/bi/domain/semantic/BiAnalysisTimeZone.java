package io.saasforge.bi.domain.semantic;

import java.time.DateTimeException;
import java.time.ZoneId;

public final class BiAnalysisTimeZone {

    private static final int MAX_ZONE_ID_LENGTH = 64;

    private BiAnalysisTimeZone() {
    }

    public static ZoneId requireIanaZone(String value) {
        if (value == null || value.isBlank() || !value.equals(value.trim())
                || value.length() > MAX_ZONE_ID_LENGTH
                || !BiIanaZoneCatalog.contains(value)) {
            throw invalidZone();
        }
        try {
            ZoneId zoneId = ZoneId.of(value);
            if (!value.equals(zoneId.getId())) {
                throw invalidZone();
            }
            return zoneId;
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException(
                    "analysisTimeZone must be an IANA Zone ID", exception);
        }
    }

    private static IllegalArgumentException invalidZone() {
        return new IllegalArgumentException(
                "analysisTimeZone must be an IANA Zone ID");
    }
}
