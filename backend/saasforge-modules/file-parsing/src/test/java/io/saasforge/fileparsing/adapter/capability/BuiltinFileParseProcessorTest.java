package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessIssue;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateContext;
import io.saasforge.fileparsing.core.business.FileParseCandidateDraft;
import io.saasforge.fileparsing.core.business.FileParseCandidateSourceReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseCandidateItemRepository;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseIssueRepository;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class BuiltinFileParseProcessorTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Test
    void inputValidateInspectsAllowedContentTypeAndDropsRawHeaderFromOutput() {
        BuiltinInputValidateProcessor processor = new BuiltinInputValidateProcessor(
                new FileParseInputAdapterRegistry(List.of(new ImageFileParseInputAdapter()))
        );

        FileParseProcessorResult result = processor.execute(context(
                FileParseStageCode.INPUT_VALIDATE,
                Map.of(
                        "inputContentType", "image/png",
                        "inputHeaderBase64", Base64.getEncoder().encodeToString(pngHeader(320, 200)),
                        "allowedContentTypes", Set.of("image/png"),
                        "maxBytes", 1024L,
                        "inputSizeBytes", 128L,
                        "maxPages", 1,
                        "maxPixelsPerPage", 100_000L
                )
        ));

        assertThat(result.safePayload())
                .containsEntry("inputContentType", "image/png")
                .containsEntry("inputPageCount", 1)
                .containsEntry("inputMaxPixelsPerPage", 64_000L)
                .containsEntry("inputLocallyProcessable", true)
                .doesNotContainKey("inputHeaderBase64");
    }

    @Test
    void inputValidateRejectsImagesThatExceedPixelPolicy() {
        BuiltinInputValidateProcessor processor = new BuiltinInputValidateProcessor(
                new FileParseInputAdapterRegistry(List.of(new ImageFileParseInputAdapter()))
        );

        assertThatThrownBy(() -> processor.execute(context(
                FileParseStageCode.INPUT_VALIDATE,
                Map.of(
                        "inputContentType", "image/png",
                        "inputHeaderBase64", Base64.getEncoder().encodeToString(pngHeader(500, 500)),
                        "allowedContentTypes", Set.of("image/png"),
                        "maxBytes", 1024L,
                        "inputSizeBytes", 128L,
                        "maxPages", 1,
                        "maxPixelsPerPage", 100_000L
                )
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("pixels");
    }

    @Test
    void inputValidateAppliesContentTypeSpecificSizePolicy() {
        BuiltinInputValidateProcessor processor = new BuiltinInputValidateProcessor(
                new FileParseInputAdapterRegistry(List.of(new ImageFileParseInputAdapter()))
        );

        assertThatThrownBy(() -> processor.execute(new FileParseProcessorContext(
                7L,
                1L,
                301L,
                FileParseStageCode.INPUT_VALIDATE,
                Map.of(
                        "inputContentType", "image/png",
                        "inputHeaderBase64", Base64.getEncoder().encodeToString(pngHeader(320, 200)),
                        "allowedContentTypes", Set.of("image/png"),
                        "maxBytes", 50L * 1024L * 1024L,
                        "inputSizeBytes", 10L * 1024L * 1024L + 1L,
                        "maxPages", 1,
                        "maxPixelsPerPage", 100_000L
                ),
                Map.of("maxBytesByContentType", Map.of("image/png", 10L * 1024L * 1024L))
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("input size exceeds profile policy");
    }

    @Test
    void inputValidateKeepsDefaultSizePolicyForContentTypesWithoutSpecificLimit() {
        BuiltinInputValidateProcessor processor = new BuiltinInputValidateProcessor(
                new FileParseInputAdapterRegistry(List.of(new PdfShallowFileParseInputAdapter()))
        );

        FileParseProcessorResult result = processor.execute(new FileParseProcessorContext(
                7L,
                1L,
                301L,
                FileParseStageCode.INPUT_VALIDATE,
                Map.of(
                        "inputContentType", "application/pdf",
                        "inputHeaderBase64", Base64.getEncoder()
                                .encodeToString("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII)),
                        "allowedContentTypes", Set.of("application/pdf"),
                        "maxBytes", 50L * 1024L * 1024L,
                        "inputSizeBytes", 12L * 1024L * 1024L,
                        "maxPages", 1,
                        "maxPixelsPerPage", 100_000L
                ),
                Map.of("maxBytesByContentType", Map.of("image/png", 10L * 1024L * 1024L))
        ));

        assertThat(result.safePayload())
                .containsEntry("inputContentType", "application/pdf")
                .containsEntry("inputTotalSizeBytes", 12L * 1024L * 1024L);
    }

    @Test
    void inputValidateReadsWorkspaceInputArtifactsWhenRawHeaderIsUnavailable() {
        byte[] png = pngHeader(320, 200);
        byte[] pdf = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        byte[] zip = new byte[] {0x50, 0x4B, 0x03, 0x04, 0x14, 0x00};
        FileParseArtifactPort artifactPort = new StaticArtifactPort(Map.of(
                "F-PNG", content("F-PNG", "image/png", png),
                "F-PDF", content("F-PDF", "application/pdf", pdf),
                "F-ZIP", content("F-ZIP", "application/zip", zip)
        ));
        BuiltinInputValidateProcessor processor = new BuiltinInputValidateProcessor(
                new FileParseInputAdapterRegistry(List.of(
                        new ImageFileParseInputAdapter(),
                        new PdfShallowFileParseInputAdapter(),
                        new ZipFileParseInputAdapter()
                )),
                artifactPort
        );

        FileParseProcessorResult result = processor.execute(context(
                FileParseStageCode.INPUT_VALIDATE,
                Map.of(
                        "inputContentType", "image/png",
                        "allowedContentTypes", Set.of("image/png", "application/pdf", "application/zip"),
                        "maxBytes", 1024L,
                        "inputSizeBytes", 128L,
                        "maxPages", 10,
                        "maxPixelsPerPage", 100_000L
                ),
                List.of(
                        inputArtifact(11L, "F-PNG", "image/png", png.length),
                        inputArtifact(12L, "F-PDF", "application/pdf", pdf.length),
                        inputArtifact(13L, "F-ZIP", "application/zip", zip.length)
                )
        ));

        assertThat(result.safePayload())
                .containsEntry("inputFileCount", 3)
                .containsEntry("inputPageCount", 3)
                .containsEntry("inputMaxPixelsPerPage", 64_000L)
                .containsEntry("inputLocallyProcessable", false)
                .containsEntry("inputTotalSizeBytes", (long) png.length + pdf.length + zip.length)
                .doesNotContainKey("inputHeaderBase64");
        assertThat(result.safePayload().get("inputContentTypes"))
                .asList()
                .containsExactly("application/pdf", "application/zip", "image/png");
    }

    @Test
    void inputValidateSniffsOctetStreamZipWorkspaceArtifactBeforeAllowedTypeCheck() {
        byte[] zip = new byte[] {0x50, 0x4B, 0x03, 0x04, 0x14, 0x00};
        FileParseArtifactPort artifactPort = new StaticArtifactPort(Map.of(
                "F-ZIP", content("F-ZIP", "application/octet-stream", zip)
        ));
        BuiltinInputValidateProcessor processor = new BuiltinInputValidateProcessor(
                new FileParseInputAdapterRegistry(List.of(new ZipFileParseInputAdapter())),
                artifactPort
        );

        FileParseProcessorResult result = processor.execute(context(
                FileParseStageCode.INPUT_VALIDATE,
                Map.of(
                        "inputContentType", "application/octet-stream",
                        "allowedContentTypes", Set.of("application/zip"),
                        "maxBytes", 1024L,
                        "inputSizeBytes", 128L,
                        "maxPages", 10,
                        "maxPixelsPerPage", 100_000L
                ),
                List.of(inputArtifact(13L, "F-ZIP", "application/octet-stream", zip.length))
        ));

        assertThat(result.safePayload())
                .containsEntry("inputContentType", "application/zip")
                .containsEntry("inputFileCount", 1)
                .containsEntry("inputPageCount", 1);
        assertThat(result.safePayload().get("inputContentTypes"))
                .asList()
                .containsExactly("application/zip");
    }

    @Test
    void normalizeTrimsNestedStringFieldsWithoutMutatingOriginalCandidate() {
        BuiltinNormalizeProcessor processor = new BuiltinNormalizeProcessor(OBJECT_MAPPER);
        JsonNode extractedCandidate = OBJECT_MAPPER.valueToTree(Map.of(
                "name", "  Ada Trading Limited  ",
                "lines", List.of(Map.of("value", "  HK  "))
        ));

        FileParseProcessorResult result = processor.execute(context(
                FileParseStageCode.NORMALIZE,
                Map.of("extractedCandidate", extractedCandidate)
        ));

        JsonNode normalized = OBJECT_MAPPER.valueToTree(result.safePayload().get("normalizedCandidate"));
        assertThat(normalized.get("name").asText()).isEqualTo("Ada Trading Limited");
        assertThat(normalized.get("lines").get(0).get("value").asText()).isEqualTo("HK");
        assertThat(extractedCandidate.get("name").asText()).isEqualTo("  Ada Trading Limited  ");
    }

    @Test
    void normalizePreservesTrustedGroupEnvelopeAndNormalizesEachCandidate() {
        BuiltinNormalizeProcessor processor = new BuiltinNormalizeProcessor(OBJECT_MAPPER);

        FileParseProcessorResult result = processor.execute(context(
                FileParseStageCode.NORMALIZE,
                Map.of("extractedCandidateGroups", List.of(
                        Map.of("groupId", "51", "candidate", Map.of("name", "  First  ")),
                        Map.of("groupId", "52", "candidate", Map.of("name", "  Second  "))
                ))
        ));

        JsonNode groups = OBJECT_MAPPER.valueToTree(result.safePayload().get("normalizedCandidateGroups"));
        assertThat(groups).hasSize(2);
        assertThat(groups.get(0).path("groupId").asText()).isEqualTo("51");
        assertThat(groups.get(0).path("candidate").path("name").asText()).isEqualTo("First");
        assertThat(groups.get(1).path("groupId").asText()).isEqualTo("52");
        assertThat(groups.get(1).path("candidate").path("name").asText()).isEqualTo("Second");
    }

    @Test
    void buildCandidateDelegatesEachTrustedGroupToBusinessBuilder() {
        var base = context(FileParseStageCode.BUILD_CANDIDATE, Map.of(
                "normalizedCandidateGroups", List.of(
                        Map.of("groupId", "51", "candidate", Map.of("number", "A")),
                        Map.of("groupId", "52", "candidate", Map.of("number", "B"))
                )));
        var groups = List.of(testGroup(51L, 0), testGroup(52L, 1));
        var workspace = new FileParseStageWorkspace(
                base.workspace().request(), base.workspace().inputItems(), base.workspace().artifacts(), groups,
                base.workspace().groupItems(), base.workspace().candidateItems(), base.workspace().issues(),
                base.workspace().openCheckpoint());
        var handler = mock(FileParseBusinessHandler.class);
        org.mockito.Mockito.when(handler.handlerCode()).thenReturn("fake-invoice");
        org.mockito.Mockito.when(handler.summaryProjection())
                .thenReturn(io.saasforge.fileparsing.core.business.FileParseSummaryProjection.empty());
        var contexts = new java.util.ArrayList<FileParseCandidateContext>();
        org.mockito.Mockito.when(handler.buildCandidates(org.mockito.ArgumentMatchers.any(FileParseCandidateContext.class)))
                .thenAnswer(invocation -> {
                    FileParseCandidateContext candidateContext = invocation.getArgument(0);
                    contexts.add(candidateContext);
                    return List.of(new FileParseCandidateDraft(
                            "invoice", candidateContext.identity().groupId(), candidateContext.sourceCandidate(), "/",
                            candidateContext.identity().availableSourceReferences()));
                });
        var writer = org.mockito.Mockito.spy(base.workspaceWriter());

        var result = new BuiltinBuildCandidateProcessor(
                OBJECT_MAPPER, new FileParseBusinessHandlerRegistry(List.of(handler)))
                .execute(new FileParseProcessorContext(
                        base.tenantId(), base.sourceAppId(), base.requestId(), base.stageCode(), base.safeInputs(),
                        Map.of(), workspace, writer));

        assertThat(result.createdCandidateItemIds()).hasSize(2);
        assertThat(contexts).extracting(candidateContext -> candidateContext.identity().groupId())
                .containsExactly(51L, 52L);
        assertThat(contexts).extracting(candidateContext -> candidateContext.sourceCandidate().path("number").asText())
                .containsExactly("A", "B");
        var writes = org.mockito.ArgumentCaptor.forClass(
                io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite.class);
        org.mockito.Mockito.verify(writer, org.mockito.Mockito.times(2)).addCandidateItem(writes.capture());
        assertThat(writes.getAllValues()).extracting(
                io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite::groupId)
                .containsExactly(51L, 52L);
    }

    @Test
    void routedGroupsBuildCandidatesUsingTheirOwnProfileAndHandler() {
        var base = context(FileParseStageCode.BUILD_CANDIDATE, Map.of("groupQualityScores", Map.of("51", 20, "52", 95), "normalizedCandidateGroups", List.of(
                Map.of("groupId", "51", "candidate", Map.of("number", "A")),
                Map.of("groupId", "52", "candidate", Map.of("number", "B")))));
        var workspace = new FileParseStageWorkspace(base.workspace().request(), base.workspace().inputItems(),
                base.workspace().artifacts(), List.of(testGroup(51L, 0), testGroup(52L, 1)),
                base.workspace().groupItems(), List.of(), List.of(), java.util.Optional.empty());
        var first = routedHandler("first"); var second = routedHandler("second");
        var profiles = (io.saasforge.fileparsing.port.FileParseDocumentProfilePort) (scope, group, fallback) -> {
            var profile = mock(io.saasforge.fileparsing.core.profile.FileParseProfileVersion.class);
            if (group == null) {
                org.mockito.Mockito.when(profile.profileVersionId()).thenReturn(fallback);
                org.mockito.Mockito.when(profile.stageConfig()).thenReturn(List.of());
                return profile;
            }
            org.mockito.Mockito.when(profile.profileVersionId()).thenReturn(group + 1000);
            org.mockito.Mockito.when(profile.businessHandlerCode()).thenReturn(group == 51L ? "first" : "second");
            org.mockito.Mockito.when(profile.profileCode()).thenReturn("profile-" + group);
            org.mockito.Mockito.when(profile.versionNo()).thenReturn(group == 51L ? 2 : 3);
            org.mockito.Mockito.when(profile.outputSchema()).thenReturn(group == 51L ? OBJECT_MAPPER.createObjectNode().put("$id", "alpha-schema-v2") : OBJECT_MAPPER.createObjectNode());
            return profile;
        };
        var writer = org.mockito.Mockito.spy(base.workspaceWriter());
        new BuiltinBuildCandidateProcessor(OBJECT_MAPPER, new FileParseBusinessHandlerRegistry(List.of(first, second)), profiles)
                .execute(new FileParseProcessorContext(base.tenantId(), base.sourceAppId(), base.requestId(), base.stageCode(),
                        base.safeInputs(), Map.of(), workspace, writer));
        var writes = org.mockito.ArgumentCaptor.forClass(io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite.class);
        org.mockito.Mockito.verify(writer, org.mockito.Mockito.times(2)).addCandidateItem(writes.capture());
        assertThat(writes.getAllValues()).extracting(io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite::profileVersionId)
                .containsExactly(1051L, 1052L);
        assertThat(writes.getAllValues()).extracting(io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite::qualityScore)
                .containsExactly(20, 95);
        assertThat(writes.getAllValues()).extracting(io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite::schemaVersion)
                .containsExactly("alpha-schema-v2", "v3");
        org.mockito.Mockito.verify(first).buildCandidates(org.mockito.ArgumentMatchers.argThat(value -> value.identity().profileVersionId() == 1051L));
        org.mockito.Mockito.verify(second).buildCandidates(org.mockito.ArgumentMatchers.argThat(value -> value.identity().profileVersionId() == 1052L));
    }

    @Test void routedValidationUsesEachGroupsQualityWithoutUpgradingTheLowScore() {
        var first = routedHandler("first"); var second = routedHandler("second");
        org.mockito.Mockito.when(first.validate(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(BusinessValidationResult.valid());
        org.mockito.Mockito.when(second.validate(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(BusinessValidationResult.valid());
        var base = context(FileParseStageCode.BUSINESS_VALIDATE, Map.of("groupQualityScores", Map.of("51", 20, "52", 95),
                "normalizedCandidateGroups", List.of(Map.of("groupId", "51", "candidate", Map.of("number", "A")),
                        Map.of("groupId", "52", "candidate", Map.of("number", "B")))));
        var profilePort = (io.saasforge.fileparsing.port.FileParseDocumentProfilePort) (scope, group, fallback) -> {
            var profile = mock(io.saasforge.fileparsing.core.profile.FileParseProfileVersion.class);
            org.mockito.Mockito.when(profile.profileVersionId()).thenReturn(group + 1000);
            org.mockito.Mockito.when(profile.businessHandlerCode()).thenReturn(group == 51L ? "first" : "second");
            org.mockito.Mockito.when(profile.qualityPolicy()).thenReturn(new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.QualityPolicy(80));
            org.mockito.Mockito.when(profile.outputSchema()).thenReturn(OBJECT_MAPPER.createObjectNode().put("type", "object"));
            return profile;
        };
        var result = new BusinessHandlerValidateProcessor(new FileParseBusinessHandlerRegistry(List.of(first, second)), OBJECT_MAPPER, profilePort).execute(base);
        assertThat(result.safePayload()).containsEntry("businessValidationPassed", false);
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.groupId()).isEqualTo(51L); assertThat(issue.blocking()).isTrue();
        });
    }

    @Test void normalizeConsumesTheMostRecentGroupedTransformInsteadOfOriginalExtraction() {
        var input = Map.<String, Object>of("extractedCandidateGroups", List.of(Map.of("groupId", "51", "candidate", Map.of("name", "stale"))),
                "normalizedCandidateGroups", List.of(Map.of("groupId", "51", "candidate", OBJECT_MAPPER.createObjectNode().putNull("name"))));
        var result = new BuiltinNormalizeProcessor(OBJECT_MAPPER).execute(context(FileParseStageCode.NORMALIZE, input));
        assertThat(OBJECT_MAPPER.valueToTree(result.safePayload()).at("/normalizedCandidateGroups/0/candidate/name").isNull()).isTrue();
    }

    private FileParseBusinessHandler routedHandler(String code) {
        var handler = mock(FileParseBusinessHandler.class);
        org.mockito.Mockito.when(handler.handlerCode()).thenReturn(code);
        org.mockito.Mockito.when(handler.summaryProjection()).thenReturn(io.saasforge.fileparsing.core.business.FileParseSummaryProjection.empty());
        org.mockito.Mockito.when(handler.buildCandidates(org.mockito.ArgumentMatchers.any())).thenCallRealMethod();
        return handler;
    }

    @Test
    void businessBuilderCreatesOneIndependentlyReviewableCandidatePerElement() {
        var base = context(FileParseStageCode.BUILD_CANDIDATE,
                Map.of("normalizedCandidate", Map.of("documents", List.of(Map.of("number", "A"), Map.of("number", "B")))));
        var handler = mock(FileParseBusinessHandler.class);
        org.mockito.Mockito.when(handler.handlerCode()).thenReturn("fake-invoice");
        org.mockito.Mockito.when(handler.summaryProjection())
                .thenReturn(io.saasforge.fileparsing.core.business.FileParseSummaryProjection.empty());
        org.mockito.Mockito.when(handler.buildCandidates(org.mockito.ArgumentMatchers.any(FileParseCandidateContext.class)))
                .thenReturn(List.of(
                        new FileParseCandidateDraft("invoice", null, OBJECT_MAPPER.valueToTree(
                                Map.of("documents", List.of(Map.of("number", "A")))), "/documents/0", List.of()),
                        new FileParseCandidateDraft("invoice", null, OBJECT_MAPPER.valueToTree(
                                Map.of("documents", List.of(Map.of("number", "B")))), "/documents/1", List.of())
                ));
        org.mockito.Mockito.when(handler.summaryProjection()).thenReturn(new io.saasforge.fileparsing.core.business.FileParseSummaryProjection(
                List.of("number"), List.of("/documents/0"), List.of()));
        var writer = org.mockito.Mockito.spy(base.workspaceWriter());
        var input = new FileParseProcessorContext(base.tenantId(), base.sourceAppId(), base.requestId(), base.stageCode(),
                base.safeInputs(), Map.of(), base.workspace(), writer);
        var result = new BuiltinBuildCandidateProcessor(OBJECT_MAPPER, new FileParseBusinessHandlerRegistry(List.of(handler))).execute(input);
        assertThat(result.createdCandidateItemIds()).hasSize(2);
        var writes = org.mockito.ArgumentCaptor.forClass(io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite.class);
        org.mockito.Mockito.verify(writer, org.mockito.Mockito.times(2)).addCandidateItem(writes.capture());
        assertThat(writes.getAllValues().stream()
                .map(value -> (String) ((Map<?, ?>) value.safeSummary().get("business")).get("number"))
                .toList())
                .containsExactly("A", "B");
        assertThat(writes.getAllValues().getFirst().safeSummary())
                .containsOnlyKeys("requestId", "profileCode", "status", "qualityScore", "business")
                .containsEntry("status", "READY");
        assertThat(writes.getAllValues()).allSatisfy(write ->
                assertThat(write.candidatePayload().has("_fileParseGroupId")).isFalse());
    }

    @Test
    void businessBuilderCannotBindCandidateToForeignEvidence() {
        var base = context(FileParseStageCode.BUILD_CANDIDATE,
                Map.of("normalizedCandidate", Map.of("number", "A")));
        var handler = mock(FileParseBusinessHandler.class);
        org.mockito.Mockito.when(handler.handlerCode()).thenReturn("fake-invoice");
        org.mockito.Mockito.when(handler.buildCandidates(org.mockito.ArgumentMatchers.any(FileParseCandidateContext.class)))
                .thenReturn(List.of(new FileParseCandidateDraft(
                        "invoice",
                        null,
                        OBJECT_MAPPER.valueToTree(Map.of("number", "A")),
                        "/",
                        List.of(new FileParseCandidateSourceReference(
                                "ARTIFACT", 999L, null, "foreign-file", null, null
                        ))
                )));

        assertThatThrownBy(() -> new BuiltinBuildCandidateProcessor(
                OBJECT_MAPPER,
                new FileParseBusinessHandlerRegistry(List.of(handler))
        ).execute(base)).hasMessageContaining("candidate source reference does not belong to request group");
    }

    @Test
    void buildCandidateLetsBusinessHandlerEnrichCandidateSummary() {
        var base = context(FileParseStageCode.BUILD_CANDIDATE,
                Map.of("normalizedCandidate", Map.of("number", "A", "lines", List.of("one", "two"))));
        var writer = org.mockito.Mockito.spy(base.workspaceWriter());
        var input = new FileParseProcessorContext(base.tenantId(), base.sourceAppId(), base.requestId(), base.stageCode(),
                base.safeInputs(), base.safeParameters(), base.workspace(), writer);
        FileParseBusinessHandler handler = mock(FileParseBusinessHandler.class);
        org.mockito.Mockito.when(handler.handlerCode()).thenReturn("fake-invoice");
        org.mockito.Mockito.when(handler.summaryProjection()).thenReturn(new io.saasforge.fileparsing.core.business.FileParseSummaryProjection(
                List.of("number"), List.of(""), List.of()));
        org.mockito.Mockito.when(handler.buildCandidates(org.mockito.ArgumentMatchers.any(FileParseCandidateContext.class)))
                .thenCallRealMethod();
        org.mockito.Mockito.when(handler.safeSummaryContributor()).thenReturn(candidate ->
                Map.of("lineCount", candidate.path("lines").size()));

        new BuiltinBuildCandidateProcessor(OBJECT_MAPPER, new FileParseBusinessHandlerRegistry(List.of(handler))).execute(input);

        var writes = org.mockito.ArgumentCaptor.forClass(io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite.class);
        org.mockito.Mockito.verify(writer).addCandidateItem(writes.capture());
        assertThat((Map<String, Object>) writes.getValue().safeSummary().get("business"))
                .containsEntry("number", "A")
                .containsEntry("lineCount", 2);
    }

    @Test
    void businessSummaryCannotReplaceSaaSForgeStatus() {
        var base = context(FileParseStageCode.BUILD_CANDIDATE,
                Map.of("normalizedCandidate", Map.of("number", "A")));
        FileParseBusinessHandler handler = mock(FileParseBusinessHandler.class);
        org.mockito.Mockito.when(handler.handlerCode()).thenReturn("fake-invoice");
        org.mockito.Mockito.when(handler.summaryProjection()).thenReturn(
                io.saasforge.fileparsing.core.business.FileParseSummaryProjection.empty());
        org.mockito.Mockito.when(handler.safeSummaryContributor()).thenReturn(candidate -> Map.of("status", "ACCEPTED"));
        org.mockito.Mockito.when(handler.buildCandidates(org.mockito.ArgumentMatchers.any(FileParseCandidateContext.class)))
                .thenCallRealMethod();

        assertThatThrownBy(() -> new BuiltinBuildCandidateProcessor(
                OBJECT_MAPPER, new FileParseBusinessHandlerRegistry(List.of(handler))).execute(base))
                .hasMessageContaining("saasforge key");
    }

    @Test
    void buildCandidatePromotesNormalizedCandidateAndSetsSafeDefaults() {
        BuiltinBuildCandidateProcessor processor = new BuiltinBuildCandidateProcessor(OBJECT_MAPPER);
        JsonNode normalizedCandidate = OBJECT_MAPPER.valueToTree(Map.of("invoiceNo", "INV-001"));

        FileParseProcessorResult result = processor.execute(context(
                FileParseStageCode.BUILD_CANDIDATE,
                Map.of("normalizedCandidate", normalizedCandidate)
        ));

        assertThat(result.safePayload())
                .containsEntry("schemaVersion", "v1")
                .containsEntry("qualityScore", 100);
        JsonNode candidate = OBJECT_MAPPER.valueToTree(result.safePayload().get("candidate"));
        assertThat(candidate.get("invoiceNo").asText()).isEqualTo("INV-001");
    }

    @Test
    void businessMatchDelegatesToRegisteredHandlerAndReturnsIssuesAsSuccessfulCandidateSignal() {
        CapturingBusinessHandler handler = new CapturingBusinessHandler(
                BusinessMatchResult.unmatched(List.of(new FileParseBusinessIssue(
                        "BUSINESS_NOT_MATCHED",
                        "BLOCKING",
                        "$.invoiceNo",
                        "invoice does not belong to target business"
                ))),
                BusinessValidationResult.valid()
        );
        BusinessHandlerMatchProcessor processor = new BusinessHandlerMatchProcessor(
                new FileParseBusinessHandlerRegistry(List.of(handler)),
                OBJECT_MAPPER, null, null, qualityPreparation()
        );
        JsonNode candidate = OBJECT_MAPPER.valueToTree(Map.of("invoiceNo", "INV-001"));

        FileParseProcessorResult result = processor.execute(context(
                FileParseStageCode.BUSINESS_MATCH,
                Map.of(
                        "businessHandlerCode", "fake-invoice",
                        "bizType", "invoice-request",
                        "bizId", "REQ-001",
                        "principalId", "501",
                        "sessionId", "session-001",
                        "normalizedCandidate", candidate,
                        "qualityScore", 82
                )
        ));

        assertThat(handler.matchedReference).isEqualTo(new FileParseBusinessReference("invoice-request", "REQ-001"));
        assertThat(handler.matchedContext)
                .isEqualTo(FileParseBusinessContext.forExecution(1L, 7L, 501L, null, "file-parse-request:301"));
        assertThat(handler.matchedCandidate.candidate()).containsEntry("invoiceNo", "INV-001");
        assertThat(handler.matchedCandidate.qualityScore()).isEqualTo(82);
        assertThat(handler.qualityChecks).isEqualTo(1);
        assertThat(processor.processorVersion()).isEqualTo("2");
        assertThat(result.safePayload())
                .containsEntry("businessMatched", false)
                .containsKey("businessMatchIssueCount");
        assertThat(result.issues())
                .extracting(FileParseIssue::issueCode)
                .containsExactly("BUSINESS_NOT_MATCHED");
    }

    @Test
    void businessValidateMapsBusinessErrorIssuesToBlockingWorkspaceIssues() {
        CapturingBusinessHandler handler = new CapturingBusinessHandler(
                BusinessMatchResult.matched(),
                BusinessValidationResult.invalid(List.of(new FileParseBusinessIssue(
                        "MISSING_TOTAL",
                        "ERROR",
                        "$.amount",
                        "amount is missing"
                )))
        );
        BusinessHandlerValidateProcessor processor = new BusinessHandlerValidateProcessor(
                new FileParseBusinessHandlerRegistry(List.of(handler)),
                OBJECT_MAPPER
        );
        JsonNode candidate = OBJECT_MAPPER.valueToTree(Map.of("invoiceNo", "INV-001"));

        FileParseProcessorResult result = processor.execute(context(
                FileParseStageCode.BUSINESS_VALIDATE,
                Map.of(
                        "businessHandlerCode", "fake-invoice",
                        "bizType", "invoice-request",
                        "bizId", "REQ-001",
                        "candidate", candidate,
                        "qualityScore", 91
                )
        ));

        assertThat(handler.validatedReference).isEqualTo(new FileParseBusinessReference("invoice-request", "REQ-001"));
        assertThat(handler.validatedCandidate.candidate()).containsEntry("invoiceNo", "INV-001");
        assertThat(result.safePayload())
                .containsEntry("businessValidationPassed", false)
                .containsEntry("businessValidationIssueCount", 1);
        JsonNode outputCandidate = OBJECT_MAPPER.valueToTree(result.safePayload().get("candidate"));
        assertThat(outputCandidate.get("invoiceNo").asText()).isEqualTo("INV-001");
        assertThat(result.issues())
                .singleElement()
                .satisfies(issue -> {
                    assertThat(issue.issueCode()).isEqualTo("MISSING_TOTAL");
                    assertThat(issue.severity()).isEqualTo(FileParseIssueSeverity.BLOCKING);
                    assertThat(issue.blocking()).isTrue();
                });
    }

    @Test
    void businessValidateProcessesEachGroupAndPersistsIssueOwnership() {
        var handler = mock(FileParseBusinessHandler.class);
        org.mockito.Mockito.when(handler.handlerCode()).thenReturn("fake-invoice");
        org.mockito.Mockito.when(handler.validate(
                        org.mockito.ArgumentMatchers.any(FileParseBusinessContext.class),
                        org.mockito.ArgumentMatchers.any(FileParseBusinessReference.class),
                        org.mockito.ArgumentMatchers.any(FileParseCandidateView.class)))
                .thenAnswer(invocation -> {
                    FileParseCandidateView candidate = invocation.getArgument(2);
                    if ("A".equals(candidate.candidate().get("number"))) {
                        return BusinessValidationResult.invalid(List.of(new FileParseBusinessIssue(
                                "INVALID_A", "ERROR", "/number", "number A is invalid")));
                    }
                    return BusinessValidationResult.valid();
                });
        var base = context(FileParseStageCode.BUSINESS_VALIDATE, Map.of(
                "businessHandlerCode", "fake-invoice",
                "bizType", "invoice-request",
                "bizId", "REQ-001",
                "normalizedCandidateGroups", List.of(
                        Map.of("groupId", "51", "candidate", Map.of("number", "A")),
                        Map.of("groupId", "52", "candidate", Map.of("number", "B"))
                )));
        var workspace = new FileParseStageWorkspace(
                base.workspace().request(), base.workspace().inputItems(), base.workspace().artifacts(),
                List.of(testGroup(51L, 0), testGroup(52L, 1)), base.workspace().groupItems(),
                base.workspace().candidateItems(), base.workspace().issues(), base.workspace().openCheckpoint());

        FileParseProcessorResult result = new BusinessHandlerValidateProcessor(
                new FileParseBusinessHandlerRegistry(List.of(handler)), OBJECT_MAPPER)
                .execute(new FileParseProcessorContext(
                        base.tenantId(), base.sourceAppId(), base.requestId(), base.stageCode(), base.safeInputs(),
                        Map.of(), workspace, base.workspaceWriter()));

        assertThat(result.safePayload())
                .containsEntry("businessValidationPassed", false)
                .containsEntry("businessValidationIssueCount", 1);
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.groupId()).isEqualTo(51L);
            assertThat(issue.issueCode()).isEqualTo("INVALID_A");
        });
        org.mockito.Mockito.verify(handler, org.mockito.Mockito.times(2)).validate(
                org.mockito.ArgumentMatchers.any(FileParseBusinessContext.class),
                org.mockito.ArgumentMatchers.any(FileParseBusinessReference.class),
                org.mockito.ArgumentMatchers.any(FileParseCandidateView.class));
    }

    @Test
    void businessIssueOnlyFailsItsArrayCandidateAndWarningsStayWithTheirCandidate() {
        var handler = new CapturingBusinessHandler(BusinessMatchResult.matched(), BusinessValidationResult.invalid(List.of(
                new FileParseBusinessIssue("INVALID_DIRECTION", "ERROR", "/documents/0/direction", "invalid direction"),
                new FileParseBusinessIssue("TOTAL_WARNING", "WARNING", "/documents/1/amount", "check total"))));
        var validate = new BusinessHandlerValidateProcessor(new FileParseBusinessHandlerRegistry(List.of(handler)), OBJECT_MAPPER);
        var result = validate.execute(context(FileParseStageCode.BUSINESS_VALIDATE, Map.of(
                "businessHandlerCode", "fake-invoice", "bizType", "invoice-request", "bizId", "REQ-001",
                "normalizedCandidate", Map.of("documents", List.of(Map.of("direction", "invalid"), Map.of("direction", "valid"))))));
        var items = buildItems(result.issues(), List.of(
                new TestCandidateDraft("A", null), new TestCandidateDraft("B", null)));
        assertThat(items).extracting(io.saasforge.fileparsing.core.workspace.FileParseCandidateItem::state)
                .containsExactly(io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState.FAILED,
                        io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState.READY);
        assertThat(items).extracting(io.saasforge.fileparsing.core.workspace.FileParseCandidateItem::issueCount).containsExactly(1, 1);
        assertThat(items).extracting(io.saasforge.fileparsing.core.workspace.FileParseCandidateItem::blockingIssueCount).containsExactly(1, 0);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"/", "/documents", "/documents/2/amount", "/documents/01/amount",
            "/documents/-1/amount", "/documents/999999999999/amount", "$.documents[0].amount", "/other/0/amount"})
    void unresolvedBusinessIssueRemainsGlobal(String path) {
        var items = buildItems(List.of(scopedIssue(null, path)), List.of(
                new TestCandidateDraft("A", null), new TestCandidateDraft("B", null)));
        assertThat(items).allSatisfy(item -> {
            assertThat(item.state()).isEqualTo(io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState.FAILED);
            assertThat(item.blockingIssueCount()).isEqualTo(1);
        });
    }

    @Test
    void groupIssueOnlyBlocksCandidatesFromThatGroup() {
        var items = buildItems(List.of(scopedIssue(51L, null)), List.of(
                new TestCandidateDraft("A", 51L), new TestCandidateDraft("B", 52L)));
        assertThat(items).extracting(io.saasforge.fileparsing.core.workspace.FileParseCandidateItem::blockingIssueCount)
                .containsExactly(1, 0);
        assertThat(items.get(1).state()).isEqualTo(io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState.READY);
    }

    @Test
    void missingCandidateGroupRemainsBlockedBecauseOwnershipCannotBeProven() {
        var items = buildItems(List.of(scopedIssue(51L, null)), List.of(
                new TestCandidateDraft("A", 51L), new TestCandidateDraft("B", null)));
        assertThat(items).extracting(io.saasforge.fileparsing.core.workspace.FileParseCandidateItem::blockingIssueCount)
                .containsExactly(1, 1);
    }

    @Test
    void candidateIndexUsesTheWholePointerToken() {
        var documents = java.util.stream.IntStream.range(0, 12)
                .mapToObj(index -> new TestCandidateDraft("doc-" + index, null)).toList();
        var items = buildItems(List.of(scopedIssue(null, "/documents/10/amount")), documents);
        assertThat(items.get(1).blockingIssueCount()).isZero();
        assertThat(items.get(10).blockingIssueCount()).isEqualTo(1);
        assertThat(items.stream().filter(item -> item.blockingIssueCount() == 0).count()).isEqualTo(11);
    }

    @Test
    void unknownGroupDoesNotSilentlyDropBlockingIssue() {
        var items = buildItems(List.of(scopedIssue(99L, null)), List.of(
                new TestCandidateDraft("A", 51L), new TestCandidateDraft("B", 52L)));
        assertThat(items).extracting(io.saasforge.fileparsing.core.workspace.FileParseCandidateItem::blockingIssueCount)
                .containsExactly(1, 1);
    }

    private static FileParseIssue scopedIssue(Long groupId, String path) {
        return new FileParseIssue(1L, 7L, 1L, 301L, null, groupId, null, null, "INVALID_VALUE",
                FileParseIssueSeverity.BLOCKING, true, false, "invalid value", path, "SYSTEM", null,
                "file-parse-stage:business_validate", Instant.parse("2026-09-01T00:00:00Z"));
    }

    private static List<io.saasforge.fileparsing.core.workspace.FileParseCandidateItem> buildItems(
            List<FileParseIssue> issues, List<TestCandidateDraft> documents) {
        var base = context(FileParseStageCode.BUILD_CANDIDATE, Map.of("normalizedCandidate", Map.of(
                "documents", documents.stream().map(item -> Map.of("number", item.number())).toList())));
        var workspace = new FileParseStageWorkspace(requestSnapshot(), List.of(), List.of(), List.of(), List.of(), List.of(), issues,
                java.util.Optional.empty());
        var repository = mock(FileParseCandidateItemRepository.class);
        var saved = new java.util.ArrayList<io.saasforge.fileparsing.core.workspace.FileParseCandidateItem>();
        org.mockito.Mockito.doAnswer(invocation -> { saved.add(invocation.getArgument(0)); return null; }).when(repository).save(org.mockito.ArgumentMatchers.any());
        var ids = new java.util.concurrent.atomic.AtomicLong(100);
        var writer = new FileParseStageWorkspaceWriter(mock(FileParseArtifactRepository.class), mock(FileParseArtifactRelationRepository.class),
                mock(io.saasforge.fileparsing.port.FileParseInputItemRepository.class), mock(FileParseGroupRepository.class), repository,
                mock(FileParseIssueRepository.class), mock(FileParseCheckpointRepository.class), ids::incrementAndGet,
                java.time.Clock.fixed(Instant.parse("2026-09-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        var handler = mock(FileParseBusinessHandler.class);
        org.mockito.Mockito.when(handler.handlerCode()).thenReturn("fake-invoice");
        org.mockito.Mockito.when(handler.summaryProjection())
                .thenReturn(io.saasforge.fileparsing.core.business.FileParseSummaryProjection.empty());
        org.mockito.Mockito.when(handler.buildCandidates(org.mockito.ArgumentMatchers.any(FileParseCandidateContext.class)))
                .thenReturn(java.util.stream.IntStream.range(0, documents.size())
                        .mapToObj(index -> new FileParseCandidateDraft(
                                "document",
                                documents.get(index).groupId(),
                                OBJECT_MAPPER.valueToTree(Map.of("documents", List.of(Map.of(
                                        "number", documents.get(index).number())))),
                                "/documents/" + index,
                                List.of()
                        )).toList());
        new BuiltinBuildCandidateProcessor(OBJECT_MAPPER, new FileParseBusinessHandlerRegistry(List.of(handler)))
                .execute(new FileParseProcessorContext(base.tenantId(), base.sourceAppId(),
                        base.requestId(), base.stageCode(), base.safeInputs(), Map.of(), workspace, writer));
        return saved;
    }

    private record TestCandidateDraft(String number, Long groupId) {
    }

    private static FileParseProcessorContext context(FileParseStageCode stageCode, Map<String, Object> safeInputs) {
        return context(stageCode, safeInputs, List.of());
    }

    private static FileParseProcessorContext context(
            FileParseStageCode stageCode,
            Map<String, Object> safeInputs,
            List<FileParseArtifact> artifacts
    ) {
        return new FileParseProcessorContext(
                7L,
                1L,
                301L,
                stageCode,
                safeInputs,
                new FileParseStageWorkspace(
                        requestSnapshot(),
                        List.of(),
                        artifacts,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        java.util.Optional.empty()
                ),
                new FileParseStageWorkspaceWriter(
                        mock(FileParseArtifactRepository.class),
                        mock(FileParseArtifactRelationRepository.class),
                        mock(io.saasforge.fileparsing.port.FileParseInputItemRepository.class),
                        mock(FileParseGroupRepository.class),
                        mock(FileParseCandidateItemRepository.class),
                        mock(FileParseIssueRepository.class),
                        mock(FileParseCheckpointRepository.class),
                        () -> 1L,
                        java.time.Clock.systemUTC()
                )
        );
    }

    private static FileParseArtifact inputArtifact(Long artifactId, String fileCode, String contentType, long sizeBytes) {
        return new FileParseArtifact(
                artifactId,
                7L,
                1L,
                301L,
                artifactId + 1000L,
                null,
                FileParseArtifactRole.INPUT,
                fileCode,
                contentType,
                sizeBytes,
                "a".repeat(64),
                null,
                null,
                null,
                null,
                true,
                false,
                Map.of(),
                "SYS_USER",
                501L,
                null,
                Instant.parse("2026-09-01T00:00:00Z")
        );
    }

    private static FileParseGroup testGroup(Long groupId, int groupOrder) {
        return new FileParseGroup(
                groupId,
                7L,
                1L,
                301L,
                "group-" + groupId,
                "document",
                groupOrder,
                FileParseGroupState.CONFIRMED,
                java.math.BigDecimal.ONE,
                Map.of(),
                0L,
                "SYSTEM",
                null,
                "file-parse-stage:group",
                Instant.parse("2026-09-01T00:00:00Z"),
                "SYSTEM",
                null,
                "file-parse-stage:group",
                Instant.parse("2026-09-01T00:00:00Z")
        );
    }

    private static FileParseArtifactContent content(String fileCode, String contentType, byte[] bytes) {
        return new FileParseArtifactContent(
                fileCode,
                fileCode + ".bin",
                contentType,
                bytes.length,
                "a".repeat(64),
                bytes
        );
    }

    private static FileParseRequestSnapshot requestSnapshot() {
        return new FileParseRequestSnapshot(
                301L, 7L, 1L, 101L, 201L, "test-profile", "fake-invoice", "file-001", "a".repeat(64),
                "invoice-request", "REQ-001", 4001L, "idem-1", FileParseSubmissionMode.SINGLE_FILE, null,
                1, 1, 0, 0, 0, 0, FileParseRequestStatus.PROCESSING, "SYS_USER", 501L,
                Instant.parse("2026-09-01T00:00:00Z"), null, null, null, 1L
        );
    }

    private static byte[] pngHeader(int width, int height) {
        byte[] bytes = new byte[33];
        bytes[0] = (byte) 0x89;
        bytes[1] = 0x50;
        bytes[2] = 0x4E;
        bytes[3] = 0x47;
        bytes[4] = 0x0D;
        bytes[5] = 0x0A;
        bytes[6] = 0x1A;
        bytes[7] = 0x0A;
        writeInt(bytes, 16, width);
        writeInt(bytes, 20, height);
        return bytes;
    }

    private static void writeInt(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) ((value >>> 24) & 0xFF);
        bytes[offset + 1] = (byte) ((value >>> 16) & 0xFF);
        bytes[offset + 2] = (byte) ((value >>> 8) & 0xFF);
        bytes[offset + 3] = (byte) (value & 0xFF);
    }

    private static FileParsePostQualityService qualityPreparation() {
        var service = mock(FileParsePostQualityService.class);
        org.mockito.Mockito.when(service.prepare(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    FileParseProcessorContext context = invocation.getArgument(0);
                    java.util.function.Function<FileParsePostQualityService.AssessmentInput,
                            List<FileParsePostQualityService.GroupDecision>> assessor = invocation.getArgument(1);
                    assessor.apply(new FileParsePostQualityService.AssessmentInput(context.safeInputs(), Map.of(), List.of()));
                    return new FileParsePostQualityService.Prepared(context.safeInputs(), List.of());
                });
        return service;
    }

    private static final class CapturingBusinessHandler implements FileParseBusinessHandler {

        private final BusinessMatchResult matchResult;
        private final BusinessValidationResult validationResult;
        private FileParseBusinessContext matchedContext;
        private FileParseBusinessReference matchedReference;
        private FileParseCandidateView matchedCandidate;
        private FileParseBusinessReference validatedReference;
        private FileParseCandidateView validatedCandidate;
        private int qualityChecks;

        @Override
        public io.saasforge.fileparsing.core.quality.FileParseQualityAssessment assessQuality(
                FileParseBusinessContext context, FileParseBusinessReference reference,
                io.saasforge.fileparsing.core.quality.FileParseQualityView view) {
            qualityChecks++;
            return io.saasforge.fileparsing.core.quality.FileParseQualityAssessment.accepted();
        }

        private CapturingBusinessHandler(
                BusinessMatchResult matchResult,
                BusinessValidationResult validationResult
        ) {
            this.matchResult = matchResult;
            this.validationResult = validationResult;
        }

        @Override
        public String handlerCode() {
            return "fake-invoice";
        }

        @Override
        public FileParseSubmissionAuthorization authorizeSubmission(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                String fileCode
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileParseBusinessReadScope resolveReadScope(
                FileParseBusinessContext context,
                FileParseBusinessAction action,
                FileParseBusinessReadCriteria criteria
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void requireAccess(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseBusinessAction action
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public BusinessMatchResult match(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseCandidateView candidate
        ) {
            matchedContext = context;
            matchedReference = reference;
            matchedCandidate = candidate;
            return matchResult;
        }

        @Override
        public BusinessValidationResult validate(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseCandidateView candidate
        ) {
            validatedReference = reference;
            validatedCandidate = candidate;
            return validationResult;
        }

        @Override
        public BusinessAdoptionResult adopt(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseReviewedCandidate candidate
        ) {
            throw new UnsupportedOperationException();
        }
    }

    private record StaticArtifactPort(Map<String, FileParseArtifactContent> contents) implements FileParseArtifactPort {

        private StaticArtifactPort {
            contents = Map.copyOf(contents);
        }

        @Override
        public io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact resolveInput(
                ResolveFileParseInputArtifactCommand command
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileParseArtifactContent readContent(ReadFileParseArtifactContentCommand command) {
            return contents.get(command.fileCode());
        }

        @Override
        public io.saasforge.fileparsing.port.StoredFileParseArtifact storeArtifact(
                StoreFileParseArtifactCommand command
        ) {
            throw new UnsupportedOperationException();
        }
    }
}
