package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseMultimodalAiResult;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentMultimodalAiExtractProcessorTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-09-01T00:00:00Z");
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void originalManagedRawOutputKeepsItsBytesAndKeyAcrossGovernedReplay() throws Exception {
        var ai = mock(FileParseMultimodalAiService.class);
        var output = OBJECT_MAPPER.readTree("{\"answer\":\"ok\",\"amount\":1.25}");
        var first = OBJECT_MAPPER.readTree("{\"safeMetrics\":{\"idempotent\":false,\"promptTokens\":4},\"output\":{\"answer\":\"ok\",\"amount\":1.25}}");
        var replay = OBJECT_MAPPER.readTree("{\"output\":{\"amount\":1.25,\"answer\":\"ok\"},\"safeMetrics\":{\"promptTokens\":4,\"idempotent\":true}}");
        when(ai.acceptsFormalOutput(any())).thenReturn(true);
        when(ai.executeFormal(any(), any())).thenReturn(
                new FileParseMultimodalAiResult(9001L, null, output, false, 4, 1, Map.of(), first),
                new FileParseMultimodalAiResult(9001L, null, output, true, 4, 1, Map.of(), replay));
        var artifactPort = new CapturingArtifactPort();
        artifactPort.formal = true;
        var processor = new DocumentMultimodalAiExtractProcessor(ai, DocumentMultimodalAiExtractProcessorTest::securityContext,
                artifactPort, OBJECT_MAPPER);
        var parameters = Map.<String, Object>of("aiUseCaseCode", "file-parse.generic-multimodal-v1",
                "outputSchema", OBJECT_MAPPER.createObjectNode().put("type", "object"));
        var storage = new io.saasforge.fileparsing.core.stage.FileParseStorageProof(7L, 11L, 301L, 0,
                501L, 1, NOW, new io.saasforge.fileparsing.core.stage.FileParseStorageProof.PreparedStage(701L, 0));
        for (int attempt = 0; attempt < 2; attempt++) {
            var base = context(new CapturingWriter(), parameters);
            processor.execute(new FileParseProcessorContext(base.tenantId(), base.sourceAppId(), base.requestId(),
                    base.stageCode(), base.safeInputs(), base.safeParameters(), base.workspace(), base.workspaceWriter(),
                    base.stageReceiptId(), storage));
        }

        var original = artifactPort.stored.get(0);
        var retried = artifactPort.stored.get(2);
        assertThat(retried.idempotencyKey()).isEqualTo(original.idempotencyKey());
        assertThat(retried.bytes()).containsExactly(original.bytes());
    }

    @Test
    void keepsEachConfirmedGroupInASaaSForgeOwnedEnvelopeWithoutMutatingBusinessPayload() throws Exception {
        var ai = mock(FileParseMultimodalAiService.class);
        var payload = OBJECT_MAPPER.readTree("{\"invoices\":[{\"invoiceNumber\":\"INV\"}]}");
        when(ai.execute(any())).thenReturn(new FileParseMultimodalAiResult(9001L, "provider", payload, false, 1, 1, Map.of(), payload));
        var original = workspace();
        var workspace = new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(requestSnapshot(), List.of(), original.artifacts(),
                List.of(group(301L, 0, FileParseGroupState.CONFIRMED), group(302L, 1, FileParseGroupState.CONFIRMED)),
                original.groupItems(), List.of(), List.of(), Optional.empty());
        var processor = new DocumentMultimodalAiExtractProcessor(ai, DocumentMultimodalAiExtractProcessorTest::securityContext,
                new CapturingArtifactPort(), OBJECT_MAPPER);
        var result = processor.execute(new FileParseProcessorContext(7L, 11L, 301L, FileParseStageCode.EXTRACT, Map.of(),
                Map.of("aiUseCaseCode", "file-parse.generic-multimodal-v1",
                        "outputSchema", OBJECT_MAPPER.createObjectNode().put("type", "object")),
                workspace, new CapturingWriter(), 701L));
        JsonNode groups = OBJECT_MAPPER.valueToTree(result.safePayload().get("extractedCandidateGroups"));
        assertThat(groups).hasSize(2);
        assertThat(groups.get(0).path("groupId").asText()).isEqualTo("301");
        assertThat(groups.get(1).path("groupId").asText()).isEqualTo("302");
        assertThat(groups.get(0).path("candidate")).isEqualTo(payload);
        assertThat(groups.get(1).path("candidate")).isEqualTo(payload);
        assertThat(groups.toString()).doesNotContain("_fileParseGroupId", "artifactId", "fileCode", "groupPageNumber");
    }

    @Test
    void extractsConfirmedGroupsWithOrderedPreprocessedPagesAndLeavesCandidateCreationToBuildStage() throws Exception {
        FileParseMultimodalAiService aiService = mock(FileParseMultimodalAiService.class);
        JsonNode output = OBJECT_MAPPER.readTree("{\"documentType\":\"generic\",\"total\":\"100.00\"}");
        JsonNode rawResponse = OBJECT_MAPPER.readTree("{\"providerRequestId\":\"provider-1\",\"output\":{\"documentType\":\"generic\"}}");
        when(aiService.execute(any(ExecuteFileParseMultimodalAiCommand.class)))
                .thenReturn(new FileParseMultimodalAiResult(
                        9001L,
                        "provider-1",
                        output,
                        false,
                        120,
                        30,
                        Map.of("promptTokens", 120, "completionTokens", 30),
                        rawResponse
                ));
        CapturingArtifactPort artifactPort = new CapturingArtifactPort();
        CapturingWriter writer = new CapturingWriter();
        DocumentMultimodalAiExtractProcessor processor = new DocumentMultimodalAiExtractProcessor(
                aiService,
                DocumentMultimodalAiExtractProcessorTest::securityContext,
                artifactPort,
                OBJECT_MAPPER
        );
        JsonNode outputSchema = OBJECT_MAPPER.readTree("{\"type\":\"object\",\"additionalProperties\":true}");

        FileParseProcessorResult result = processor.execute(context(writer, Map.of(
                "aiUseCaseCode", "file-parse.generic-multimodal-v1",
                "contextVariables", Map.of("locale", "zh-HK", "documentFamily", "financial"),
                "outputSchema", outputSchema
        )));

        assertThat(result.createdArtifactIds()).hasSize(2);
        assertThat(result.createdCandidateItemIds()).isEmpty();
        assertThat(result.safePayload())
                .containsEntry("aiUseCaseCode", "file-parse.generic-multimodal-v1")
                .containsEntry("processedGroupCount", 1)
                .doesNotContainKeys("prompt", "model", "provider", "endpoint", "secret", "token");
        JsonNode extractedGroups = OBJECT_MAPPER.valueToTree(result.safePayload().get("extractedCandidateGroups"));
        JsonNode expectedGroups = OBJECT_MAPPER.valueToTree(
                List.of(Map.of("groupId", "301", "candidate", output)));
        assertThat(extractedGroups).isEqualTo(expectedGroups);
        assertThat(result.safePayload().toString()).doesNotContain("https://signed.internal");
        assertThat(writer.artifactWrites)
                .extracting(FileParseArtifactWrite::artifactRole)
                .containsExactly(FileParseArtifactRole.AI_RAW, FileParseArtifactRole.EXTRACTED_JSON);
        assertThat(writer.artifactWrites).allSatisfy(artifact -> assertThat(artifact.restricted()).isTrue());
        assertThat(writer.candidateWrites).isEmpty();
        assertThat(artifactPort.stored)
                .extracting(StoreFileParseArtifactCommand::artifactRole)
                .containsExactly(FileParseArtifactRole.AI_RAW, FileParseArtifactRole.EXTRACTED_JSON);

        ArgumentCaptor<ExecuteFileParseMultimodalAiCommand> commandCaptor =
                ArgumentCaptor.forClass(ExecuteFileParseMultimodalAiCommand.class);
        verify(aiService).execute(commandCaptor.capture());
        ExecuteFileParseMultimodalAiCommand command = commandCaptor.getValue();
        assertThat(command.context().appId()).isEqualTo(11L);
        assertThat(command.groupId()).isEqualTo(301L);
        assertThat(command.aiUseCaseCode()).isEqualTo("file-parse.generic-multimodal-v1");
        assertThat(command.orderedArtifacts()).extracting(FileParseArtifact::artifactId)
                .containsExactly(202L, 201L);
        assertThat(command.outputSchema()).isEqualTo(outputSchema);
        assertThat(command.contextVariables()).containsEntry("locale", "zh-HK");
        assertThat(command.idempotencyKey())
                .startsWith("file-parse-multimodal-ai:7:11:301:301:file-parse.generic-multimodal-v1:")
                .doesNotContain("https://signed.internal");
    }

    @Test
    void requiresAiUseCaseCodeAndOutputSchema() {
        DocumentMultimodalAiExtractProcessor processor = new DocumentMultimodalAiExtractProcessor(
                mock(FileParseMultimodalAiService.class),
                DocumentMultimodalAiExtractProcessorTest::securityContext,
                new CapturingArtifactPort(),
                OBJECT_MAPPER
        );

        assertThatThrownBy(() -> processor.execute(context(new CapturingWriter(), Map.of(
                "contextVariables", Map.of(),
                "outputSchema", OBJECT_MAPPER.createObjectNode().put("type", "object")
        ))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("aiUseCaseCode");
        assertThatThrownBy(() -> processor.execute(context(new CapturingWriter(), Map.of(
                "aiUseCaseCode", "file-parse.generic-multimodal-v1"
        ))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outputSchema");
    }

    @Test
    void descriptorDeclaresGenericMultimodalExtractContract() {
        DocumentMultimodalAiExtractProcessor processor = new DocumentMultimodalAiExtractProcessor(
                mock(FileParseMultimodalAiService.class),
                DocumentMultimodalAiExtractProcessorTest::securityContext,
                new CapturingArtifactPort(),
                OBJECT_MAPPER
        );

        assertThat(processor.processorCode()).isEqualTo("builtin.document-multimodal-ai-extract-v1");
        assertThat(processor.processorVersion()).isEqualTo("1");
        assertThat(processor.stageCode()).isEqualTo(FileParseStageCode.EXTRACT);
        assertThat(processor.allowedTargets()).containsExactly(FileParseExecutionTarget.IN_PROCESS);
        assertThat(processor.descriptor().mayCreateCandidateItems()).isFalse();
        assertThat(processor.descriptor().inputArtifactRoles()).containsExactly(FileParseArtifactRole.PREPROCESS_PAGE);
        assertThat(processor.descriptor().outputArtifactRoles())
                .containsExactlyInAnyOrder(FileParseArtifactRole.AI_RAW, FileParseArtifactRole.EXTRACTED_JSON);
        assertThat(processor.descriptor().safeParameterSchema().path("additionalProperties").asBoolean()).isFalse();
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("aiUseCaseCode")).isTrue();
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("contextVariables")).isTrue();
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("candidateArrayField")).isFalse();
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("candidateSourceRefsField")).isFalse();
    }

    private static FileParseProcessorContext context(CapturingWriter writer, Map<String, Object> safeParameters) {
        return new FileParseProcessorContext(
                7L,
                11L,
                301L,
                FileParseStageCode.EXTRACT,
                Map.of(),
                safeParameters,
                workspace(),
                writer,
                701L
        );
    }

    private static io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace workspace() {
        return new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(
                requestSnapshot(),
                List.of(),
                List.of(pageArtifact(201L, 0), pageArtifact(202L, 1), pageArtifact(203L, 2)),
                List.of(
                        group(301L, 0, FileParseGroupState.CONFIRMED),
                        group(302L, 1, FileParseGroupState.DRAFT)
                ),
                List.of(
                        groupItem(3101L, 301L, 201L, 1),
                        groupItem(3102L, 301L, 202L, 0),
                        groupItem(3103L, 302L, 203L, 0)
                ),
                List.of(),
                List.of(),
                Optional.empty()
        );
    }

    private static FileParseRequestSnapshot requestSnapshot() {
        return new FileParseRequestSnapshot(
                301L,
                7L,
                11L,
                101L,
                201L,
                "generic-document",
                "generic-handler",
                "F001",
                DIGEST,
                "GENERIC_REF",
                "9001",
                7001L,
                "idem-1",
                FileParseSubmissionMode.MULTI_FILE,
                null,
                1,
                1,
                1,
                1,
                0,
                1,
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

    private static FileParseArtifact pageArtifact(Long artifactId, int pageIndex) {
        return new FileParseArtifact(
                artifactId,
                7L,
                11L,
                301L,
                1001L,
                6001L,
                FileParseArtifactRole.PREPROCESS_PAGE,
                "PAGE-" + artifactId,
                "image/png",
                100L,
                DIGEST,
                pageIndex,
                String.valueOf(pageIndex + 1),
                1200,
                1600,
                true,
                true,
                Map.of("pageIndex", pageIndex),
                "SYSTEM",
                null,
                "stage:preprocess",
                NOW
        );
    }

    private static FileParseGroup group(Long groupId, int groupOrder, FileParseGroupState state) {
        return new FileParseGroup(
                groupId,
                7L,
                11L,
                301L,
                "group-" + groupId,
                "document",
                groupOrder,
                state,
                BigDecimal.ONE,
                Map.of("title", "group-" + groupId),
                0L,
                "SYSTEM",
                null,
                "stage:group",
                NOW,
                "SYSTEM",
                null,
                "stage:group",
                NOW
        );
    }

    private static FileParseGroupItem groupItem(Long groupItemId, Long groupId, Long artifactId, int itemOrder) {
        return new FileParseGroupItem(
                groupItemId,
                7L,
                11L,
                301L,
                groupId,
                artifactId,
                itemOrder,
                FileParseGroupItemRole.PAGE,
                "SYSTEM",
                null,
                "stage:group",
                NOW
        );
    }

    private static SecurityContext securityContext(FileParseProcessorContext context) {
        return new SecurityContext(
                new TenantContext(context.tenantId(), "tenant-" + context.tenantId(), "TCSP", "Tenant", 0L),
                new AppContext(context.sourceAppId(), "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 100L, "file parse ai executor", "INTERNAL"),
                Set.of("OPS"),
                Set.of("ai:use-case:invoke-sensitive"),
                List.of(),
                "trace-file-parse-ai"
        );
    }

    private static final class CapturingArtifactPort implements FileParseArtifactPort {

        private final List<StoreFileParseArtifactCommand> stored = new ArrayList<>();
        private boolean formal;

        @Override public boolean supportsFormalAiOutput() { return formal; }

        @Override
        public StoredFileParseArtifact storeFormalAiOutput(StoreFileParseArtifactCommand command,
                java.util.function.Consumer<StoredFileParseArtifact> publish) {
            var file = storeArtifact(command);
            publish.accept(file);
            return file;
        }

        @Override
        public ResolvedFileParseInputArtifact resolveInput(ResolveFileParseInputArtifactCommand command) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public FileParseArtifactContent readContent(ReadFileParseArtifactContentCommand command) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public StoredFileParseArtifact storeArtifact(StoreFileParseArtifactCommand command) {
            stored.add(command);
            int sequence = stored.size();
            return new StoredFileParseArtifact(
                    "AI-ARTIFACT-" + sequence,
                    "ai-artifact-" + sequence + ".json",
                    command.contentType(),
                    command.bytes().length,
                    DIGEST
            );
        }
    }

    private static final class CapturingWriter implements FileParseWorkspaceWriter {

        private final List<FileParseArtifactWrite> artifactWrites = new ArrayList<>();
        private final Map<String, FileParseArtifact> formalOutputs = new java.util.HashMap<>();
        private final List<FileParseCandidateItemWrite> candidateWrites = new ArrayList<>();
        private long nextId = 8001L;

        @Override
        public FileParseInputItem addInputItem(FileParseInputItemWrite command) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public FileParseArtifact addArtifact(FileParseArtifactWrite command) {
            artifactWrites.add(command);
            return new FileParseArtifact(
                    nextId++,
                    command.tenantId(),
                    command.sourceAppId(),
                    command.requestId(),
                    command.inputItemId(),
                    command.stageReceiptId(),
                    command.artifactRole(),
                    command.fileCode(),
                    command.contentType(),
                    command.sizeBytes(),
                    command.checksumSha256(),
                    command.pageIndex(),
                    command.pageLabel(),
                    command.width(),
                    command.height(),
                    command.groupable(),
                    command.restricted(),
                    command.safeSummary(),
                    command.producedByType(),
                    command.producedById(),
                    command.producedByRef(),
                    NOW
            );
        }

        @Override public FileParseArtifact addFormalAiOutput(FileParseArtifactWrite command, FormalFileParseAiOutput proof) {
            var artifact = addArtifact(command);
            formalOutputs.put(artifact.fileCode(), artifact);
            return artifact;
        }

        @Override public FileParseArtifact requireFormalAiOutput(String fileCode, FormalFileParseAiOutput proof) {
            return formalOutputs.get(fileCode);
        }

        @Override
        public FileParseArtifactRelation addArtifactRelation(io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite command) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public FileParseCandidateItem addCandidateItem(FileParseCandidateItemWrite command) {
            candidateWrites.add(command);
            return new FileParseCandidateItem(
                    nextId++,
                    command.tenantId(),
                    command.sourceAppId(),
                    command.requestId(),
                    command.profileVersionId(),
                    command.resultId(),
                    command.groupId(),
                    command.itemCode(),
                    command.schemaVersion(),
                    command.candidatePayload(),
                    command.candidateDigest(),
                    command.qualityScore(),
                    command.issueCount(),
                    command.blockingIssueCount(),
                    command.state(),
                    command.safeSummary(),
                    0L,
                    command.actorType(),
                    command.actorId(),
                    command.actorRef(),
                    NOW,
                    command.actorType(),
                    command.actorId(),
                    command.actorRef(),
                    NOW,
                    null
            );
        }

        @Override
        public FileParseIssue addIssue(FileParseIssueWrite command) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public FileParseCheckpoint openCheckpoint(io.saasforge.fileparsing.core.stage.FileParseCheckpointWrite command) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public io.saasforge.fileparsing.core.workspace.FileParseGroup upsertGroup(io.saasforge.fileparsing.core.stage.FileParseGroupWrite command) {
            throw new AssertionError("Unused repository capability: upsertGroup");
        }

        @Override
        public void replaceGroupItems(io.saasforge.fileparsing.core.stage.FileParseGroupItemsWrite command) {
            throw new AssertionError("Unused repository capability: replaceGroupItems");
        }
}
}
