package io.saasforge.fileparsing.core.flow;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Immutable identity of the successful root result selected for post-quality repair. */
public record FileParseRepairSource(
        @JsonProperty(required = true) long parentGeneration,
        @JsonProperty(required = true) int parentAttempt,
        @JsonProperty(required = true) String parentResultDigest) {
    public FileParseRepairSource {
        if (parentGeneration < 0 || parentAttempt < 1 || parentResultDigest == null
                || !parentResultDigest.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("repair source requires the actual root generation, attempt and SHA-256 digest");
        }
    }
}
