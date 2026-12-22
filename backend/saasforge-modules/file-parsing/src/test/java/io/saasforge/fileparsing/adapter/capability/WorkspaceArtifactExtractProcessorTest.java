package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceArtifactExtractProcessorTest {

    private static final Instant NOW = Instant.parse("2026-09-01T10:00:00Z");
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void extractsConfirmedGroupsFromWorkspaceArtifactsWithoutBusinessRules() {
        CapturingArtifactPort artifactPort = new CapturingArtifactPort();
        artifactPort.seedText("native-text-1", "Invoice total 128.00\nCustomer: Ada Trading Limited");
        WorkspaceArtifactExtractProcessor processor = new WorkspaceArtifactExtractProcessor(artifactPort);

        FileParseProcessorResult result = processor.execute(context(Map.of(
                "schemaVersion", "debug.v1",
                "qualityScore", 88,
                "nativeTextMaxChars", 18
        )));

        assertThat(result.safePayload())
                .containsEntry("schemaVersion", "debug.v1")
                .containsEntry("qualityScore", 88)
                .doesNotContainKeys("inputFileUrl", "fileUrl", "preprocessedFileUrl");
        assertThat(result.safePayload().toString()).doesNotContain("https://signed.internal");
        @SuppressWarnings("unchecked")
        Map<String, Object> candidate = (Map<String, Object>) result.safePayload().get("extractedCandidate");
        assertThat(candidate)
                .containsEntry("requestId", "301")
                .containsEntry("profileCode", "generic-document")
                .containsEntry("extractedBy", "builtin.workspace-artifact-extract");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>) candidate.get("groups");
        assertThat(groups).singleElement().satisfies(group -> {
            assertThat(group).containsEntry("groupCode", "group-1");
            assertThat(group).containsEntry("artifactCount", 2);
            assertThat(group).containsEntry("nativeTextPreview", "Invoice total 128.");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> artifacts = (List<Map<String, Object>>) group.get("artifacts");
            assertThat(artifacts)
                    .extracting(artifact -> artifact.get("artifactId"))
                    .containsExactly("202", "201");
        });
        assertThat(artifactPort.readCommands)
                .extracting(ReadFileParseArtifactContentCommand::fileCode)
                .containsExactly("native-text-1");
    }

    @Test
    void extractsUngroupedWorkspaceArtifactsWhenNoGroupWasConfirmed() {
        CapturingArtifactPort artifactPort = new CapturingArtifactPort();
        artifactPort.seedText("native-text-1", "Native text from unconfirmed preprocessing.");
        WorkspaceArtifactExtractProcessor processor = new WorkspaceArtifactExtractProcessor(artifactPort);

        FileParseProcessorResult result = processor.execute(context(
                Map.of("nativeTextMaxChars", 64),
                workspaceWithoutConfirmedGroups()
        ));

        @SuppressWarnings("unchecked")
        Map<String, Object> candidate = (Map<String, Object>) result.safePayload().get("extractedCandidate");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>) candidate.get("groups");
        assertThat(groups).singleElement().satisfies(group -> {
            assertThat(group)
                    .containsEntry("groupId", null)
                    .containsEntry("groupCode", "ungrouped")
                    .containsEntry("artifactCount", 2)
                    .containsEntry("nativeTextPreview", "Native text from unconfirmed preprocessing.");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> artifacts = (List<Map<String, Object>>) group.get("artifacts");
            assertThat(artifacts)
                    .extracting(artifact -> artifact.get("artifactId"))
                    .containsExactly("201", "202");
            assertThat(artifacts.get(0)).containsEntry("width", null);
            assertThat(artifacts.get(0)).containsEntry("height", null);
        });
        assertThat(artifactPort.readCommands)
                .extracting(ReadFileParseArtifactContentCommand::fileCode)
                .containsExactly("native-text-1");
    }

    @Test
    void descriptorDeclaresGenericWorkspaceExtractContract() {
        WorkspaceArtifactExtractProcessor processor = new WorkspaceArtifactExtractProcessor(new CapturingArtifactPort());

        assertThat(processor.processorCode()).isEqualTo("builtin.workspace-artifact-extract");
        assertThat(processor.processorVersion()).isEqualTo("1");
        assertThat(processor.stageCode()).isEqualTo(FileParseStageCode.EXTRACT);
        assertThat(processor.allowedTargets()).containsExactly(FileParseExecutionTarget.IN_PROCESS);
        assertThat(processor.descriptor().inputArtifactRoles()).containsExactly(FileParseArtifactRole.PREPROCESS_PAGE);
        assertThat(processor.descriptor().outputArtifactRoles()).containsExactly(FileParseArtifactRole.EXTRACTED_JSON);
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("nativeTextMaxChars")).isTrue();
    }

    private static FileParseProcessorContext context(Map<String, Object> safeParameters) {
        return context(safeParameters, workspace());
    }

    private static FileParseProcessorContext context(
            Map<String, Object> safeParameters,
            FileParseStageWorkspace workspace
    ) {
        return new FileParseProcessorContext(
                7L,
                1L,
                301L,
                FileParseStageCode.EXTRACT,
                Map.of(
                        "profileCode", "generic-document",
                        "inputFileUrl", "https://signed.internal/input"
                ),
                safeParameters,
                workspace,
                null,
                701L
        );
    }

    private static FileParseStageWorkspace workspace() {
        return new FileParseStageWorkspace(
                requestSnapshot(),
                List.of(inputItem(1001L, 0)),
                List.of(
                        pageArtifact(201L, "page-1", 0),
                        pageArtifact(202L, "page-2", 1),
                        nativeTextArtifact(203L, "native-text-1")
                ),
                List.of(group()),
                List.of(
                        groupItem(3101L, 301L, 202L, 0),
                        groupItem(3102L, 301L, 201L, 1)
                ),
                List.of(),
                List.of(),
                Optional.empty()
        );
    }

    private static FileParseStageWorkspace workspaceWithoutConfirmedGroups() {
        return new FileParseStageWorkspace(
                requestSnapshot(),
                List.of(inputItem(1001L, 0)),
                List.of(
                        pageArtifact(201L, "page-1", 0, null, null),
                        pageArtifact(202L, "page-2", 1),
                        nativeTextArtifact(203L, "native-text-1")
                ),
                List.of(new FileParseGroup(
                        301L,
                        7L,
                        1L,
                        301L,
                        "group-1",
                        "document",
                        0,
                        FileParseGroupState.DRAFT,
                        BigDecimal.ONE,
                        Map.of("title", "group-1"),
                        0L,
                        "SYSTEM",
                        null,
                        "stage:preprocess",
                        NOW,
                        "SYSTEM",
                        null,
                        "stage:preprocess",
                        NOW
                )),
                List.of(),
                List.of(),
                List.of(),
                Optional.empty()
        );
    }

    private static FileParseRequestSnapshot requestSnapshot() {
        return new FileParseRequestSnapshot(
                301L,
                7L,
                1L,
                101L,
                201L,
                "generic-document",
                "file-parsing.demo-batch-v1",
                "F001",
                DIGEST,
                "FILE_PARSE_DEMO_BATCH",
                "demo-1",
                401L,
                "idem-1",
                FileParseSubmissionMode.MULTI_FILE,
                FileParseStageCode.EXTRACT,
                1,
                3,
                1,
                1,
                0,
                0,
                FileParseRequestStatus.PROCESSING,
                "SYS_USER",
                501L,
                NOW,
                null,
                null,
                null,
                0L
        );
    }

    private static FileParseInputItem inputItem(Long inputItemId, int itemOrder) {
        return new FileParseInputItem(
                inputItemId,
                7L,
                1L,
                301L,
                null,
                FileParseInputSourceKind.BOUND_FILE,
                "F001",
                "client-1",
                "input.png",
                "image/png",
                100L,
                DIGEST,
                null,
                itemOrder,
                FileParseInputItemState.PENDING,
                Map.of(),
                "SYS_USER",
                501L,
                NOW
        );
    }

    private static FileParseArtifact pageArtifact(Long artifactId, String fileCode, int pageIndex) {
        return pageArtifact(artifactId, fileCode, pageIndex, 1200, 1600);
    }

    private static FileParseArtifact pageArtifact(
            Long artifactId,
            String fileCode,
            int pageIndex,
            Integer width,
            Integer height
    ) {
        return new FileParseArtifact(
                artifactId,
                7L,
                1L,
                301L,
                1001L,
                601L,
                FileParseArtifactRole.PREPROCESS_PAGE,
                fileCode,
                "image/png",
                100L,
                DIGEST,
                pageIndex,
                "page-" + (pageIndex + 1),
                width,
                height,
                true,
                true,
                Map.of("fileUrl", "https://signed.internal/page-" + pageIndex),
                "SYSTEM",
                null,
                "stage:preprocess",
                NOW
        );
    }

    private static FileParseArtifact nativeTextArtifact(Long artifactId, String fileCode) {
        return new FileParseArtifact(
                artifactId,
                7L,
                1L,
                301L,
                1001L,
                601L,
                FileParseArtifactRole.NATIVE_TEXT,
                fileCode,
                "text/plain",
                48L,
                DIGEST,
                null,
                null,
                null,
                null,
                false,
                false,
                Map.of("textLength", 48),
                "SYSTEM",
                null,
                "stage:preprocess",
                NOW
        );
    }

    private static FileParseGroup group() {
        return new FileParseGroup(
                301L,
                7L,
                1L,
                301L,
                "group-1",
                "document",
                0,
                FileParseGroupState.CONFIRMED,
                BigDecimal.ONE,
                Map.of("title", "group-1"),
                0L,
                "SYSTEM",
                null,
                "stage:preprocess",
                NOW,
                "SYS_USER",
                501L,
                null,
                NOW
        );
    }

    private static FileParseGroupItem groupItem(Long groupItemId, Long groupId, Long artifactId, int itemOrder) {
        return new FileParseGroupItem(
                groupItemId,
                7L,
                1L,
                301L,
                groupId,
                artifactId,
                itemOrder,
                FileParseGroupItemRole.PAGE,
                "SYS_USER",
                501L,
                null,
                NOW
        );
    }

    private static final class CapturingArtifactPort implements FileParseArtifactPort {

        private final List<ReadFileParseArtifactContentCommand> readCommands = new ArrayList<>();
        private String text = "";

        void seedText(String fileCode, String text) {
            this.text = text;
        }

        @Override
        public ResolvedFileParseInputArtifact resolveInput(ResolveFileParseInputArtifactCommand command) {
            throw new AssertionError("not used");
        }

        @Override
        public FileParseArtifactContent readContent(ReadFileParseArtifactContentCommand command) {
            readCommands.add(command);
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            return new FileParseArtifactContent(
                    command.fileCode(),
                    command.fileCode() + ".txt",
                    "text/plain",
                    bytes.length,
                    DIGEST,
                    bytes
            );
        }

        @Override
        public StoredFileParseArtifact storeArtifact(StoreFileParseArtifactCommand command) {
            throw new AssertionError("not used");
        }
    }
}
