package io.saasforge.externalautomation.port;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ExternalAutomationExecutionResult(
        @JsonProperty("outcome") ExternalAutomationExecutionOutcome outcome,
        @JsonProperty("summary") String summary,
        @JsonProperty("site_code") String siteCode,
        @JsonProperty("operation_code") String operationCode,
        @JsonProperty("operation_version") String operationVersion,
        @JsonProperty("schema_version") String schemaVersion,
        @JsonProperty("data") Map<String, Object> data,
        @JsonProperty("artifacts") List<Map<String, Object>> artifacts,
        @JsonProperty("warnings") List<String> warnings,
        @JsonProperty("checkpoint") String checkpoint,
        @JsonProperty("message") String message,
        @JsonProperty("credential_identity") io.saasforge.externalautomation.core.CredentialIdentityClaim credentialIdentity
) {
    @JsonCreator
    public ExternalAutomationExecutionResult {
        outcome = Objects.requireNonNull(outcome, "outcome must not be null");
        summary = requireText(summary, "summary");
        data = data == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(data));
        artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public static ExternalAutomationExecutionResult mfaRequired(String checkpoint) {
        return new ExternalAutomationExecutionResult(
                ExternalAutomationExecutionOutcome.MFA_REQUIRED,
                "customer MFA input required",
                null,
                null,
                null,
                null,
                Map.of(),
                List.of(),
                List.of(),
                checkpoint,
                null,
                null
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
