package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import tools.jackson.databind.JsonNode;
import java.time.Instant;

/** Verifies saved provider success; does not resolve current AI configuration or request credentials. */
public interface FileParseDebugAiSourceEvidencePort {
    Proof verify(Scope scope, Long sourceRequestId, Long invocationId, JsonNode rawResponse);
    record Proof(Long invocationId, Long sourceAppId, Long tenantId, Long sourceRequestId,
            String invocationType, String providerCode, String modelName, String opaqueIdempotencyKey,
            int attemptCount, String providerRequestId, String responseDigest, Instant completedAt) { }
}
