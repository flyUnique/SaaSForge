package io.saasforge.fileparsing.core.region;

import java.util.Objects;

/** A proposal; the server creates artifact identity and provenance after validation. */
public record FileParseRegion(String regionCode, FileParseNormalizedRectangle rectangle) {
    public FileParseRegion {
        if (regionCode == null || !regionCode.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) {
            throw new IllegalArgumentException("regionCode must be a bounded technical identifier");
        }
        rectangle = Objects.requireNonNull(rectangle, "rectangle must not be null");
    }
}
