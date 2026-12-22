package io.saasforge.fileparsing.port;

import java.util.Map;

public record FileParseStageOutput(
        String payload,
        String payloadDigest,
        String schemaVersion,
        Map<String, Object> safeContext,
        long requestGeneration,
        int stageAttempt
) {

    public FileParseStageOutput {
        payload = requireText(payload, "payload");
        payloadDigest = requireText(payloadDigest, "payloadDigest");
        schemaVersion = requireText(schemaVersion, "schemaVersion");
        safeContext = safeContext == null ? Map.of() : Map.copyOf(safeContext);
        if (requestGeneration < 0) {
            throw new IllegalArgumentException("requestGeneration must not be negative");
        }
        if (stageAttempt < 1) {
            throw new IllegalArgumentException("stageAttempt must be positive");
        }
    }

    @Override
    public String toString() {
        return "FileParseStageOutput[payload=<omitted>, payloadDigest=" + payloadDigest
                + ", schemaVersion=" + schemaVersion + ", safeContext=" + safeContext
                + ", requestGeneration=" + requestGeneration + ", stageAttempt=" + stageAttempt + "]";
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
