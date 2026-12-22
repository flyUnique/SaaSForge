package io.saasforge.fileparsing.core.stage;

import io.saasforge.ai.application.GovernedModelTurnResult;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseSchemaValueNormalizer;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public record FormalFileParseAiOutput(FormalFileParseAiSource source, Long invocationId, FileParseArtifactRole role,
        JsonNode outputSchema, long sizeBytes, String checksumSha256) implements FileParseStorageProof.OwnedOutput {
    public static final String KEY_PREFIX = "file-parse-ai-output/";
    public static final String PURPOSE = "file-parse-formal-ai-output";
    public static final int MAX_BYTES = 5 * 1024 * 1024;

    public FormalFileParseAiOutput {
        Objects.requireNonNull(source);
        if (invocationId == null || invocationId < 1 || !supports(role) || outputSchema == null || !outputSchema.isObject()
                || !source.outputSchemaDigest().equals(CanonicalJson.sha256Hex(outputSchema)) || sizeBytes < 1 || sizeBytes > MAX_BYTES
                || checksumSha256 == null || !checksumSha256.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Exact formal AI artifact required");
        }
        outputSchema = outputSchema.deepCopy();
    }

    @Override public JsonNode outputSchema() { return outputSchema.deepCopy(); }
    @Override public FileParseStorageProof execution() { return source.execution(); }
    @Override public String purpose() { return PURPOSE; }
    @Override public String idempotencyKey() { return KEY_PREFIX + execution().requestId() + "/" + source.groupId() + "/" + role; }
    public String artifactReference() { return "file-parse-formal-ai:" + source.groupId() + ":" + invocationId; }

    public static boolean protectsKey(String key) { return key != null && key.startsWith(KEY_PREFIX); }

    public static byte[] canonicalBytes(JsonNode value) {
        return JsonContractSupport.canonicalJson(value).getBytes(StandardCharsets.UTF_8);
    }

    public static JsonNode retainedRaw(GovernedModelTurnResult result) {
        var raw = JsonNodeFactory.instance.objectNode().put("invocationId", result.invocationId().toString());
        var metrics = raw.putObject("safeMetrics").put("promptTokens", result.promptTokens())
                .put("completionTokens", result.completionTokens()).put("stopReason", result.stopReason().name());
        if (result.providerRequestId() != null) {
            raw.put("providerRequestId", result.providerRequestId());
            metrics.put("providerRequestId", result.providerRequestId());
        }
        raw.set("output", result.finalOutput());
        return raw;
    }

    public static JsonNode stableRaw(JsonNode rawPayload) {
        var raw = rawPayload.deepCopy();
        if (raw.path("safeMetrics") instanceof ObjectNode metrics) metrics.remove("idempotent");
        return raw;
    }

    public boolean matches(GovernedModelTurnResult result) {
        if (result.status() != GovernedModelTurnResult.Status.FINAL || !invocationId.equals(result.invocationId())) return false;
        JsonNode expected = role == FileParseArtifactRole.AI_RAW ? retainedRaw(result)
                : FileParseSchemaValueNormalizer.normalize(result.finalOutput(), outputSchema);
        byte[] bytes = canonicalBytes(expected);
        return bytes.length == sizeBytes && checksumSha256.equals(Sha256Digests.bytes(bytes));
    }

    private static boolean supports(FileParseArtifactRole role) {
        return role == FileParseArtifactRole.AI_RAW || role == FileParseArtifactRole.EXTRACTED_JSON;
    }
}
