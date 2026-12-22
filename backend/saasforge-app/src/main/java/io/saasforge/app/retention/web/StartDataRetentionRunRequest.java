package io.saasforge.app.retention.web;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.saasforge.retention.core.RetentionRunRequest;

import java.util.Set;

public final class StartDataRetentionRunRequest {

    private final boolean dryRun;
    private final Set<String> targetCodes;

    @JsonCreator
    public StartDataRetentionRunRequest(
            @JsonProperty("dryRun") Boolean dryRun,
            @JsonProperty("targetCodes") Set<String> targetCodes
    ) {
        if (dryRun == null) {
            throw new IllegalArgumentException("dryRun must not be null");
        }
        this.dryRun = dryRun;
        this.targetCodes = Set.copyOf(targetCodes == null ? Set.of() : targetCodes);
    }

    @JsonAnySetter
    public void rejectUnknownField(String fieldName, Object value) {
        throw new IllegalArgumentException("unsupported data retention run field: " + fieldName);
    }

    public boolean dryRun() {
        return dryRun;
    }

    public Set<String> targetCodes() {
        return targetCodes;
    }

    public RetentionRunRequest toCommand() {
        return new RetentionRunRequest(dryRun, targetCodes);
    }
}
