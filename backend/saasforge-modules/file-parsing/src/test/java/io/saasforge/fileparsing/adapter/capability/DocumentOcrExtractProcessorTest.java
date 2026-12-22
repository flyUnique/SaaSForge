package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.adapter.provider.OcrLayoutBuilder;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrTextBlock;
import io.saasforge.ocr.port.OcrProvider;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentOcrExtractProcessorTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final AppContext APP_CONTEXT = new AppContext(1L, "platform", "Platform Console", 0L);
    private static final AppContextResolver APP_CONTEXT_RESOLVER = appId -> APP_CONTEXT;

    @Test
    void extractsStructuredCandidateThroughSynchronousOcrFacade() {
        CapturingOcrProvider provider = new CapturingOcrProvider();
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(provider),
                OBJECT_MAPPER
        );

        FileParseProcessorResult result = processor.execute(context(Map.of(
                "preprocessedContentType", "image/png",
                "preprocessedFileUrl", "https://files.example.test/internal/file-001",
                "preprocessedFilename", "identity.png",
                "ocrRecognitionType", "PASSPORT"
        )));

        assertThat(provider.callCount).isEqualTo(1);
        assertThat(provider.lastRequest.recognitionType()).isEqualTo(OcrRecognitionType.PASSPORT);
        assertThat(provider.lastRequest.fileUrl()).isEqualTo(URI.create("https://files.example.test/internal/file-001"));
        assertThat(provider.lastRequest.filename()).isEqualTo("identity.png");
        assertThat(provider.lastRequest.contentType()).isEqualTo("image/png");

        assertThat(result.safePayload())
                .containsEntry("extractedArtifactRole", "EXTRACTED_JSON")
                .containsEntry("ocrProviderRequestId", "provider-request-001")
                .containsEntry("ocrDocumentType", "passport")
                .containsEntry("ocrFieldCount", 1)
                .containsEntry("ocrTextBlockCount", 1);
        JsonNode candidate = OBJECT_MAPPER.valueToTree(result.safePayload().get("extractedCandidate"));
        assertThat(candidate.get("documentType").asText()).isEqualTo("passport");
        assertThat(candidate.get("fields").get("passportNo").asText()).isEqualTo("A1234567");
        assertThat(candidate.get("textBlocks").get(0).asText()).isEqualTo("PASSPORT A1234567");
    }

    @Test
    void extractsFromPreprocessedArtifactByIssuingInternalProcessingUrlWithoutPersistingTheUrl() {
        CapturingOcrProvider provider = new CapturingOcrProvider();
        FileApplicationService fileApplicationService = mock(FileApplicationService.class);
        CreateInternalFileProcessingUrlCommand command = new CreateInternalFileProcessingUrlCommand(
                7L, "file-preprocessed-1", "file-parse-ocr-extract", Set.of("image/png"),
                new ExpectedFileBinding("FILE_PARSE_REQUEST", "301", "PREPROCESS_PAGE"));
        InternalFileExecutionContext executionContext = new InternalFileExecutionContext(
                APP_CONTEXT, "FILE_PARSE_REQUEST:301:file-parse-ocr-extract");
        when(fileApplicationService.createInternalProcessingUrl(command, executionContext))
                .thenReturn(new InternalFileProcessingUrl(
                URI.create("https://files.example.test/internal/file-preprocessed-1?signature=read"),
                "page-1.png",
                "image/png",
                Instant.parse("2026-08-23T12:05:00Z")
        ));
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(provider),
                OBJECT_MAPPER,
                fileApplicationService,
                APP_CONTEXT_RESOLVER
        );

        FileParseProcessorResult result = processor.execute(context(Map.of(
                "preprocessedFileCode", "file-preprocessed-1",
                "preprocessedContentType", "image/png",
                "preprocessedFilename", "page-1.png",
                "preprocessedArtifactRole", "PREPROCESS_PAGE"
        )));

        assertThat(provider.lastRequest.fileUrl())
                .isEqualTo(URI.create("https://files.example.test/internal/file-preprocessed-1?signature=read"));
        assertThat(result.safePayload())
                .containsEntry("ocrFieldCount", 1)
                .doesNotContainKeys("preprocessedFileUrl", "preprocessedUrlExpiresAt", "inputFileUrl", "fileUrl");
        assertThat(result.safePayload().toString().toLowerCase())
                .doesNotContain("signature")
                .doesNotContain("token")
                .doesNotContain("authorization");
        verify(fileApplicationService).createInternalProcessingUrl(command, executionContext);
    }

    @Test
    void rejectsPdfBecauseSynchronousOcrOnlyAcceptsSingleImageFiles() {
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(new CapturingOcrProvider()),
                OBJECT_MAPPER
        );

        assertThatThrownBy(() -> processor.execute(context(Map.of(
                "preprocessedContentType", "application/pdf",
                "preprocessedFileUrl", "https://files.example.test/internal/file-001",
                "preprocessedFilename", "identity.pdf"
        ))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("image");
    }

    @Test
    void descriptorIsLocalOnlyBecauseRemoteExtractionUsesASeparateRemoteProcessor() {
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(new CapturingOcrProvider()),
                OBJECT_MAPPER
        );

        assertThat(processor.processorCode()).isEqualTo("document.ocr-extract");
        assertThat(processor.processorVersion()).isEqualTo("1");
        assertThat(processor.stageCode()).isEqualTo(FileParseStageCode.EXTRACT);
        assertThat(processor.allowedTargets()).containsExactly(FileParseExecutionTarget.IN_PROCESS);
        assertThat(processor.skippable()).isFalse();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = OcrRecognitionType.class, names = {"PASSPORT", "TABLE"})
    void usesConfiguredRecognitionTypeInsteadOfUpstreamPayload(OcrRecognitionType configuredType) {
        CapturingOcrProvider provider = new CapturingOcrProvider();
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(provider), OBJECT_MAPPER);
        processor.execute(new FileParseProcessorContext(7L, 1L, 301L, FileParseStageCode.EXTRACT,
                Map.of("preprocessedContentType", "image/png",
                        "preprocessedFileUrl", "https://files.example.test/page.png",
                        "preprocessedFilename", "page.png", "ocrRecognitionType", "ID_CARD"),
                Map.of("ocrRecognitionType", configuredType.name())));
        assertThat(provider.lastRequest.recognitionType()).isEqualTo(configuredType);
    }

    @Test
    void rejectsInvalidConfiguredRecognitionTypeBeforeProviderCall() {
        CapturingOcrProvider provider = new CapturingOcrProvider();
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(provider), OBJECT_MAPPER);
        assertThatThrownBy(() -> processor.execute(new FileParseProcessorContext(7L, 1L, 301L, FileParseStageCode.EXTRACT,
                Map.of("preprocessedContentType", "image/png",
                        "preprocessedFileUrl", "https://files.example.test/page.png",
                        "preprocessedFilename", "page.png"),
                Map.of("ocrRecognitionType", "UNKNOWN"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(provider.callCount).isZero();
    }

    @Test
    void defaultsToGeneralTextWithoutTypeConfiguration() {
        CapturingOcrProvider provider = new CapturingOcrProvider();
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(provider), OBJECT_MAPPER);
        processor.execute(context(Map.of("preprocessedContentType", "image/png",
                "preprocessedFileUrl", "https://files.example.test/page.png", "preprocessedFilename", "page.png")));
        assertThat(provider.lastRequest.recognitionType()).isEqualTo(OcrRecognitionType.GENERAL_TEXT);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"aliyun", "volcengine"})
    void routesImagesUsingTrustedStageProviderRatherThanUpstreamInput(String selectedCode) {
        CapturingOcrProvider aliyun = new CapturingOcrProvider("aliyun");
        CapturingOcrProvider volcengine = new CapturingOcrProvider("volcengine");
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(new OcrProviderRegistry(List.of(aliyun, volcengine), "aliyun")),
                OBJECT_MAPPER);

        FileParseProcessorResult result = processor.execute(new FileParseProcessorContext(
                7L, 1L, 301L, FileParseStageCode.EXTRACT,
                Map.of("preprocessedContentType", "image/png",
                        "preprocessedFileUrl", "https://files.example.test/page.png",
                        "preprocessedFilename", "page.png",
                        "ocrProviderCode", selectedCode.equals("aliyun") ? "volcengine" : "aliyun"),
                Map.of("ocrProviderCode", selectedCode)));

        assertThat(aliyun.callCount).isEqualTo(selectedCode.equals("aliyun") ? 1 : 0);
        assertThat(volcengine.callCount).isEqualTo(selectedCode.equals("volcengine") ? 1 : 0);
        assertThat(OBJECT_MAPPER.valueToTree(result.safePayload().get("extractedCandidate"))
                .path("fields").path("passportNo").asText()).isEqualTo("A1234567");
    }

    @Test
    void omittedStageProviderKeepsDefaultEvenWhenInputRequestsAnotherProvider() {
        CapturingOcrProvider defaultProvider = new CapturingOcrProvider("aliyun");
        CapturingOcrProvider otherProvider = new CapturingOcrProvider("volcengine");
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(new OcrProviderRegistry(List.of(defaultProvider, otherProvider), "aliyun")),
                OBJECT_MAPPER);

        processor.execute(context(Map.of("preprocessedContentType", "image/png",
                "preprocessedFileUrl", "https://files.example.test/page.png", "preprocessedFilename", "page.png",
                "ocrProviderCode", "volcengine")));

        assertThat(defaultProvider.callCount).isEqualTo(1);
        assertThat(otherProvider.callCount).isZero();
    }

    @Test
    void rejectsMalformedConfiguredProviderBeforeInvokingAnyProvider() {
        CapturingOcrProvider provider = new CapturingOcrProvider();
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(provider), OBJECT_MAPPER);
        for (Object configured : List.of("", " ", "Volcengine", "a/b", "a".repeat(41), 7, List.of("aliyun"))) {
            assertThatThrownBy(() -> processor.execute(new FileParseProcessorContext(7L, 1L, 301L,
                    FileParseStageCode.EXTRACT,
                    Map.of("preprocessedContentType", "image/png",
                            "preprocessedFileUrl", "https://files.example.test/page.png",
                            "preprocessedFilename", "page.png"),
                    Map.of("ocrProviderCode", configured))))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ocrProviderCode");
        }
        assertThat(provider.callCount).isZero();
    }

    @Test
    void unregisteredStageProviderFailsPermanentlyWithoutCallingDefault() {
        CapturingOcrProvider defaultProvider = new CapturingOcrProvider("aliyun");
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(new OcrProviderRegistry(List.of(defaultProvider), "aliyun")),
                OBJECT_MAPPER);

        assertThatThrownBy(() -> processor.execute(new FileParseProcessorContext(7L, 1L, 301L,
                FileParseStageCode.EXTRACT,
                Map.of("preprocessedContentType", "image/png",
                        "preprocessedFileUrl", "https://files.example.test/page.png",
                        "preprocessedFilename", "page.png"),
                Map.of("ocrProviderCode", "missing-provider"))))
                .isInstanceOfSatisfying(FileParseStageExecutionException.class, failure -> {
                    assertThat(failure.retryable()).isFalse();
                    assertThat(failure.getMessage()).isEqualTo("OCR_PROVIDER_NOT_FOUND");
                });
        assertThat(defaultProvider.callCount).isZero();
    }

    @Test
    void preservesIndependentNativeReceiptFieldsAndDocumentGroupEvidence() {
        var layout = new OcrLayoutBuilder("huawei", 100, 100, null);
        var first = layout.fieldWithId("receipts[0].currency", "SYN", null, null, "/result/bank_receipt_list/0/kv_pair_list/0/value");
        var second = layout.fieldWithId("receipts[1].currency", "OTHER", null, null, "/result/bank_receipt_list/1/kv_pair_list/0/value");
        layout.group("bank-receipt", null, List.of(first), "/result/bank_receipt_list/0");
        layout.group("bank-receipt", null, List.of(second), "/result/bank_receipt_list/1");
        var evidence = layout.build(OcrRecognitionType.GENERAL_TEXT);
        OcrProvider provider = new OcrProvider() {
            @Override public String providerCode() { return "huawei"; }
            @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                return new OcrProviderResult("synthetic", "GENERAL_TEXT", List.of(
                        new OcrField("receipts[0].currency", "SYN", null), new OcrField("receipts[1].currency", "OTHER", null)),
                        List.of(), List.of(), List.of(), evidence);
            }
        };
        var processor = new DocumentOcrExtractProcessor(new SynchronousOcrRecognitionService(provider), OBJECT_MAPPER);
        var result = processor.execute(context(Map.of("preprocessedContentType", "image/png",
                "preprocessedFileUrl", "https://files.example.test/page.png", "preprocessedFilename", "page.png")));
        var candidate = OBJECT_MAPPER.valueToTree(result.safePayload().get("extractedCandidate"));
        assertThat(candidate.path("fields").path("receipts[0].currency").asText()).isEqualTo("SYN");
        assertThat(candidate.path("fields").path("receipts[1].currency").asText()).isEqualTo("OTHER");
        assertThat(OBJECT_MAPPER.treeToValue(candidate.path("layout"), OcrLayout.class)).isEqualTo(evidence);
    }

    @Test
    void acceptsSuccessfulRecognitionWithoutOptionalProviderMetadata() {
        OcrProvider provider = new OcrProvider() {
            @Override public String providerCode() { return "test-without-metadata"; }
            @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                return new OcrProviderResult(null, null, List.of(new OcrField("value", "recognized", null)),
                        List.of(), List.of(), List.of());
            }
        };
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(provider), OBJECT_MAPPER);
        FileParseProcessorResult result = processor.execute(context(Map.of("preprocessedContentType", "image/png",
                "preprocessedFileUrl", "https://files.example.test/page.png", "preprocessedFilename", "page.png")));
        assertThat(result.safePayload()).doesNotContainKeys("ocrProviderRequestId", "ocrDocumentType");
        JsonNode candidate = OBJECT_MAPPER.valueToTree(result.safePayload().get("extractedCandidate"));
        assertThat(candidate.path("fields").path("value").asText()).isEqualTo("recognized");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void preservesOcrFailureRetryabilityForPipeline(boolean retryable) {
        OcrProvider provider = new OcrProvider() {
            @Override public String providerCode() { return "test-provider-failure"; }
            @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                throw new ProviderException("VENDOR_ERROR", "provider failed", retryable);
            }
        };
        DocumentOcrExtractProcessor processor = new DocumentOcrExtractProcessor(
                new SynchronousOcrRecognitionService(provider), OBJECT_MAPPER);
        assertThatThrownBy(() -> processor.execute(context(Map.of("preprocessedContentType", "image/png",
                "preprocessedFileUrl", "https://files.example.test/page.png", "preprocessedFilename", "page.png"))))
                .isInstanceOfSatisfying(FileParseStageExecutionException.class, failure -> {
                    assertThat(failure.retryable()).isEqualTo(retryable);
                    assertThat(failure.getMessage()).isEqualTo(retryable ? "OCR_PROVIDER_UNAVAILABLE" : "OCR_PROVIDER_REJECTED");
                });
    }

    private static FileParseProcessorContext context(Map<String, Object> safeInputs) {
        return new FileParseProcessorContext(7L, 1L, 301L, FileParseStageCode.EXTRACT, safeInputs);
    }

    private static final class CapturingOcrProvider implements OcrProvider {

        private final String code;
        private int callCount;
        private OcrProviderRequest lastRequest;

        private CapturingOcrProvider() {
            this("test-sync-provider");
        }

        private CapturingOcrProvider(String code) {
            this.code = code;
        }

        @Override
        public String providerCode() {
            return code;
        }

        @Override
        public OcrProviderResult recognize(OcrProviderRequest request) {
            callCount++;
            lastRequest = request;
            return new OcrProviderResult(
                    "provider-request-001",
                    "passport",
                    List.of(new OcrField("passportNo", "A1234567", 0.99D)),
                    List.of(new OcrTextBlock("PASSPORT A1234567", 0.98D)),
                    List.of(),
                    List.of()
            );
        }
    }
}
