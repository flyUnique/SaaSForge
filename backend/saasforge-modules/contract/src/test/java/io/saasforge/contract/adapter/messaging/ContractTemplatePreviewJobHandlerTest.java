package io.saasforge.contract.adapter.messaging;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractTemplatePreviewDigest;
import io.saasforge.contract.application.ContractTemplatePreviewJobPayload;
import io.saasforge.contract.domain.ContractSignFieldDefinition;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateSigningPolicy;
import io.saasforge.contract.domain.ContractTemplateStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersion.SigningOptions;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractDocumentRenderPort.RenderedContractDocument;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractFilePort.StoredContractFile;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContractTemplatePreviewJobHandlerTest {

    private static final Instant NOW = Instant.parse("2026-08-11T08:00:00Z");

    private final ContractTemplateRepository templates = mock(ContractTemplateRepository.class);
    private final ContractTemplateVersionRepository versions = mock(ContractTemplateVersionRepository.class);
    private final ContractDocumentRenderPort renderer = mock(ContractDocumentRenderPort.class);
    private final ContractPdfConversionPort conversion = mock(ContractPdfConversionPort.class);
    private final ContractPdfLayoutValidator layoutValidator = mock(ContractPdfLayoutValidator.class);
    private final ContractFilePort files = mock(ContractFilePort.class);
    private final ContractPdfWorkflowMetrics metrics = mock(ContractPdfWorkflowMetrics.class);

    @Test
    void rendersConvertsValidatesAndStoresOnlyTheExactPublicEightKeyResult() {
        ContractTemplateVersion version = configuredVersion();
        AsyncJob job = runningJob(payload(version), List.of());
        RenderedContractDocument rendered = new RenderedContractDocument(
                "contract.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                new byte[] {1, 2, 3}
        );
        byte[] pdf = "%PDF".getBytes(StandardCharsets.UTF_8);
        ContractPdfDocument document = new ContractPdfDocument(
                "contract.pdf", pdf, checksum(pdf),
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)), List.of()
        );
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template()));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(renderer.render(any())).thenReturn(rendered);
        doAnswer(invocation -> {
            ContractPdfConversionPort.PhaseObserver observer = invocation.getArgument(4);
            observer.record(
                    ContractPdfWorkflowMetrics.Phase.DOCUMENT_CONVERSION,
                    ContractPdfWorkflowMetrics.Outcome.SUCCESS,
                    Duration.ofMillis(11)
            );
            observer.record(
                    ContractPdfWorkflowMetrics.Phase.KEYWORD_QUERY,
                    ContractPdfWorkflowMetrics.Outcome.SUCCESS,
                    Duration.ofMillis(3)
            );
            return document;
        }).when(conversion).convert(any(), any(), any(), any(), any());
        when(layoutValidator.validate(document, List.of())).thenReturn(
                new ContractPdfLayoutValidator.ValidationResult(List.of(), List.of()));
        when(files.savePreviewFile(any(), any(), any(), any())).thenReturn(new StoredContractFile(
                "FILE-PREVIEW", document.checksumSha256(), "application/pdf", NOW
        ));

        AsyncJobResult result = handler().handle(job);

        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsOnlyKeys(
                "previewId", "fileCode", "pdfChecksum", "pageCount", "pages",
                "keywordMatches", "resolvedFields", "inputHash"
        );
        assertThat(result.resultPayload())
                .containsEntry("previewId", job.idempotencyKey())
                .containsEntry("fileCode", "FILE-PREVIEW")
                .containsEntry("pdfChecksum", document.checksumSha256())
                .containsEntry("pageCount", 1);
        assertThat(result.resultPayload().toString()).doesNotContain("providerFileId", "storage");
        ArgumentCaptor<ContractPdfConversionPort.SourceDocument> source =
                ArgumentCaptor.forClass(ContractPdfConversionPort.SourceDocument.class);
        ArgumentCaptor<io.saasforge.security.SecurityContext> context =
                ArgumentCaptor.forClass(io.saasforge.security.SecurityContext.class);
        verify(conversion).convert(context.capture(), eq(9001L),
                source.capture(), eq(List.of()), any(ContractPdfConversionPort.PhaseObserver.class));
        assertThat(context.getValue().tenantId()).isEqualTo(101L);
        assertThat(context.getValue().appId()).isEqualTo(1L);
        assertThat(context.getValue().actor().actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(source.getValue().content()).containsExactly(1, 2, 3);
        verify(metrics).recordDuration(eq(ContractPdfWorkflowMetrics.Flow.PREVIEW),
                eq(ContractPdfWorkflowMetrics.Phase.DOCUMENT_CONVERSION),
                eq(ContractPdfWorkflowMetrics.Outcome.SUCCESS), any(Duration.class));
        verify(metrics).recordDuration(eq(ContractPdfWorkflowMetrics.Flow.PREVIEW),
                eq(ContractPdfWorkflowMetrics.Phase.KEYWORD_QUERY),
                eq(ContractPdfWorkflowMetrics.Outcome.SUCCESS), any(Duration.class));
        verify(metrics).recordDuration(eq(ContractPdfWorkflowMetrics.Flow.PREVIEW),
                eq(ContractPdfWorkflowMetrics.Phase.LAYOUT_VALIDATION),
                eq(ContractPdfWorkflowMetrics.Outcome.SUCCESS), any(Duration.class));
        verify(metrics).recordDuration(eq(ContractPdfWorkflowMetrics.Flow.PREVIEW),
                eq(ContractPdfWorkflowMetrics.Phase.FILE_SAVE),
                eq(ContractPdfWorkflowMetrics.Outcome.SUCCESS), any(Duration.class));
    }

    @Test
    void keywordLayoutFailureRecordsBoundedPreviewMetricsWithoutSavingAFile() {
        ContractTemplateVersion version = configuredVersion();
        ContractTemplatePreviewJobPayload payload = payload(version, List.of(keywordField()));
        AsyncJob job = runningJob(payload, List.of());
        RenderedContractDocument rendered = new RenderedContractDocument(
                "contract.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                new byte[] {1, 2, 3}
        );
        byte[] pdf = "%PDF".getBytes(StandardCharsets.UTF_8);
        ContractPdfDocument document = new ContractPdfDocument(
                "contract.pdf", pdf, checksum(pdf),
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)), List.of()
        );
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template()));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(renderer.render(any())).thenReturn(rendered);
        when(conversion.convert(any(), any(), any(), any(), any())).thenReturn(document);
        when(layoutValidator.validate(document, payload.signFields()))
                .thenThrow(ContractException.signKeywordNotFound());

        AsyncJobResult result = handler().handle(job);

        assertThat(result.succeeded()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_SIGN_KEYWORD_NOT_FOUND");
        verify(metrics).recordDuration(eq(ContractPdfWorkflowMetrics.Flow.PREVIEW),
                eq(ContractPdfWorkflowMetrics.Phase.LAYOUT_VALIDATION),
                eq(ContractPdfWorkflowMetrics.Outcome.FAILURE), any(Duration.class));
        verify(metrics).recordKeywordOutcome(
                ContractPdfWorkflowMetrics.Flow.PREVIEW,
                ContractPdfWorkflowMetrics.KeywordOutcome.NOT_FOUND
        );
        verify(files, org.mockito.Mockito.never()).savePreviewFile(any(), any(), any(), any());
    }

    @Test
    void unknownRemoteConversionStopsAutomaticRetriesWithOriginalCode() {
        ContractTemplateVersion version = configuredVersion();
        AsyncJob job = runningJob(payload(version), List.of());
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template()));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(renderer.render(any())).thenReturn(new RenderedContractDocument("pending.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", new byte[]{1, 2, 3}));
        when(conversion.convert(any(), any(), any(), any(), any())).thenThrow(ContractException.pdfConversionResultUnknown());
        var result = handler().handle(job);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN");
        verify(files, org.mockito.Mockito.never()).savePreviewFile(any(), any(), any(), any());
    }

    @Test
    void unknownRuntimeFailureReturnsOnlySafeCodeWithoutLeakingMessage() {
        ContractTemplateVersion version = configuredVersion();
        AsyncJob job = runningJob(payload(version), List.of());
        when(templates.findById(1L, 3101L)).thenReturn(Optional.of(template()));
        when(versions.findById(1L, 3201L)).thenReturn(Optional.of(version));
        when(renderer.render(any())).thenThrow(new IllegalStateException("SECRET_PROVIDER_MESSAGE"));

        AsyncJobResult result = handler().handle(job);

        assertThat(result.succeeded()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_PDF_CONVERSION_FAILED");
        assertThat(result.toString()).doesNotContain("SECRET_PROVIDER_MESSAGE");
    }

    @Test
    void rejectsUnknownPrivateCheckpointWithoutLeakingItIntoResult() {
        ContractTemplateVersion version = configuredVersion();
        AsyncJob job = runningJob(payload(version), List.of(
                AsyncJobStep.succeeded("provider-secret-step", Map.of("providerFileId", "SECRET-ID"))
        ));

        AsyncJobResult result = handler().handle(job);

        assertThat(result.succeeded()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_TEMPLATE_PREVIEW_STALE");
        assertThat(result.resultPayload()).isEmpty();
        assertThat(result.toString()).doesNotContain("provider-secret-step", "SECRET-ID");
        verifyNoInteractions(templates, versions, renderer, conversion, layoutValidator, files);
    }

    private ContractTemplatePreviewJobHandler handler() {
        return new ContractTemplatePreviewJobHandler(
                templates, versions, renderer, conversion, layoutValidator, files, new tools.jackson.databind.json.JsonMapper(), metrics,
                appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));
    }

    private static ContractTemplatePreviewJobPayload payload(ContractTemplateVersion version) {
        return payload(version, List.of());
    }

    private static ContractTemplatePreviewJobPayload payload(
            ContractTemplateVersion version,
            List<ContractSignFieldDefinition> signFields
    ) {
        String inputHash = ContractTemplatePreviewDigest.calculate(
                1L, 3101L, 3201L, 4101L, 7101L, 4201L,
                Map.of("contractNo", "C-UNSAVED"), signFields
        );
        return new ContractTemplatePreviewJobPayload(
                "3101", "3201", version.rowVersionNo(), "4101", "7101", "4201",
                Map.of("contractNo", "C-UNSAVED"), signFields, inputHash
        );
    }

    private static ContractSignFieldDefinition keywordField() {
        return new ContractSignFieldDefinition(
                "seal",
                "ourCompany",
                Map.of(EsignSignerType.ORGANIZATION, EsignSignAction.ORG_SEAL),
                EsignSignFieldPositionType.KEYWORD,
                null,
                null,
                null,
                "120",
                "40",
                "Company Seal",
                "0",
                "0",
                null,
                1,
                null
        );
    }

    private static AsyncJob runningJob(
            ContractTemplatePreviewJobPayload payload,
            List<AsyncJobStep> steps
    ) {
        String reuseKey = "ctpr-" + checksum(("101\n1\n3201\n" + payload.inputHash())
                .getBytes(StandardCharsets.UTF_8));
        String attemptKey = "ctpa-" + checksum((reuseKey + "\ninitial")
                .getBytes(StandardCharsets.UTF_8));
        return AsyncJob.rehydrate(
                101L, 1L, 9001L, AsyncJobRequester.system(),
                "contract_template_preview", "CONTRACT_TEMPLATE_PREVIEW", reuseKey,
                payload.toAsyncPayload(new tools.jackson.databind.json.JsonMapper()), 3, attemptKey,
                AsyncJobTriggerMode.SCHEDULED, 0, null, "trace-preview", NOW.minusSeconds(10),
                steps, AsyncJobStatus.RUNNING, 1, 10, "rendering", Map.of(), null,
                NOW.minusSeconds(10), NOW.minusSeconds(5), null, NOW, 0
        );
    }

    private static ContractTemplate template() {
        return new ContractTemplate(
                3101L, 1L, "SERVICE_AGREEMENT", "服务协议", "SERVICE_REQUEST",
                ContractTemplateStatus.ACTIVE, 3201L, null, 1001L, 1001L, NOW, NOW, 1
        );
    }

    private static ContractTemplateVersion configuredVersion() {
        return ContractTemplateVersion.draft(
                3201L, 1L, 3101L, 1, "v1", 4101L, 7101L, 4201L, 1001L, NOW
        ).saveConfiguration(
                4101L, 7101L, 4201L, Map.of("type", "object"), List.of(), List.of(),
                Map.of("contractNo", "C-001"),
                new ContractTemplateSigningPolicy(
                        3301L, 1L, 3201L, EsignSignMode.SEQUENTIAL, 7, false, NOW, NOW, 0
                ),
                SigningOptions.empty(), null, 1001L, NOW
        );
    }

    private static String checksum(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
