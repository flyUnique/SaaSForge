package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reads the original scoped receipt envelope; callers separately establish receipt status and ordering. */
public final class FileParseStageProofPayloads {
    public static final String FLOW_PROOF = "_fileParseFlowProof";
    public static final String FLOW_PROOFS = "_fileParseFlowProofs";
    private final ObjectMapper mapper;
    private final FileParsePayloadJsonCodec codec;
    public FileParseStageProofPayloads(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper); codec = new FileParsePayloadJsonCodec(mapper);
    }
    public JsonNode read(FileParseStageReceiptSnapshot receipt, Long rootProfileId) {
        if (rootProfileId == null || rootProfileId < 1 || receipt.outputRedactedAt() != null || receipt.stageOutput() == null) throw invalid();
        JsonNode envelope = codec.decode(receipt.outputPayload());
        keys(envelope, Set.of("schemaVersion", "safeContext", "payload"));
        if (!"file-parse-stage-output/v1".equals(receipt.outputSchemaVersion())
                || !receipt.outputSchemaVersion().equals(envelope.path("schemaVersion").asString())
                || !CanonicalJson.sha256Hex(envelope).equals(receipt.outputPayloadDigest())) throw invalid();
        Map<String, Object> expected = new LinkedHashMap<>(Map.of("tenantId", receipt.tenantId().toString(), "sourceAppId", receipt.sourceAppId().toString(),
                "requestId", receipt.requestId().toString(), "receiptId", receipt.receiptId().toString(), "profileVersionId", rootProfileId.toString(),
                "stageCode", receipt.stageCode().name(), "requestGeneration", receipt.requestGeneration(), "stageAttempt", receipt.stageAttempt()));
        FileParseStageOutputService.verifiedCallbackDigest(receipt)
                .ifPresent(digest -> expected.put(FileParseStageOutputService.VERIFIED_CALLBACK_DIGEST, digest));
        for (JsonNode actual : List.of(envelope.path("safeContext"), mapper.valueToTree(receipt.outputSafeContext()))) {
            keys(actual, expected.keySet());
            for (var entry : expected.entrySet()) if (!entry.getValue().toString().equals(actual.path(entry.getKey()).asText())) throw invalid();
        }
        if (!envelope.path("payload").isObject()) throw invalid();
        return envelope.path("payload").deepCopy();
    }
    private static void keys(JsonNode value, Set<String> expected) {
        if (!value.isObject() || !new HashSet<>(value.propertyNames()).equals(expected)) throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FLOW_STAGE_PROOF_ENVELOPE_INVALID"); }
}
