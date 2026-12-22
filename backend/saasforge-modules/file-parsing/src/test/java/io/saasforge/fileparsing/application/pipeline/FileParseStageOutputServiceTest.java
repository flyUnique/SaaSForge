package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.StageOutputMemory;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseStageOutputServiceTest {
    @Test
    void registersRemoteOutputInWorkspaceAndReadsActualCandidateOutsideTransaction() {
        var outputs = new FileParseStageOutputService(new Memory(), new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()), new tools.jackson.databind.json.JsonMapper());
        var persisted = new java.util.ArrayList<io.saasforge.fileparsing.core.workspace.FileParseArtifact>();
        var artifacts = new io.saasforge.fileparsing.port.FileParseArtifactRepository() {
            @Override public void save(io.saasforge.fileparsing.core.workspace.FileParseArtifact artifact) { persisted.add(artifact); }
            @Override public List<io.saasforge.fileparsing.core.workspace.FileParseArtifact> findByRequestId(Long tenant, Long app, Long request) {
                return persisted.stream().filter(value -> value.tenantId().equals(tenant) && value.sourceAppId().equals(app)
                        && value.requestId().equals(request)).toList();
            }
            @Override public List<io.saasforge.fileparsing.core.workspace.FileParseArtifact> findByRequestIds(
                    Long tenant, Long app, List<Long> requests) {
                return persisted.stream().filter(value -> value.tenantId().equals(tenant) && value.sourceAppId().equals(app)
                        && requests.contains(value.requestId())).toList();
            }
            @Override public List<io.saasforge.fileparsing.core.workspace.FileParseArtifact> findByRole(Long tenant, Long app, Long request,
                    io.saasforge.fileparsing.core.workspace.FileParseArtifactRole role) {
                return findByRequestId(tenant, app, request).stream().filter(value -> value.artifactRole() == role).toList();
            }
        };
        var writer = new FileParseStageWorkspaceWriter(artifacts,
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseArtifactRelationRepository.class),
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseInputItemRepository.class),
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseGroupRepository.class),
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseCandidateItemRepository.class),
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseIssueRepository.class),
                org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseCheckpointRepository.class),
                () -> 601L, java.time.Clock.systemUTC());
        Map<String, Object> refs = Map.of("upload-1", Map.of("fileCode", "remote-json", "artifactRole", "EXTRACTED_JSON",
                "contentType", "application/json", "sizeBytes", 20, "checksumSha256", "checksum"));
        outputs.registerArtifacts(7L, 11L, 301L, 501L, io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT, refs, writer);
        assertThat(artifacts.findByRequestId(7L, 11L, 301L)).singleElement().satisfies(artifact -> {
            assertThat(artifact.stageReceiptId()).isEqualTo(501L);
            assertThat(artifact.fileCode()).isEqualTo("remote-json");
            assertThat(artifact.restricted()).isTrue();
            assertThat(artifact.producedById()).isNull();
        });
        var content = org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class);
        org.mockito.Mockito.when(content.readContent(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            var command = (io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand) invocation.getArgument(0);
            assertThat(command.tenantId()).isEqualTo(7L);
            assertThat(command.sourceAppId()).isEqualTo(11L);
            assertThat(command.requestId()).isEqualTo(301L);
            return new io.saasforge.fileparsing.port.FileParseArtifactContent("remote-json", "remote.json", "application/json",
                    20, "checksum", "{\"name\":\"Private\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });
        var payload = outputs.hydrate(
                io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT, 7L, 11L, 301L,
                Map.of("businessHandlerCode", "generic"), refs, content);
        assertThat(new tools.jackson.databind.json.JsonMapper().valueToTree(payload.get("extractedCandidate")).path("name").asText()).isEqualTo("Private");
        assertThat(payload).containsEntry("businessHandlerCode", "generic");
    }

    @Test
    void storesCandidateSeparatelyWithoutExpiredAccessAndCannotOverwriteTrustedScope() {
        var receipts = new Memory();
        var outputs = new FileParseStageOutputService(receipts, new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()), new tools.jackson.databind.json.JsonMapper());
        var merged = outputs.merge(Map.of("sourceAppId", "11", "businessHandlerCode", "generic"),
                Map.of("sourceAppId", "12", "businessHandlerCode", "attacker",
                        "candidate", Map.of("name", "Private Name"), "inputFileUrl", "https://expired"));
        var stageOutput = outputs.snapshot(
                7L, 11L, 301L, 501L, 101L, FileParseStageCode.EXTRACT, 2, 1, merged);
        outputs.save(7L, 11L, 501L, 0, stageOutput);
        assertThat(merged).containsEntry("sourceAppId", "11").containsEntry("businessHandlerCode", "generic");
        assertThat(receipts.findStageOutput(7L, 11L, 501L).orElseThrow())
                .satisfies(output -> {
                    assertThat(output.payload()).contains("Private Name").doesNotContain("https://expired");
                    assertThat(output.safeContext()).doesNotContainKey("candidate");
                });
        assertThat(receipts.findStageOutput(7L, 12L, 501L)).isEmpty();
        assertThat(receipts.findStageOutput(8L, 11L, 501L)).isEmpty();
    }

    @Test
    void restoresDirectJsonButRejectsChangedPayloadAndAppContext() {
        var outputs = new FileParseStageOutputService(new Memory(),
                new io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec(new tools.jackson.databind.json.JsonMapper()), new tools.jackson.databind.json.JsonMapper());
        var output = outputs.snapshot(7L, 11L, 301L, 501L, 101L, FileParseStageCode.EXTRACT, 2L, 1,
                Map.of("candidate", Map.of("name", "Private Name")));
        var artifacts = org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class);
        assertThat(outputs.restore(receipt(11L, output.payload(), output), Map.of(), artifacts))
                .containsEntry("candidate", Map.of("name", "Private Name"));
        assertThatThrownBy(() -> outputs.restore(
                receipt(11L, output.payload().replace("Private Name", "Changed Name"), output), Map.of(), artifacts))
                .isInstanceOf(IllegalStateException.class).hasMessage("stage output digest does not match payload");
        assertThatThrownBy(() -> outputs.restore(receipt(12L, output.payload(), output), Map.of(), artifacts))
                .isInstanceOf(IllegalStateException.class).hasMessage("stage output scope does not match receipt");
    }

    private static FileParseStageReceiptSnapshot receipt(Long appId, String payload,
            io.saasforge.fileparsing.port.FileParseStageOutput output) {
        return new FileParseStageReceiptSnapshot(501L, 7L, appId, 301L, 401L, FileParseStageCode.EXTRACT, 1,
                "processor", "1", 1, 1, "stage-idempotency-key",
                io.saasforge.fileparsing.core.stage.FileParseExecutionTarget.IN_PROCESS, null,
                io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.SUCCEEDED,
                "input-digest", "output-digest", Map.of(), Map.of(), Map.of(), null, false, null,
                java.time.Instant.parse("2026-10-01T00:00:00Z"), null, null, 1L, 2L,
                payload, output.payloadDigest(), output.schemaVersion(), output.safeContext(), null);
    }

    private static final class Memory extends StageOutputMemory {
        @Override public void save(FileParseStageReceiptSnapshot receipt) { }
        @Override public List<FileParseStageReceiptSnapshot> claimDispatchPending(Long tenantId, Long appId, int limit) {
            return List.of();
        }
    }
}
