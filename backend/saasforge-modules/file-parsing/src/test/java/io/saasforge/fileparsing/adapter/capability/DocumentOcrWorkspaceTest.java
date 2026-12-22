package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseGroupItemsWrite;
import io.saasforge.fileparsing.core.stage.FileParseGroupWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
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
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.adapter.provider.OcrLayoutBuilder;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentOcrWorkspaceTest {
    private static final ObjectMapper MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-10-22T12:00:00Z");

    @Test
    void incompleteOptionalDimensionsDoNotBreakPreviouslyValidCustomPreprocessPages() throws Exception {
        Fixture fixture = new Fixture(1L);
        fixture.withLayout = true;
        var preprocessed = fixture.preprocess("PER_REQUEST");
        for (int i = 0; i < fixture.artifacts.size(); i++) {
            FileParseArtifact a = fixture.artifacts.get(i);
            if (a.artifactRole() != FileParseArtifactRole.PREPROCESS_PAGE) continue;
            fixture.artifacts.set(i, new FileParseArtifact(a.artifactId(), a.tenantId(), a.sourceAppId(), a.requestId(),
                    a.inputItemId(), a.stageReceiptId(), a.artifactRole(), a.fileCode(), a.contentType(), a.sizeBytes(),
                    a.checksumSha256(), a.pageIndex(), a.pageLabel(), null, a.height(), a.groupable(), a.restricted(),
                    a.safeSummary(), a.producedByType(), a.producedById(), a.producedByRef(), a.createdAt()));
        }
        var extracted = fixture.processor().execute(fixture.context(FileParseStageCode.EXTRACT, preprocessed.safePayload(), Map.of()));
        fixture.buildCandidates(extracted);
        assertThat(fixture.candidates).hasSize(1);
        JsonNode page = fixture.candidates.getFirst().candidatePayload().path("pages").path(0).path("layout").path("pages").path(0);
        assertThat(page.path("width").isNull()).isTrue();
        assertThat(page.path("blocks").path(0).path("region").path("pixelPolygon").size()).isEqualTo(4);
        assertThat(page.path("blocks").path(0).path("region").path("normalizedPolygon").isEmpty()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 2L})
    void layoutAndFieldEvidenceSurviveStoredMultiPageCandidateAndRemainScoped(long appId) throws Exception {
        Fixture fixture = new Fixture(appId);
        fixture.withLayout = true;
        var preprocessed = fixture.preprocess("PER_REQUEST");
        var extracted = fixture.processor().execute(fixture.context(FileParseStageCode.EXTRACT, preprocessed.safePayload(), Map.of()));
        fixture.buildCandidates(extracted);
        JsonNode pages = fixture.candidates.getFirst().candidatePayload().path("pages");
        assertThat(pages.size()).isEqualTo(2);
        List<FileParseArtifact> sources = fixture.artifacts.stream()
                .filter(a -> a.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE).toList();
        for (int i = 0; i < 2; i++) {
            JsonNode page = pages.path(i);
            FileParseArtifact source = sources.get(i);
            assertThat(page.path("fields").path("value").asText()).isEqualTo(source.fileCode());
            assertThat(page.path("ocrSource").path("sourceArtifactId").asText()).isEqualTo(source.artifactId().toString());
            FileParseArtifact raw = fixture.artifacts.stream().filter(a -> a.artifactId().toString()
                    .equals(page.path("ocrSource").path("ocrArtifactId").asText())).findFirst().orElseThrow();
            assertThat(raw.sourceAppId()).isEqualTo(appId);
            assertThat(raw.artifactRole()).isEqualTo(FileParseArtifactRole.OCR_RAW);
            JsonNode stored = MAPPER.readTree(fixture.port.contents.get(raw.fileCode()).bytes());
            assertThat(stored.path("layout")).isEqualTo(page.path("layout"));
            JsonNode layoutPage = page.path("layout").path("pages").path(0);
            assertThat(layoutPage.path("width").asInt()).isEqualTo(source.width());
            assertThat(layoutPage.path("height").asInt()).isEqualTo(source.height());
            assertThat(layoutPage.path("blocks").path(0).path("region").path("normalizedPolygon").path(0)
                    .path("x").asDouble()).isEqualTo(2.0 / source.width());
            assertThat(layoutPage.path("fields").path(0).path("sourceBlockIds").path(0).asText())
                    .isEqualTo(layoutPage.path("blocks").path(0).path("id").asText());
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 2L})
    void routesRenderedPagesByTrustedProfileWhilePreservingLayoutAndFieldSources(long appId) throws Exception {
        Fixture fixture = new Fixture(appId);
        fixture.withLayout = true;
        var preprocessed = fixture.preprocess("PER_REQUEST");
        String selectedProvider = appId == 1L ? "volcengine" : "tencent";
        Map<String, Object> upstream = new LinkedHashMap<>(preprocessed.safePayload());
        upstream.put("ocrProviderCode", appId == 1L ? "tencent" : "volcengine");

        var extracted = fixture.processor("tencent", "tencent", "volcengine").execute(fixture.context(
                FileParseStageCode.EXTRACT, upstream, Map.of("ocrProviderCode", selectedProvider)));
        fixture.buildCandidates(extracted);

        assertThat(fixture.recognizedProviders).containsExactly(selectedProvider, selectedProvider);
        assertThat(fixture.recognizedFiles).containsExactly("generated-1", "generated-2");
        JsonNode pages = fixture.candidates.getFirst().candidatePayload().path("pages");
        assertThat(pages).hasSize(2);
        for (JsonNode page : pages) {
            assertThat(page.path("layout").path("providerCode").asText()).isEqualTo(selectedProvider);
            JsonNode layoutPage = page.path("layout").path("pages").path(0);
            assertThat(layoutPage.path("blocks").path(0).path("region").path("normalizedPolygon")).hasSize(4);
            assertThat(layoutPage.path("fields").path(0).path("sourceBlockIds").path(0).asText())
                    .isEqualTo(layoutPage.path("blocks").path(0).path("id").asText());
            FileParseArtifact raw = fixture.artifacts.stream().filter(a -> a.artifactId().toString()
                    .equals(page.path("ocrSource").path("ocrArtifactId").asText())).findFirst().orElseThrow();
            assertThat(raw.sourceAppId()).isEqualTo(appId);
            assertThat(page.path("ocrSource").path("sourceArtifactId").asText()).isNotEmpty();
            assertThat(MAPPER.readTree(fixture.port.contents.get(raw.fileCode()).bytes()).path("layout"))
                    .isEqualTo(page.path("layout"));
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 2L})
    void realPreprocessPagesProduceStoredOcrAndSeparateReviewableGroupCandidates(long appId) throws Exception {
        Fixture fixture = new Fixture(appId);
        FileParseProcessorResult preprocessed = fixture.preprocess("PER_INPUT");

        FileParseProcessorResult extracted = fixture.processor().execute(
                fixture.context(FileParseStageCode.EXTRACT, preprocessed.safePayload(), Map.of()));
        fixture.buildCandidates(extracted);

        assertThat(fixture.recognizedFiles).containsExactly("generated-1", "generated-2");
        assertThat(fixture.candidates).hasSize(2);
        assertThat(fixture.candidates).extracting(FileParseCandidateItem::groupId)
                .containsExactlyElementsOf(fixture.groups.stream().map(FileParseGroup::groupId).toList());
        assertThat(fixture.candidates.get(0).candidatePayload().path("fields").path("value").asText()).isEqualTo("generated-1");
        assertThat(fixture.candidates.get(1).candidatePayload().path("fields").path("value").asText()).isEqualTo("generated-2");
        assertThat(extracted.createdArtifactIds()).hasSize(4);
        assertThat(fixture.artifacts.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.OCR_RAW)).hasSize(2);
        assertThat(fixture.artifacts.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EXTRACTED_JSON)).hasSize(2);
        assertThat(fixture.port.writes).allSatisfy(write -> {
            assertThat(write.tenantId()).isEqualTo(7L);
            assertThat(write.sourceAppId()).isEqualTo(appId);
            assertThat(write.requestId()).isEqualTo(301L);
        });
        assertThat(MAPPER.writeValueAsString(extracted.safePayload())).doesNotContain("signature", "files.example.test");
        assertThat(fixture.relations).hasSizeGreaterThanOrEqualTo(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PER_REQUEST", "NONE"})
    void keepsBothPagesWhenSeveralImagesBelongToOneCandidate(String groupingMode) throws Exception {
        Fixture fixture = new Fixture(1L);
        FileParseProcessorResult preprocessed = fixture.preprocess(groupingMode);

        FileParseProcessorResult extracted = fixture.processor().execute(
                fixture.context(FileParseStageCode.EXTRACT, preprocessed.safePayload(), Map.of()));
        fixture.buildCandidates(extracted);

        assertThat(fixture.recognizedFiles).containsExactly("generated-1", "generated-2");
        assertThat(fixture.candidates).singleElement().satisfies(candidate -> {
            assertThat(candidate.candidatePayload().path("pages")).hasSize(2);
            assertThat(candidate.candidatePayload().path("pages").get(0).path("fields").path("value").asText())
                    .isEqualTo("generated-1");
            assertThat(candidate.candidatePayload().path("pages").get(1).path("fields").path("value").asText())
                    .isEqualTo("generated-2");
            assertThat(candidate.candidatePayload().path("textBlocks").get(0).asText()).isEqualTo("text generated-1");
            assertThat(candidate.candidatePayload().path("textBlocks").get(1).asText()).isEqualTo("text generated-2");
        });
    }

    @Test
    void revokedPageBindingStopsRecognitionAndDoesNotPersistCandidateOutput() throws Exception {
        Fixture fixture = new Fixture(1L);
        FileParseProcessorResult preprocessed = fixture.preprocess("PER_INPUT");
        fixture.deniedFile = "generated-1";

        assertThatThrownBy(() -> fixture.processor().execute(
                fixture.context(FileParseStageCode.EXTRACT, preprocessed.safePayload(), Map.of())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("binding unavailable");
        assertThat(fixture.recognizedFiles).isEmpty();
        assertThat(fixture.port.writes).extracting(StoreFileParseArtifactCommand::artifactRole)
                .containsOnly(FileParseArtifactRole.PREPROCESS_PAGE);
    }

    @Test
    void sharedPageIsRecognizedOnceAndRetainedInEachGroupInItsConfiguredOrder() throws Exception {
        Fixture fixture = new Fixture(1L);
        FileParseProcessorResult preprocessed = fixture.preprocess("PER_INPUT");
        Long secondGroup = fixture.groups.get(1).groupId();
        FileParseGroupItem firstPage = fixture.groupItems.getFirst();
        fixture.groupItems.add(new FileParseGroupItem(9000L, 7L, 1L, 301L, secondGroup,
                firstPage.artifactId(), 1, firstPage.roleInGroup(), "SYSTEM", null, "test-shared-page", NOW));
        Map<String, Object> staleInputAccess = new LinkedHashMap<>(preprocessed.safePayload());
        staleInputAccess.put("inputFileUrl", "https://unrelated.example.test/original");

        FileParseProcessorResult extracted = fixture.processor("test-ocr", "test-ocr", "business-ocr").execute(
                fixture.context(FileParseStageCode.EXTRACT, staleInputAccess, Map.of("ocrProviderCode", "business-ocr")));
        fixture.buildCandidates(extracted);

        assertThat(fixture.recognizedFiles).containsExactly("generated-1", "generated-2");
        assertThat(fixture.recognizedProviders).containsExactly("business-ocr", "business-ocr");
        assertThat(fixture.candidates).hasSize(2);
        JsonNode secondCandidate = fixture.candidates.get(1).candidatePayload();
        assertThat(secondCandidate.path("pages").get(0).path("fields").path("value").asText()).isEqualTo("generated-2");
        assertThat(secondCandidate.path("pages").get(1).path("fields").path("value").asText()).isEqualTo("generated-1");
        assertThat(fixture.artifacts.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.OCR_RAW)).hasSize(2);
    }

    @Test
    void retryAfterSecondPageFailureUsesOnlyPreprocessedPagesAndPreservesBothResults() throws Exception {
        Fixture fixture = new Fixture(1L);
        FileParseProcessorResult preprocessed = fixture.preprocess("PER_REQUEST");
        fixture.failingFile = "generated-2";
        assertThatThrownBy(() -> fixture.processor().execute(
                fixture.context(FileParseStageCode.EXTRACT, preprocessed.safePayload(), Map.of())))
                .isInstanceOfSatisfying(FileParseStageExecutionException.class, failure -> assertThat(failure.retryable()).isTrue());
        assertThat(fixture.candidates).isEmpty();
        fixture.failingFile = null;

        FileParseProcessorResult extracted = fixture.processor().execute(
                fixture.context(FileParseStageCode.EXTRACT, preprocessed.safePayload(), Map.of()));
        fixture.buildCandidates(extracted);

        assertThat(fixture.recognizedFiles).containsExactly("generated-1", "generated-2", "generated-2");
        assertThat(fixture.candidates).singleElement().satisfies(candidate -> assertThat(candidate.candidatePayload().path("pages")).hasSize(2));
        List<StoreFileParseArtifactCommand> firstPageWrites = fixture.port.writes.stream()
                .filter(write -> write.artifactRole() == FileParseArtifactRole.OCR_RAW)
                .filter(write -> MAPPER.readTree(write.bytes()).path("providerRequestId").asText().equals("request-generated-1"))
                .toList();
        assertThat(firstPageWrites).hasSize(1);
    }

    @Test
    void staleWorkspaceWriteStopsTheStageBeforeAnotherPageOrCandidateCanAdvance() throws Exception {
        Fixture fixture = new Fixture(1L);
        FileParseProcessorResult preprocessed = fixture.preprocess("PER_REQUEST");
        fixture.rejectWorkspaceWrites = true;

        assertThatThrownBy(() -> fixture.processor().execute(
                fixture.context(FileParseStageCode.EXTRACT, preprocessed.safePayload(), Map.of())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("stale generation");
        assertThat(fixture.recognizedFiles).containsExactly("generated-1");
        assertThat(fixture.artifacts).extracting(FileParseArtifact::artifactRole)
                .containsOnly(FileParseArtifactRole.INPUT, FileParseArtifactRole.PREPROCESS_PAGE);
        assertThat(fixture.candidates).isEmpty();
    }

    private static final class Fixture {
        private final long appId;
        private final ArtifactPort port = new ArtifactPort();
        private final FileApplicationService files = mock(FileApplicationService.class);
        private final FileParseWorkspaceWriter writer = mock(FileParseWorkspaceWriter.class);
        private final FileParseRequestSnapshot request = mock(FileParseRequestSnapshot.class);
        private final List<FileParseInputItem> inputs = new ArrayList<>();
        private final List<FileParseArtifact> artifacts = new ArrayList<>();
        private final List<FileParseGroup> groups = new ArrayList<>();
        private final List<FileParseGroupItem> groupItems = new ArrayList<>();
        private final List<FileParseCandidateItem> candidates = new ArrayList<>();
        private final List<FileParseArtifactRelationWrite> relations = new ArrayList<>();
        private final List<String> recognizedFiles = new ArrayList<>();
        private final List<String> recognizedProviders = new ArrayList<>();
        private String deniedFile;
        private String failingFile;
        private boolean rejectWorkspaceWrites;
        private boolean withLayout;
        private long sequence = 1000;

        private Fixture(long appId) throws Exception {
            this.appId = appId;
            when(request.tenantId()).thenReturn(7L);
            when(request.sourceAppId()).thenReturn(appId);
            when(request.requestId()).thenReturn(301L);
            when(request.profileCode()).thenReturn("ocr-documents");
            when(request.profileVersionId()).thenReturn(201L);
            when(request.businessHandlerCode()).thenReturn("generic-handler");
            when(request.bizType()).thenReturn("GENERIC_REF");
            when(request.bizId()).thenReturn("9001");
            when(request.inputFileCode()).thenReturn("original-1");
            for (int index = 0; index < 2; index++) {
                byte[] bytes = png(20 + index);
                String fileCode = "original-" + (index + 1);
                port.contents.put(fileCode, new FileParseArtifactContent(fileCode, fileCode + ".png", "image/png",
                        bytes.length, FileParseContentDigests.sha256Hex(bytes), bytes));
                inputs.add(new FileParseInputItem(800L + index, 7L, appId, 301L, null,
                        FileParseInputSourceKind.BOUND_FILE, fileCode, "client-" + index, fileCode + ".png",
                        "image/png", bytes.length, FileParseContentDigests.sha256Hex(bytes), null, index,
                        FileParseInputItemState.PENDING, Map.of(), "SYS_USER", 501L, NOW));
                artifacts.add(new FileParseArtifact(900L + index, 7L, appId, 301L, 800L + index, null,
                        FileParseArtifactRole.INPUT, fileCode, "image/png", bytes.length, FileParseContentDigests.sha256Hex(bytes),
                        null, null, null, null, true, false, Map.of(), "SYS_USER", 501L, null, NOW));
            }
            when(writer.addArtifact(any())).thenAnswer(invocation -> {
                FileParseArtifactWrite c = invocation.getArgument(0);
                if (rejectWorkspaceWrites) {
                    throw new IllegalStateException("stale generation");
                }
                FileParseArtifact value = new FileParseArtifact(++sequence, c.tenantId(), c.sourceAppId(), c.requestId(),
                        c.inputItemId(), c.stageReceiptId(), c.artifactRole(), c.fileCode(), c.contentType(), c.sizeBytes(),
                        c.checksumSha256(), c.pageIndex(), c.pageLabel(), c.width(), c.height(), c.groupable(), c.restricted(),
                        c.safeSummary(), c.producedByType(), c.producedById(), c.producedByRef(), NOW);
                artifacts.add(value);
                return value;
            });
            when(writer.addArtifactRelation(any())).thenAnswer(invocation -> {
                relations.add(invocation.getArgument(0));
                return null;
            });
            when(writer.upsertGroup(any())).thenAnswer(invocation -> {
                FileParseGroupWrite c = invocation.getArgument(0);
                FileParseGroup value = new FileParseGroup(++sequence, c.tenantId(), c.sourceAppId(), c.requestId(),
                        c.groupCode(), c.groupType(), c.groupOrder(), c.state(), c.confidence(), c.safeSummary(), 0L,
                        c.actorType(), c.actorId(), c.actorRef(), NOW, c.actorType(), c.actorId(), c.actorRef(), NOW);
                groups.add(value);
                return value;
            });
            doAnswer(invocation -> {
                FileParseGroupItemsWrite c = invocation.getArgument(0);
                for (FileParseGroupItemsWrite.Item item : c.items()) {
                    groupItems.add(new FileParseGroupItem(++sequence, c.tenantId(), c.sourceAppId(), c.requestId(),
                            c.groupId(), item.artifactId(), item.itemOrder(), item.roleInGroup(),
                            c.actorType(), c.actorId(), c.actorRef(), NOW));
                }
                return null;
            }).when(writer).replaceGroupItems(any());
            when(writer.addCandidateItem(any())).thenAnswer(invocation -> {
                FileParseCandidateItemWrite c = invocation.getArgument(0);
                FileParseCandidateItem value = new FileParseCandidateItem(++sequence, c.tenantId(), c.sourceAppId(),
                        c.requestId(), c.profileVersionId(), c.resultId(), c.groupId(), c.itemCode(), c.schemaVersion(),
                        c.candidatePayload(), c.candidateDigest(), c.qualityScore(), c.issueCount(), c.blockingIssueCount(),
                        c.state(), c.safeSummary(), 0L, c.actorType(), c.actorId(), c.actorRef(), NOW,
                        c.actorType(), c.actorId(), c.actorRef(), NOW, null);
                candidates.add(value);
                return value;
            });
            when(files.createInternalProcessingUrl(any(), any())).thenAnswer(invocation -> {
                CreateInternalFileProcessingUrlCommand c = invocation.getArgument(0);
                InternalFileExecutionContext execution = invocation.getArgument(1);
                FileParseArtifact page = artifacts.stream().filter(a -> a.fileCode().equals(c.fileCode())
                        && a.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE).findFirst().orElseThrow(
                        () -> new IllegalArgumentException("source file is not a preprocessed page"));
                assertThat(c.tenantId()).isEqualTo(7L);
                assertThat(execution.appContext().appId()).isEqualTo(appId);
                assertThat(c.expectedBinding()).isEqualTo(new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "PREPROCESS_PAGE"));
                assertThat(c.allowedContentTypes()).contains(page.contentType());
                if (c.fileCode().equals(deniedFile)) {
                    throw new IllegalArgumentException("page binding unavailable");
                }
                return new InternalFileProcessingUrl(URI.create("https://files.example.test/" + c.fileCode() + "?signature=private"),
                        c.fileCode() + ".png", "image/png", NOW.plusSeconds(60));
            });
        }

        private DocumentOcrExtractProcessor processor() {
            return processor("test-ocr", "test-ocr");
        }

        private DocumentOcrExtractProcessor processor(String defaultCode, String... providerCodes) {
            List<OcrProvider> providers = java.util.Arrays.stream(providerCodes).map(this::provider).toList();
            return new DocumentOcrExtractProcessor(new SynchronousOcrRecognitionService(
                    new OcrProviderRegistry(providers, defaultCode)), MAPPER,
                    files, id -> new AppContext(id, "app-" + id, "App", 0L), port)
                    .withResourceRelations(new io.saasforge.fileparsing.support.RecordedArtifactRelations(relations));
        }

        private OcrProvider provider(String code) {
            return new OcrProvider() {
                @Override public String providerCode() { return code; }
                @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                    String file = request.fileUrl().getPath().substring(1);
                    recognizedFiles.add(file);
                    recognizedProviders.add(code);
                    if (file.equals(failingFile)) {
                        throw new ProviderException("VENDOR_UNAVAILABLE", "provider unavailable", true);
                    }
                    OcrLayout layout = null;
                    if (withLayout) {
                        var builder = new OcrLayoutBuilder(code, request.imageWidth(), request.imageHeight(), null);
                        builder.field("value", file, 90, builder.region(List.of(new OcrLayout.Point(2, 1),
                                new OcrLayout.Point(4, 1), new OcrLayout.Point(4, 3), new OcrLayout.Point(2, 3))), "/response/value");
                        layout = builder.build(request.recognitionType());
                    }
                    return new OcrProviderResult("request-" + file, "document",
                            List.of(new OcrField("value", file, 0.9)),
                            List.of(new OcrTextBlock("text " + file, 0.9)), List.of(), List.of(), layout);
                }
            };
        }

        private FileParseProcessorResult preprocess(String groupingMode) {
            return new BuiltinDocumentPreprocessProcessor(port, new FileParseZipInspector(), new FileParsePdfInspector(),
                    new FileParseImageNormalizer(), new FileParsingProperties(),
                    io.saasforge.fileparsing.support.PreprocessTestSupport.create(port, writer)).execute(context(FileParseStageCode.PREPROCESS,
                    Map.of("inputFileCode", "original-1", "inputArtifactRole", "INPUT", "inputFilename", "original-1.png",
                            "inputContentType", "image/png", "asyncJobId", "401"), Map.of("groupingMode", groupingMode)));
        }

        private FileParseProcessorContext context(FileParseStageCode stage, Map<String, Object> payload, Map<String, Object> parameters) {
            return new FileParseProcessorContext(7L, appId, 301L, stage, payload, parameters,
                    new FileParseStageWorkspace(request, inputs, artifacts, groups, groupItems, candidates, List.of(), Optional.empty()),
                    writer, 7001L);
        }

        private void buildCandidates(FileParseProcessorResult extracted) {
            FileParseProcessorResult normalized = new BuiltinNormalizeProcessor(MAPPER).execute(
                    context(FileParseStageCode.NORMALIZE, extracted.safePayload(), Map.of()));
            new BuiltinBuildCandidateProcessor(MAPPER).execute(
                    context(FileParseStageCode.BUILD_CANDIDATE, normalized.safePayload(), Map.of()));
        }
    }

    private static final class ArtifactPort implements FileParseArtifactPort {
        private final Map<String, FileParseArtifactContent> contents = new LinkedHashMap<>();
        private final List<StoreFileParseArtifactCommand> writes = new ArrayList<>();
        @Override public ResolvedFileParseInputArtifact resolveInput(ResolveFileParseInputArtifactCommand command) {
            throw new AssertionError("not used");
        }
        @Override public FileParseArtifactContent readContent(ReadFileParseArtifactContentCommand command) {
            return contents.get(command.fileCode());
        }
        @Override public StoredFileParseArtifact storeArtifact(StoreFileParseArtifactCommand command) {
            writes.add(command);
            String fileCode = "generated-" + writes.size();
            byte[] bytes = command.bytes();
            String digest = FileParseContentDigests.sha256Hex(bytes);
            contents.put(fileCode, new FileParseArtifactContent(fileCode, fileCode + ".bin", command.contentType(), bytes.length, digest, bytes));
            return new StoredFileParseArtifact(fileCode, fileCode + ".bin", command.contentType(), bytes.length, digest);
        }
    }

    private static byte[] png(int width) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 10, BufferedImage.TYPE_INT_RGB), "png", output);
        return output.toByteArray();
    }
}
