package io.saasforge.fileparsing.core.flow;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

import java.util.Objects;

/** Business routing facts are separate from parameters supplied to the extractor. */
public record FileParseBusinessRouteBinding(String releaseVersion, String releaseDigest, String evidenceDigest,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long confirmationId, JsonNode cleaning) {
    public FileParseBusinessRouteBinding {
        if (releaseVersion == null || !releaseVersion.matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}")
                || !validDigest(releaseDigest) || !validDigest(evidenceDigest)
                || confirmationId != null && confirmationId < 1) {
            throw new IllegalArgumentException("invalid business route binding");
        }
        cleaning = Objects.requireNonNull(cleaning).deepCopy();
    }

    @Override public JsonNode cleaning() {
        return cleaning.deepCopy();
    }

    private static boolean validDigest(String digest) {
        return digest != null && digest.matches("[a-f0-9]{64}");
    }
}
