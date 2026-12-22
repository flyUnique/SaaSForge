package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record ExecuteFileParseMultimodalAiCommand(
        SecurityContext context,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long groupId,
        String aiUseCaseCode,
        Map<String, Object> contextVariables,
        List<FileParseArtifact> orderedArtifacts,
        JsonNode outputSchema,
        String idempotencyKey,
        FileParseStorageProof storageProof
) {

    public ExecuteFileParseMultimodalAiCommand(SecurityContext context, Long tenantId, Long sourceAppId, Long requestId,
            Long groupId, String aiUseCaseCode, Map<String, Object> contextVariables,
            List<FileParseArtifact> orderedArtifacts, JsonNode outputSchema, String idempotencyKey) {
        this(context, tenantId, sourceAppId, requestId, groupId, aiUseCaseCode, contextVariables, orderedArtifacts,
                outputSchema, idempotencyKey, null);
    }

    public ExecuteFileParseMultimodalAiCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        requestId = requireId(requestId, "requestId");
        groupId = requireId(groupId, "groupId");
        if (!tenantId.equals(context.tenantId()) || !sourceAppId.equals(context.appId())) {
            throw new IllegalArgumentException("AI security context scope must match file parse scope");
        }
        if (storageProof != null && (storageProof.stage() == null || !tenantId.equals(storageProof.tenantId())
                || !sourceAppId.equals(storageProof.sourceAppId()) || !requestId.equals(storageProof.requestId()))) {
            throw new IllegalArgumentException("AI storage execution must match file parse scope");
        }
        aiUseCaseCode = requireText(aiUseCaseCode, "aiUseCaseCode");
        contextVariables = contextVariables == null ? Map.of() : Map.copyOf(contextVariables);
        if (orderedArtifacts == null || orderedArtifacts.isEmpty()) {
            throw new IllegalArgumentException("orderedArtifacts must not be empty");
        }
        orderedArtifacts = List.copyOf(orderedArtifacts);
        Long requiredTenantId = tenantId;
        Long requiredSourceAppId = sourceAppId;
        Long requiredRequestId = requestId;
        orderedArtifacts.forEach(artifact -> {
            Objects.requireNonNull(artifact, "orderedArtifacts must not contain null");
            if (!requiredTenantId.equals(artifact.tenantId())
                    || !requiredSourceAppId.equals(artifact.sourceAppId())
                    || !requiredRequestId.equals(artifact.requestId())) {
                throw new IllegalArgumentException("orderedArtifacts must belong to the file parse request scope");
            }
        });
        outputSchema = Objects.requireNonNull(outputSchema, "outputSchema must not be null").deepCopy();
        if (!outputSchema.isObject()) {
            throw new IllegalArgumentException("outputSchema must be a JSON object");
        }
        idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
    }

    @Override
    public JsonNode outputSchema() {
        return outputSchema.deepCopy();
    }

    private static Long requireId(Long value, String fieldName) {
        if (value == null || value < 1L) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
