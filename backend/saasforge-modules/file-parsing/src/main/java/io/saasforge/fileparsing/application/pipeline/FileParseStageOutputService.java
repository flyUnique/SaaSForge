package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseStageOutput;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Durable, sensitive processor boundary data. This contract is never exposed as task telemetry. */
public final class FileParseStageOutputService {
    static final String OUTPUT_SCHEMA_VERSION = "file-parse-stage-output/v1";
    static final String VERIFIED_CALLBACK_DIGEST = "verifiedCallbackDigest";
    private static final Set<String> TRANSIENT_KEYS = Set.of("inputFileUrl", "inputUrlExpiresAt",
            "preprocessedFileUrl", "preprocessedUrlExpiresAt", "stageStartedAt", "fileUrl", "downloadUrl",
            "uploadUrl", "downloadHeaders", "uploadHeaders");
    private static final Set<String> REFRESHED_ACCESS_KEYS = Set.of(
            "inputFileUrl", "inputUrlExpiresAt", "preprocessedFileUrl", "preprocessedUrlExpiresAt");
    private static final Set<String> TRUSTED_KEYS = Set.of("tenantId", "sourceAppId", "requestId",
            "profileCode", "profileVersionId", "businessHandlerCode", "bizType", "bizId", "principalId",
            "sessionId", "traceId", "inputFileCode", "inputDigest", "allowedContentTypes",
            "inputFilename", "inputContentType", "inputSizeBytes", "inputChecksumSha256", "inputArtifactRole",
            "maxBytes", "maxPages", "maxPixelsPerPage", "asyncJobId", "stageAttempt", "stageOrder");
    private final FileParseStageReceiptRepository receipts;
    private final ObjectMapper mapper;
    private final FileParsePayloadJsonCodec payloadJson;

    public FileParseStageOutputService(
            FileParseStageReceiptRepository receipts,
            FileParsePayloadJsonCodec payloadJson,
            ObjectMapper mapper
    ) {
        this.receipts = Objects.requireNonNull(receipts);
        this.payloadJson = Objects.requireNonNull(payloadJson);
        this.mapper = Objects.requireNonNull(mapper);
    }

    public Map<String, Object> merge(Map<String, Object> upstream, Map<String, Object> output) {
        Map<String, Object> merged = new LinkedHashMap<>();
        output.forEach((key, value) -> {
            if ((!TRUSTED_KEYS.contains(key) || !upstream.containsKey(key))
                    && !("groupId".equals(key) && upstream.containsKey(key))) {
                merged.put(key, value);
            }
        });
        TRUSTED_KEYS.forEach(key -> {
            if (upstream.containsKey(key)) {
                merged.put(key, upstream.get(key));
            }
        });
        return Map.copyOf(merged);
    }

    public static Map<String, Object> finalizedArtifactRefs(
            java.util.List<io.saasforge.fileparsing.adapter.file.FileParseRemoteArtifactFinalizer.FinalizedRemoteArtifact> artifacts) {
        Map<String, Object> refs = new LinkedHashMap<>();
        for (var artifact : artifacts) {
            refs.put(artifact.fileCode(), Map.of("fileCode", artifact.fileCode(),
                    "artifactRole", artifact.artifactRole(), "contentType", artifact.contentType(),
                    "sizeBytes", artifact.sizeBytes(), "checksumSha256", artifact.checksumSha256(),
                    "safeFilename", artifact.safeFilename()));
        }
        return Map.copyOf(refs);
    }

    public FileParseStageOutput snapshot(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long receiptId,
            Long profileVersionId,
            FileParseStageCode stageCode,
            long requestGeneration,
            int stageAttempt,
            Map<String, Object> payload
    ) {
        return snapshot(tenantId, sourceAppId, requestId, receiptId, profileVersionId, stageCode, requestGeneration, stageAttempt,
                payload, null);
    }

    FileParseStageOutput snapshotRemoteCallback(FileParseStageReceiptSnapshot receipt, Long profileVersionId,
            Map<String, Object> payload, String verifiedCallbackDigest) {
        return snapshot(receipt.tenantId(), receipt.sourceAppId(), receipt.requestId(), receipt.receiptId(), profileVersionId,
                receipt.stageCode(), receipt.requestGeneration(), receipt.stageAttempt(), payload, verifiedCallbackDigest);
    }

    private FileParseStageOutput snapshot(Long tenantId, Long sourceAppId, Long requestId, Long receiptId, Long profileVersionId,
            FileParseStageCode stageCode, long requestGeneration, int stageAttempt, Map<String, Object> payload, String verifiedCallbackDigest) {
        Map<String, Object> durable = new LinkedHashMap<>(payload);
        TRANSIENT_KEYS.forEach(durable::remove);
        Map<String, Object> safeContext = new LinkedHashMap<>(Map.of(
                "tenantId", tenantId.toString(),
                "sourceAppId", sourceAppId.toString(),
                "requestId", requestId.toString(),
                "receiptId", receiptId.toString(),
                "profileVersionId", profileVersionId.toString(),
                "stageCode", stageCode.name(),
                "requestGeneration", requestGeneration,
                "stageAttempt", stageAttempt
        ));
        if (verifiedCallbackDigest != null) safeContext.put(VERIFIED_CALLBACK_DIGEST, verifiedCallbackDigest);
        JsonNode envelope = mapper.valueToTree(Map.of(
                "schemaVersion", OUTPUT_SCHEMA_VERSION,
                "safeContext", safeContext,
                "payload", durable
        ));
        String payloadDigest = CanonicalJson.sha256Hex(envelope);
        return new FileParseStageOutput(
                payloadJson.encode(envelope),
                payloadDigest,
                OUTPUT_SCHEMA_VERSION,
                safeContext,
                requestGeneration,
                stageAttempt
        );
    }

    public void save(
            Long tenantId,
            Long sourceAppId,
            Long receiptId,
            long expectedVersionNo,
            FileParseStageOutput output
    ) {
        receipts.saveStageOutput(tenantId, sourceAppId, receiptId, expectedVersionNo, output);
    }

    public Map<String, Object> restore(FileParseStageReceiptSnapshot receipt, Map<String, Object> upstream,
                                       FileParseArtifactPort artifacts) {
        FileParseStageOutput output = receipt.stageOutput();
        if (receipt.outputRedactedAt() != null) {
            throw new IllegalStateException("completed stage output was redacted");
        }
        if (output == null) {
            throw new IllegalStateException("completed stage has no durable output");
        }
        if (!OUTPUT_SCHEMA_VERSION.equals(output.schemaVersion())
                || !sameSafeContext(expectedSafeContext(receipt), mapper.valueToTree(output.safeContext()))) {
            throw new IllegalStateException("stage output scope does not match receipt");
        }
        JsonNode envelope = payloadJson.decode(output.payload());
        if (!output.payloadDigest().equals(CanonicalJson.sha256Hex(envelope))) {
            throw new IllegalStateException("stage output digest does not match payload");
        }
        if (!OUTPUT_SCHEMA_VERSION.equals(envelope.path("schemaVersion").asText())
                || !sameSafeContext(output.safeContext(), envelope.path("safeContext"))) {
            throw new IllegalStateException("stage output envelope does not match receipt");
        }
        Map<String, Object> payload = mapper.convertValue(envelope.path("payload"), new TypeReference<>() { });
        Map<String, Object> restored = new LinkedHashMap<>(merge(upstream, payload));
        REFRESHED_ACCESS_KEYS.forEach(key -> {
            if (upstream.containsKey(key)) {
                restored.put(key, upstream.get(key));
            }
        });
        return hydrate(receipt.stageCode(), receipt.tenantId(), receipt.sourceAppId(), receipt.requestId(),
                Map.copyOf(restored), receipt.outputArtifactRefs(), artifacts);
    }

    private static Map<String, Object> expectedSafeContext(FileParseStageReceiptSnapshot receipt) {
        Map<String, Object> context = receipt.outputSafeContext();
        if (context.isEmpty()) {
            return Map.of();
        }
        Object profileVersionId = context.get("profileVersionId");
        if (profileVersionId == null) {
            throw new IllegalStateException("stage output safe context has no profile version");
        }
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("tenantId", receipt.tenantId().toString());
        expected.put("sourceAppId", receipt.sourceAppId().toString());
        expected.put("requestId", receipt.requestId().toString());
        expected.put("receiptId", receipt.receiptId().toString());
        expected.put("profileVersionId", profileVersionId.toString());
        expected.put("stageCode", receipt.stageCode().name());
        expected.put("requestGeneration", receipt.requestGeneration());
        expected.put("stageAttempt", receipt.stageAttempt());
        verifiedCallbackDigest(receipt).ifPresent(digest -> expected.put(VERIFIED_CALLBACK_DIGEST, digest));
        return Map.copyOf(expected);
    }

    static Optional<String> verifiedCallbackDigest(FileParseStageReceiptSnapshot receipt) {
        if (receipt.executionTarget() != FileParseExecutionTarget.MANAGED_FUNCTION) return Optional.empty();
        return Optional.ofNullable(receipt.outputSafeContext().get(VERIFIED_CALLBACK_DIGEST))
                .filter(value -> value instanceof String digest && digest.matches("sha256:[0-9a-f]{64}"))
                .map(String.class::cast);
    }

    private static boolean sameSafeContext(Map<String, Object> expected, JsonNode actual) {
        if (!actual.isObject() || actual.size() != expected.size()) {
            return false;
        }
        return expected.entrySet().stream()
                .allMatch(entry -> actual.has(entry.getKey())
                        && entry.getValue().toString().equals(actual.path(entry.getKey()).asText()));
    }

    public Map<String, Object> hydrate(
                                       FileParseStageCode stageCode,
                                       Long tenantId,
                                       Long sourceAppId,
                                       Long requestId,
                                       Map<String, Object> payload, Map<String, Object> refs, FileParseArtifactPort artifacts) {
        Map<String, Object> merged = new LinkedHashMap<>(payload);
        merged.remove("stageOutputArtifacts");
        int extractedCount = 0;
        for (Object value : refs.values()) {
            if (!(value instanceof Map<?, ?> ref)
                    || !"EXTRACTED_JSON".equals(ref.get("artifactRole"))) {
                continue;
            }
            String key = stageCode == FileParseStageCode.BUILD_CANDIDATE ? "candidate"
                    : stageCode == FileParseStageCode.NORMALIZE ? "normalizedCandidate" : "extractedCandidate";
            if (!payload.containsKey(key)) {
                if (++extractedCount > 1) {
                    throw new IllegalStateException("multiple extracted outputs require explicit grouped candidate payload");
                }
                try {
                    var content = artifacts.readContent(new ReadFileParseArtifactContentCommand(
                            tenantId, sourceAppId, requestId, ref.get("fileCode").toString(),
                            FileParseArtifactRole.EXTRACTED_JSON,
                            "file-parse-stage-restore", Set.of("application/json")));
                    if (!content.fileCode().equals(ref.get("fileCode"))
                            || !content.checksumSha256().equals(ref.get("checksumSha256"))) {
                        throw new IllegalStateException("stage output artifact content does not match receipt");
                    }
                    merged.put(key, mapper.readTree(content.bytes()));
                } catch (JacksonException exception) {
                    throw new IllegalStateException("stage output artifact is invalid JSON", exception);
                }
            }
        }
        return Map.copyOf(merged);
    }

    public void registerArtifacts(FileParseStageReceiptSnapshot receipt, Map<String, Object> refs,
                                  FileParseStageWorkspaceWriter writer) {
        registerArtifacts(receipt.tenantId(), receipt.sourceAppId(), receipt.requestId(), receipt.receiptId(),
                receipt.stageCode(), refs, writer);
    }

    public void registerArtifacts(Long tenantId, Long sourceAppId, Long requestId, Long receiptId,
                                  FileParseStageCode stageCode, Map<String, Object> refs, FileParseStageWorkspaceWriter writer) {
        for (Object value : refs.values()) {
            if (!(value instanceof Map<?, ?> ref) || !ref.containsKey("fileCode") || !ref.containsKey("artifactRole")) {
                continue;
            }
            FileParseArtifactRole role = FileParseArtifactRole.valueOf(ref.get("artifactRole").toString());
            writer.addArtifact(new FileParseArtifactWrite(tenantId, sourceAppId, requestId,
                    null, receiptId, role, ref.get("fileCode").toString(), ref.get("contentType").toString(),
                    Long.parseLong(ref.get("sizeBytes").toString()), ref.get("checksumSha256").toString(),
                    null, null, null, null, role == FileParseArtifactRole.PREPROCESS_PAGE, true,
                    Map.of("stageCode", stageCode.name()), "SYSTEM", null,
                    "file-parse-stage:" + receiptId));
        }
    }
}
