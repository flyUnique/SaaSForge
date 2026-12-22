package io.saasforge.fileparsing.adapter.managedfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseResourceProfile;
import io.saasforge.fileparsing.core.stage.FileParseSafeError;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageCompletionArtifacts;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseOutputUpload;
import io.saasforge.fileparsing.core.stage.StageCompletion;
import io.saasforge.fileparsing.core.stage.StageInputArtifactRef;
import io.saasforge.fileparsing.core.stage.StageInvocation;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseStageEnvelopeContractTest {

    private static final Instant NOW = Instant.parse("2026-08-25T10:00:00Z");
    private static final Instant DEADLINE = Instant.parse("2026-08-25T10:05:00Z");
    private static final String CHECKSUM = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private final FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());

    @Test
    void rejectsPreviousProtocolVersionForInvocationAndCompletion() {
        var invocation = new java.util.LinkedHashMap<>(codec.encodeInvocation(invocation()));
        invocation.put("contractVersion", "file-parse-stage/v2");
        assertThatThrownBy(() -> codec.decodeInvocation(invocation))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("unsupported contractVersion");
        var completion = new java.util.LinkedHashMap<>(codec.encodeCompletion(StageCompletion.failed(
                "fp-1001", 8001L, FileParseStageCode.PREPROCESS, 1,
                new FileParseSafeError("REMOTE_TIMEOUT", "timed out", true), Map.of())));
        completion.put("contractVersion", "file-parse-stage/v2");
        assertThatThrownBy(() -> codec.decodeCompletion(completion))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("unsupported contractVersion");
    }

    @Test
    void remoteOutputTransportUsesReservedFilesWithoutAuthorizationUploads() {
        var wire = codec.encodeInvocation(invocation());
        assertThat(wire).containsKey("outputUploads").doesNotContainKey("outputGrants");
        assertThat(wire.toString()).doesNotContain("grantCode");
    }

    @Test
    void invocationJsonUsesStringIdsAndOnlyShortLivedSafeArtifactFields() {
        StageInvocation invocation = invocation();

        Map<String, Object> json = codec.encodeInvocation(invocation);

        assertThat(json).containsEntry("contractVersion", "file-parse-stage/v3");
        assertThat(json).containsEntry("tenantId", "7");
        assertThat(json).containsEntry("sourceAppId", "42");
        assertThat(json).containsEntry("asyncJobId", "9001");
        assertThat(json).containsEntry("jobAttempt", 2);
        assertThat(json).containsEntry("requestId", "8001");
        assertThat(json).containsEntry("stageCode", "PREPROCESS");
        assertThat(json).containsEntry("stageOrder", 3);
        assertThat(json).containsEntry("invocationCode", "fp-1001");
        assertThat(json).containsEntry("inputDigest", "sha256:" + CHECKSUM);
        assertThat(json.toString()).doesNotContain("passport-original.pdf");
        assertThat(json.toString()).contains("input.pdf");
        assertThat(json.toString()).contains("https://files.example.test/read");
        assertThat(json.toString()).contains("https://files.example.test/upload");
        assertThat(json.toString()).contains("progress");
        assertThat(json.toString()).contains("completion");
        assertThat(json.toString()).doesNotContain("callbackToken");
        assertThat(json.toString()).doesNotContain("candidatePlaintext");
    }

    @Test
    void stageInvocationV2ContainsMultipleInputArtifactsAndMultipleOutputUploads() {
        StageInvocation invocation = codec.decodeInvocation(v2InvocationJson());

        assertThat(invocation.protocolVersion()).isEqualTo("file-parse-stage/v3");
        assertThat(invocation.asyncJobId()).isEqualTo(9001L);
        assertThat(invocation.jobAttempt()).isEqualTo(2);
        assertThat(invocation.stageOrder()).isEqualTo(3);
        assertThat(invocation.inputDigest()).isEqualTo("sha256:" + CHECKSUM);
        assertThat(invocation.inputArtifacts()).hasSize(2);
        assertThat(invocation.outputUploads()).extracting(FileParseOutputUpload::artifactRole)
                .containsExactly("PREPROCESS_PAGE", "EXTRACTED_JSON");
        assertThat(invocation.writeback()).containsOnlyKeys("progress", "stepResult", "completion");
    }

    @Test
    void invocationRejectsUnsafeV2Fields() {
        for (String field : List.of(
                "permanentUrl",
                "prompt",
                "model",
                "provider",
                "callbackToken",
                "clientSecret",
                "candidatePlaintext"
        )) {
            Map<String, Object> invocation = v2InvocationJson();
            @SuppressWarnings("unchecked")
            Map<String, Object> safeParameters = (Map<String, Object>) invocation.get("safeParameters");
            safeParameters.put(field, "unsafe");

            assertThatThrownBy(() -> codec.decodeInvocation(invocation))
                    .as(field)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void completionRejectsCallbackTokenAndUnknownFields() {
        Map<String, Object> completion = Map.ofEntries(
                Map.entry("contractVersion", "file-parse-stage/v3"),
                Map.entry("invocationCode", "fp-1001"),
                Map.entry("requestId", "8001"),
                Map.entry("stageCode", "PREPROCESS"),
                Map.entry("stageAttempt", 1),
                Map.entry("status", "SUCCEEDED"),
                Map.entry("completedArtifacts", List.of()),
                Map.entry("outputDigest", "sha256:" + CHECKSUM),
                Map.entry("safePayload", Map.of()),
                Map.entry("safeMetrics", Map.of()),
                Map.entry("callbackToken", "secret")
        );

        assertThatThrownBy(() -> codec.decodeCompletion(completion))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown completion field");
    }

    @Test
    void completionRejectsDuplicateArtifactUploadRefs() {
        Map<String, Object> artifact = Map.of(
                "fileCode", "file-output-1",
                "artifactRole", "PREPROCESS_PAGE",
                "contentType", "image/png",
                "sizeBytes", 128,
                "checksumSha256", CHECKSUM
        );
        Map<String, Object> completion = Map.of(
                "contractVersion", "file-parse-stage/v3",
                "invocationCode", "fp-1001",
                "requestId", "8001",
                "stageCode", "PREPROCESS",
                "stageAttempt", 1,
                "status", "SUCCEEDED",
                "completedArtifacts", List.of(artifact, artifact),
                "outputDigest", "sha256:" + CHECKSUM,
                "safePayload", Map.of(),
                "safeMetrics", Map.of()
        );

        assertThatThrownBy(() -> codec.decodeCompletion(completion))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate fileCode");
    }

    @Test
    void completionRoundTripsSafeFailureWithoutArtifactUrls() {
        StageCompletion completion = StageCompletion.failed(
                "fp-1001",
                8001L,
                FileParseStageCode.PREPROCESS,
                1,
                new FileParseSafeError("REMOTE_TIMEOUT", "remote function timed out", true),
                Map.of("durationMs", 300000)
        );

        Map<String, Object> json = codec.encodeCompletion(completion);
        StageCompletion decoded = codec.decodeCompletion(json);

        assertThat(decoded).isEqualTo(completion);
        assertThat(json.toString()).doesNotContain("https://");
    }

    @Test
    void completionAcceptsPartialSuccessWithCompletedArtifactSubset() {
        CompletedArtifactRef artifact = new CompletedArtifactRef(
                "file-output-1",
                "PREPROCESS_PAGE",
                "image/png",
                128,
                CHECKSUM
        );
        StageCompletion completion = new StageCompletion(
                "fp-1001",
                8001L,
                FileParseStageCode.PREPROCESS,
                1,
                FileParseStageOutcome.PARTIALLY_SUCCEEDED,
                List.of(artifact),
                FileParseStageCompletionArtifacts.aggregateOutputDigest(List.of(artifact)),
                Map.of("readyArtifactCount", 1),
                Map.of("warningCount", 1),
                null
        );

        Map<String, Object> json = codec.encodeCompletion(completion);
        StageCompletion decoded = codec.decodeCompletion(json);

        assertThat(decoded).isEqualTo(completion);
        assertThat(decoded.safeError()).isNull();
    }

    @Test
    void completionAcceptsWaitingConfirmationWithoutSafeError() {
        StageCompletion completion = new StageCompletion(
                "fp-1001",
                8001L,
                FileParseStageCode.PREPROCESS,
                1,
                FileParseStageOutcome.WAITING_CONFIRMATION,
                List.of(),
                "sha256:" + CHECKSUM,
                Map.of("checkpointId", "7001", "checkpointType", "MANUAL_CONTINUE"),
                Map.of("checkpointCount", 1),
                null
        );

        Map<String, Object> json = codec.encodeCompletion(completion);
        StageCompletion decoded = codec.decodeCompletion(json);

        assertThat(decoded).isEqualTo(completion);
        assertThat(decoded.safeError()).isNull();
    }

    private static StageInvocation invocation() {
        return new StageInvocation(
                "file-parse-stage/v3",
                7L,
                42L,
                8001L,
                9001L,
                2,
                FileParseStageCode.PREPROCESS,
                3,
                1,
                "fp-1001",
                "builtin.document-preprocess",
                "1",
                "sha256:" + CHECKSUM,
                NOW,
                DEADLINE,
                new FileParseResourceProfile(20, 64, 20L * 1024L * 1024L, 5L * 60L),
                Map.of("profileCode", "generic-document"),
                List.of(new StageInputArtifactRef(
                        "file-input-1",
                        "ORIGINAL",
                        "input.pdf",
                        "application/pdf",
                        4096,
                        CHECKSUM,
                        URI.create("https://files.example.test/read"),
                        Map.of("Authorization", "Bearer read-upload"),
                        DEADLINE
                )),
                List.of(new FileParseOutputUpload(
                        "file-output-1",
                        "PREPROCESS_PAGE",
                        URI.create("https://files.example.test/upload"),
                        "PUT",
                        Map.of("Authorization", "Bearer upload-upload"),
                        List.of("image/png"),
                        1024L * 1024L,
                        DEADLINE
                )),
                writebackContract()
        );
    }

    private static Map<String, Object> v2InvocationJson() {
        Map<String, Object> invocation = new java.util.LinkedHashMap<>();
        invocation.put("contractVersion", "file-parse-stage/v3");
        invocation.put("tenantId", "7");
        invocation.put("sourceAppId", "42");
        invocation.put("requestId", "8001");
        invocation.put("asyncJobId", "9001");
        invocation.put("jobAttempt", 2);
        invocation.put("stageCode", "PREPROCESS");
        invocation.put("stageOrder", 3);
        invocation.put("stageAttempt", 1);
        invocation.put("invocationCode", "fp-1001");
        invocation.put("processorCode", "builtin.document-preprocess");
        invocation.put("processorVersion", "1");
        invocation.put("inputDigest", "sha256:" + CHECKSUM);
        invocation.put("issuedAt", NOW.toString());
        invocation.put("deadlineAt", DEADLINE.toString());
        invocation.put("resourceProfile", Map.of(
                "maximumPages", 20,
                "maximumArtifacts", 64,
                "maximumBytes", 20L * 1024L * 1024L,
                "timeoutSeconds", 5L * 60L
        ));
        invocation.put("safeParameters", new java.util.LinkedHashMap<>(Map.of("profileCode", "generic-document")));
        invocation.put("inputArtifacts", List.of(
                Map.of(
                        "fileCode", "file-input-1",
                        "artifactRole", "INPUT",
                        "safeFilename", "input.pdf",
                        "contentType", "application/pdf",
                        "sizeBytes", 4096,
                        "checksumSha256", CHECKSUM,
                        "downloadUrl", "https://files.example.test/read-1",
                        "downloadHeaders", Map.of(),
                        "expiresAt", DEADLINE.toString()
                ),
                Map.of(
                        "fileCode", "file-input-2",
                        "artifactRole", "PREPROCESS_PAGE",
                        "safeFilename", "page-1.png",
                        "contentType", "image/png",
                        "sizeBytes", 2048,
                        "checksumSha256", CHECKSUM,
                        "downloadUrl", "https://files.example.test/read-2",
                        "downloadHeaders", Map.of(),
                        "expiresAt", DEADLINE.toString()
                )
        ));
        invocation.put("outputUploads", List.of(
                Map.ofEntries(
                        Map.entry("fileCode", "file-output-1"),
                        Map.entry("artifactRole", "PREPROCESS_PAGE"),
                        Map.entry("uploadUrl", "https://files.example.test/upload-1"),
                        Map.entry("method", "PUT"),
                        Map.entry("uploadHeaders", Map.of()),
                        Map.entry("allowedContentTypes", List.of("image/png")),
                        Map.entry("maximumBytes", 1024L * 1024L),
                        Map.entry("required", false),
                        Map.entry("slotCode", "preprocess-page-1"),
                        Map.entry("expiresAt", DEADLINE.toString())
                ),
                Map.ofEntries(
                        Map.entry("fileCode", "file-output-2"),
                        Map.entry("artifactRole", "EXTRACTED_JSON"),
                        Map.entry("uploadUrl", "https://files.example.test/upload-2"),
                        Map.entry("method", "PUT"),
                        Map.entry("uploadHeaders", Map.of()),
                        Map.entry("allowedContentTypes", List.of("application/json")),
                        Map.entry("maximumBytes", 1024L * 1024L),
                        Map.entry("required", true),
                        Map.entry("slotCode", "extracted-json"),
                        Map.entry("expiresAt", DEADLINE.toString())
                )
        ));
        invocation.put("writeback", writebackContract());
        return invocation;
    }

    private static Map<String, Object> writebackContract() {
        return Map.of(
                "progress", Map.of("operation", "PROGRESS", "method", "PATCH", "path", "/progress"),
                "stepResult", Map.of("operation", "STEP_RESULT", "method", "PUT", "path", "/steps/{stepName}/result"),
                "completion", Map.of("operation", "RESULT", "method", "PUT", "path", "/result")
        );
    }
}
