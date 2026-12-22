package io.saasforge.contract.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.domain.ContractGenerated;
import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.FormalContractSourceProof;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractFilePort.StoredContractFile;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContractGenerationApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");
    private static final Instant BOUND_AT = Instant.parse("2026-08-09T08:01:00Z");

    private static final FormalContractSourceProof.Attempt ATTEMPT = new FormalContractSourceProof.Attempt(9001L, 1, NOW);

    private final RecordingRepository instances = new RecordingRepository(instance());
    private final ContractTemplateVersionRepository versions = mock(ContractTemplateVersionRepository.class);
    private final ContractDocumentRenderPort renderer = mock(ContractDocumentRenderPort.class);
    private final ContractPdfConversionPort conversion = mock(ContractPdfConversionPort.class);
    private final ContractFilePort files = mock(ContractFilePort.class);
    private final EventPublisher events = mock(EventPublisher.class);
    private final ContractPdfWorkflowMetrics metrics = mock(ContractPdfWorkflowMetrics.class);
    private final ContractPdfLayoutValidator layoutValidator = new ContractPdfLayoutValidator();
    private ContractGenerationApplicationService service;
    private ContractPdfDocument pdf;
    private StoredContractFile stored;

    @BeforeEach
    void setUp() {
        ContractTemplateVersion version = ContractTemplateValidationServiceTest.validVersion();
        when(versions.findById(1L, 2101L)).thenReturn(Optional.of(version));
        when(renderer.render(any())).thenReturn(renderedDocx());
        pdf = pdfWithKeyword();
        stored = new StoredContractFile("FILE-PDF-1001", pdf.checksumSha256(), "application/pdf", BOUND_AT);
        doAnswer(invocation -> {
            ContractPdfConversionPort.PhaseObserver observer = invocation.getArgument(4);
            observer.record(
                    ContractPdfWorkflowMetrics.Phase.DOCUMENT_CONVERSION,
                    ContractPdfWorkflowMetrics.Outcome.SUCCESS,
                    Duration.ofMillis(17)
            );
            observer.record(
                    ContractPdfWorkflowMetrics.Phase.KEYWORD_QUERY,
                    ContractPdfWorkflowMetrics.Outcome.SUCCESS,
                    Duration.ofMillis(5)
            );
            return pdf;
        }).when(conversion).convert(any(), any(), any(), any(), any());
        when(files.saveGeneratedPdf(any(), any(), any())).thenReturn(stored);
        when(files.findAvailableGeneratedPdf(any(), any(), any())).thenReturn(Optional.of(stored));
        var jobs = mock(AsyncJobRepository.class);
        var job = AsyncJob.create(101L, 1L, ATTEMPT.jobId(), ContractApplicationService.GENERATE_JOB_TYPE,
                ContractApplicationService.INSTANCE_BIZ_TYPE, "5001", Map.of("contractInstanceId", "5001", "startSigning", false),
                3, ContractApplicationService.generateJobKey(5001L), AsyncJobTriggerMode.SCHEDULED, 0, null, null, NOW.minusSeconds(1));
        job.markRunning(NOW);
        when(jobs.findByIdForUpdate(101L, 1L, ATTEMPT.jobId())).thenReturn(Optional.of(job));
        service = new ContractGenerationApplicationService(
                instances,
                versions,
                renderer,
                conversion,
                layoutValidator,
                files,
                Clock.fixed(NOW, ZoneOffset.UTC),
                events,
                metrics,
                new ContractGenerationAttemptFence(jobs, Clock.fixed(NOW, ZoneOffset.UTC))
        );
    }

    @Test
    void preparePdfRendersFrozenDataConvertsWithJobIdValidatesAndStoresExactPdf() {
        ContractGenerationApplicationService.PreparedGeneratedContract prepared =
                service.preparePdf(context(), 5001L, ATTEMPT);

        assertThat(prepared.tenantId()).isEqualTo(101L);
        assertThat(prepared.sourceAppId()).isEqualTo(1L);
        assertThat(prepared.contractInstanceId()).isEqualTo(5001L);
        assertThat(prepared.expectedVersionNo()).isZero();
        assertThat(prepared.file()).isEqualTo(stored);

        ArgumentCaptor<ContractDocumentRenderPort.ContractRenderRequest> renderRequest =
                ArgumentCaptor.forClass(ContractDocumentRenderPort.ContractRenderRequest.class);
        verify(renderer).render(renderRequest.capture());
        assertThat(renderRequest.getValue().appId()).isEqualTo(1L);
        assertThat(renderRequest.getValue().documentTemplateId()).isEqualTo(8101L);
        assertThat(renderRequest.getValue().documentMappingId()).isEqualTo(9101L);
        assertThat(renderRequest.getValue().businessData()).containsEntry("customerName", "Acme Limited");

        ArgumentCaptor<ContractPdfConversionPort.SourceDocument> source =
                ArgumentCaptor.forClass(ContractPdfConversionPort.SourceDocument.class);
        ArgumentCaptor<List<ContractPdfConversionPort.KeywordQuery>> keywords = ArgumentCaptor.forClass(List.class);
        verify(conversion).convert(
                eq(context()),
                eq(9001L),
                source.capture(),
                keywords.capture(),
                any(ContractPdfConversionPort.PhaseObserver.class)
        );
        assertThat(source.getValue().filename()).isEqualTo("contract.docx");
        assertThat(source.getValue().content()).containsExactly(1, 2, 3);
        assertThat(keywords.getValue()).containsExactly(
                new ContractPdfConversionPort.KeywordQuery("ourSideSeal", "Company Seal")
        );
        var output = ArgumentCaptor.forClass(io.saasforge.contract.port.FormalContractOutputProof.class);
        verify(files).saveGeneratedPdf(eq(context()), output.capture(), eq(pdf));
        assertThat(output.getValue().generation().owner().instanceId()).isEqualTo(5001L);
        assertThat(output.getValue().generation().owner().attempt()).isEqualTo(ATTEMPT);
        assertThat(output.getValue().checksumSha256()).isEqualTo(pdf.checksumSha256());
        assertThat(instances.updateCount).isZero();
        verifyNoInteractions(events);
        verify(metrics).recordDuration(eq(ContractPdfWorkflowMetrics.Flow.FORMAL),
                eq(ContractPdfWorkflowMetrics.Phase.DOCUMENT_CONVERSION),
                eq(ContractPdfWorkflowMetrics.Outcome.SUCCESS), any(Duration.class));
        verify(metrics).recordDuration(eq(ContractPdfWorkflowMetrics.Flow.FORMAL),
                eq(ContractPdfWorkflowMetrics.Phase.KEYWORD_QUERY),
                eq(ContractPdfWorkflowMetrics.Outcome.SUCCESS), any(Duration.class));
        verify(metrics).recordDuration(eq(ContractPdfWorkflowMetrics.Flow.FORMAL),
                eq(ContractPdfWorkflowMetrics.Phase.LAYOUT_VALIDATION),
                eq(ContractPdfWorkflowMetrics.Outcome.SUCCESS), any(Duration.class));
        verify(metrics).recordDuration(eq(ContractPdfWorkflowMetrics.Flow.FORMAL),
                eq(ContractPdfWorkflowMetrics.Phase.FILE_SAVE),
                eq(ContractPdfWorkflowMetrics.Outcome.SUCCESS), any(Duration.class));
        verify(metrics).recordKeywordOutcome(
                ContractPdfWorkflowMetrics.Flow.FORMAL,
                ContractPdfWorkflowMetrics.KeywordOutcome.SELECTED
        );
    }

    @Test
    void invalidActualPdfLayoutDoesNotSaveMarkOrPublish() {
        byte[] content = "%PDF-invalid-layout".getBytes(StandardCharsets.UTF_8);
        ContractPdfDocument invalid = new ContractPdfDocument(
                "contract.pdf",
                content,
                checksum(content),
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of()
        );
        doReturn(invalid).when(conversion).convert(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> service.preparePdf(context(), 5001L, ATTEMPT))
                .isInstanceOfSatisfying(ContractException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("CONTRACT_SIGN_KEYWORD_NOT_FOUND"));

        verify(files, never()).saveGeneratedPdf(any(), any(), any());
        assertThat(instances.updateCount).isZero();
        verifyNoInteractions(events);
    }

    @Test
    void generatedPdfFileSaveFailureDoesNotMarkOrPublish() {
        when(files.saveGeneratedPdf(any(), any(), any()))
                .thenThrow(new IllegalStateException("storage unavailable"));

        assertThatThrownBy(() -> service.preparePdf(context(), 5001L, ATTEMPT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("storage unavailable");

        assertThat(instances.updateCount).isZero();
        verifyNoInteractions(events);
    }

    @Test
    void missingFrozenDocumentReferencesAreAStableSnapshotFailureBeforeExternalWork() {
        ContractTemplateVersion corrupt = ContractTemplateVersion.draft(
                2101L, 1L, 2001L, 1, "legacy", 1001L, NOW
        );
        when(versions.findById(1L, 2101L)).thenReturn(Optional.of(corrupt));

        assertThatThrownBy(() -> service.preparePdf(context(), 5001L, ATTEMPT))
                .isInstanceOfSatisfying(ContractException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("CONTRACT_INSTANCE_INVALID"));

        verifyNoInteractions(renderer, conversion, files, events);
        assertThat(instances.updateCount).isZero();
    }

    @Test
    void crossAppPrepareFailsBeforeRenderConversionOrFileWork() {
        assertThatThrownBy(() -> service.preparePdf(context(2L), 5001L, ATTEMPT))
                .isInstanceOfSatisfying(ContractException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("CONTRACT_INSTANCE_NOT_FOUND"));

        verifyNoInteractions(renderer, conversion, files, events);
        assertThat(instances.updateCount).isZero();
    }

    @Test
    void alreadyGeneratedPrepareReusesVerifiedPdfWithoutExternalWork() {
        instances.instance = instances.instance.markGenerated(stored.fileCode(), NOW);

        ContractGenerationApplicationService.PreparedGeneratedContract prepared =
                service.preparePdf(context(), 5001L, ATTEMPT);

        assertThat(prepared.expectedVersionNo()).isEqualTo(1L);
        assertThat(prepared.file()).isEqualTo(stored);
        verify(files).findAvailableGeneratedPdf(context(), 5001L, stored.fileCode());
        verifyNoInteractions(renderer, conversion, events);
        verify(files, never()).saveGeneratedPdf(any(), any(), any());
    }

    @Test
    void signingRetryReusesAndMarksTheSameVerifiedPdfWithoutUpdateOrDuplicateEvent() {
        instances.instance = instances.instance.markGenerated(stored.fileCode(), NOW).startSigning(NOW);

        ContractGenerationApplicationService.PreparedGeneratedContract prepared =
                service.preparePdf(context(), 5001L, ATTEMPT);
        ContractInstanceView result = service.markGenerated(context(), prepared);

        assertThat(prepared.expectedVersionNo()).isEqualTo(2L);
        assertThat(result.status()).isEqualTo(ContractInstanceStatus.SIGNING);
        assertThat(result.generatedFileCode()).isEqualTo(stored.fileCode());
        assertThat(instances.updateCount).isZero();
        verify(files, times(2)).findAvailableGeneratedPdf(context(), 5001L, stored.fileCode());
        verifyNoInteractions(renderer, conversion, events);
        verify(files, never()).saveGeneratedPdf(any(), any(), any());
    }

    @Test
    void signedRetryReusesTheSameVerifiedPdfWithoutRenderUpdateOrDuplicateEvent() {
        instances.instance = instances.instance.markGenerated(stored.fileCode(), NOW)
                .startSigning(NOW)
                .markSigned("FILE-SIGNED-1001", NOW);

        ContractGenerationApplicationService.PreparedGeneratedContract prepared =
                service.preparePdf(context(), 5001L, ATTEMPT);
        ContractInstanceView result = service.markGenerated(context(), prepared);

        assertThat(result.status()).isEqualTo(ContractInstanceStatus.SIGNED);
        assertThat(result.generatedFileCode()).isEqualTo(stored.fileCode());
        assertThat(result.signedFileCode()).isEqualTo("FILE-SIGNED-1001");
        assertThat(instances.updateCount).isZero();
        verify(files, times(2)).findAvailableGeneratedPdf(context(), 5001L, stored.fileCode());
        verifyNoInteractions(renderer, conversion, events);
        verify(files, never()).saveGeneratedPdf(any(), any(), any());
    }

    @ParameterizedTest
    @MethodSource("invalidIntegralSnapshotNumbers")
    void corruptSnapshotIntegerIsRejectedExactlyBeforeExternalWork(Object invalidOccurrence) {
        instances.instance = withKeywordOccurrence(invalidOccurrence);

        assertThatThrownBy(() -> service.preparePdf(context(), 5001L, ATTEMPT))
                .isInstanceOfSatisfying(ContractException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("CONTRACT_INSTANCE_INVALID"));

        verifyNoInteractions(renderer, conversion, files, events);
    }

    @Test
    void markGeneratedPublishesExactlyOnceAndSamePreparedRetryIsIdempotent() {
        ContractGenerationApplicationService.PreparedGeneratedContract prepared = prepared();

        ContractInstanceView first = service.markGenerated(context(), prepared);
        ContractInstanceView retry = service.markGenerated(context(), prepared);

        assertThat(first.status()).isEqualTo(ContractInstanceStatus.GENERATED);
        assertThat(retry.status()).isEqualTo(ContractInstanceStatus.GENERATED);
        assertThat(retry.generatedFileCode()).isEqualTo(stored.fileCode());
        assertThat(instances.updateCount).isEqualTo(1);
        verify(events, times(1)).publish(any(ContractGenerated.class), any(EventContext.class));

        ArgumentCaptor<ContractGenerated> event = ArgumentCaptor.forClass(ContractGenerated.class);
        ArgumentCaptor<EventContext> eventContext = ArgumentCaptor.forClass(EventContext.class);
        verify(events).publish(event.capture(), eventContext.capture());
        assertThat(event.getValue().payload())
                .containsEntry("tenantId", 101L)
                .containsEntry("sourceAppId", 1L)
                .containsEntry("generatedFileCode", stored.fileCode());
        assertThat(eventContext.getValue().values())
                .containsEntry("tenantId", "101")
                .containsEntry("sourceAppId", "1");
    }

    @Test
    void markGeneratedRejectsCrossAppBeforeFileOrEventWork() {
        assertThatThrownBy(() -> service.markGenerated(context(2L), prepared()))
                .isInstanceOfSatisfying(ContractException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("CONTRACT_INSTANCE_NOT_FOUND"));

        verifyNoInteractions(files, events);
        assertThat(instances.updateCount).isZero();
    }

    @Test
    void markGeneratedRejectsDescriptorMismatchWithoutUpdateOrEvent() {
        StoredContractFile rebound = new StoredContractFile(
                stored.fileCode(), stored.checksumSha256(), stored.contentType(), BOUND_AT.plusSeconds(1));
        when(files.findAvailableGeneratedPdf(context(), 5001L, stored.fileCode()))
                .thenReturn(Optional.of(rebound));

        assertThatThrownBy(() -> service.markGenerated(context(), prepared()))
                .isInstanceOfSatisfying(ContractException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("CONTRACT_INSTANCE_INVALID"));

        assertThat(instances.updateCount).isZero();
        verifyNoInteractions(events);
    }

    @Test
    void markGeneratedAbsorbsCasLoserOnlyWhenReloadHasSameGeneratedFile() {
        instances.concurrentGeneratedOnUpdate = true;

        ContractInstanceView result = service.markGenerated(context(), prepared());

        assertThat(result.status()).isEqualTo(ContractInstanceStatus.GENERATED);
        assertThat(result.generatedFileCode()).isEqualTo(stored.fileCode());
        assertThat(instances.updateCount).isEqualTo(1);
        verifyNoInteractions(events);
    }

    @Test
    void markFailedIsBestEffortAndSourceAppIsolated() {
        service.markFailed(101L, 2L, 5001L);
        assertThat(instances.instance.status()).isEqualTo(ContractInstanceStatus.PREPARING);

        instances.rejectUpdate = true;
        service.markFailed(101L, 1L, 5001L);

        assertThat(instances.instance.status()).isEqualTo(ContractInstanceStatus.PREPARING);
        verifyNoInteractions(events);
    }

    @Test
    void publicationRejectsAWorkerUsingAnotherJobsExecutionReference() {
        SecurityContext otherJob = SecurityContext.systemExecution(context().tenantContext(), context().appContext(),
                "trace-other-job", "async_job:9002");

        assertThatThrownBy(() -> service.markGenerated(otherJob, prepared()))
                .isInstanceOf(ContractException.class);
        assertThat(instances.instance.status()).isEqualTo(ContractInstanceStatus.PREPARING);
        verifyNoInteractions(events);
    }

    @Test
    void splitMethodsDeclareOnlyTheStateTransitionsTransactional() throws Exception {
        assertThat(ContractGenerationApplicationService.class.getDeclaredMethod(
                "preparePdf", SecurityContext.class, Long.class, FormalContractSourceProof.Attempt.class
        ).getAnnotation(Transactional.class)).isNull();
        assertThat(ContractGenerationApplicationService.class.getDeclaredMethod(
                "markGenerated", SecurityContext.class,
                ContractGenerationApplicationService.PreparedGeneratedContract.class
        ).getAnnotation(Transactional.class)).isNotNull();
        assertThat(ContractGenerationApplicationService.class.getDeclaredMethod(
                "markFailed", Long.class, Long.class, Long.class
        ).getAnnotation(Transactional.class)).isNotNull();
    }

    private ContractGenerationApplicationService.PreparedGeneratedContract prepared() {
        return new ContractGenerationApplicationService.PreparedGeneratedContract(
                101L, 1L, 5001L, 0, stored, ATTEMPT
        );
    }

    private static ContractDocumentRenderPort.RenderedContractDocument renderedDocx() {
        return new ContractDocumentRenderPort.RenderedContractDocument(
                "contract.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                new byte[] {1, 2, 3}
        );
    }

    private static ContractPdfDocument pdfWithKeyword() {
        byte[] content = "%PDF-formal".getBytes(StandardCharsets.UTF_8);
        return new ContractPdfDocument(
                "contract.pdf",
                content,
                checksum(content),
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "ourSideSeal",
                        "Company Seal",
                        List.of(new ContractPdfDocument.KeywordMatch(1, 1, "100", "200"))
                ))
        );
    }

    private static ContractInstance instance() {
        return ContractInstance.preparing(
                5001L, 101L, 1L, "ORDER", "ORD-1001", "CT-5001", 2001L, 2101L,
                "create-contract:ORD-1001", 1101L, 1201L, 1401L,
                Map.of("customerName", "Acme Limited"),
                Map.of("entityName", "Platform Console Limited"),
                List.of(Map.of("signerKey", "ourSide", "signerType", "ORGANIZATION")),
                Map.of("signMode", "SEQUENTIAL", "signDeadlineDays", 7),
                List.of(Map.ofEntries(
                        Map.entry("fieldKey", "ourSideSeal"),
                        Map.entry("signerKey", "ourSide"),
                        Map.entry("action", "ORG_SEAL"),
                        Map.entry("positionType", "KEYWORD"),
                        Map.entry("width", "120"),
                        Map.entry("height", "60"),
                        Map.entry("keyword", "Company Seal"),
                        Map.entry("keywordOffsetX", "0"),
                        Map.entry("keywordOffsetY", "0"),
                        Map.entry("keywordOccurrence", 1)
                )),
                NOW
        );
    }

    private static ContractInstance withKeywordOccurrence(Object occurrence) {
        ContractInstance current = instance();
        LinkedHashMap<String, Object> field = new LinkedHashMap<>(current.signFieldSnapshot().getFirst());
        field.put("keywordOccurrence", occurrence);
        return new ContractInstance(
                current.id(), current.tenantId(), current.sourceAppId(), current.bizType(), current.bizId(),
                current.contractNo(), current.templateId(), current.templateVersionId(),
                current.generatedFileCode(), current.signedFileCode(), current.status(), current.idempotencyKey(),
                current.signingEntityId(), current.signerProfileId(), current.sealProfileId(),
                current.variableSnapshot(), current.signingEntitySnapshot(), current.signerSnapshot(),
                current.signingPolicySnapshot(), List.of(Map.copyOf(field)), current.createdAt(),
                current.updatedAt(), current.versionNo()
        );
    }

    private static Stream<Object> invalidIntegralSnapshotNumbers() {
        return Stream.of(
                new BigDecimal("1.5"),
                new BigInteger("999999999999999999999999999999999999"),
                "1.5",
                "999999999999999999999999999999999999"
        );
    }

    private static SecurityContext context() {
        return context(1L);
    }

    private static SecurityContext context(Long appId) {
        return io.saasforge.security.SecurityContext.systemExecution(new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0), new AppContext(appId, "app-" + appId, "App " + appId, 0), "trace-contract", "async_job:" + ATTEMPT.jobId(), Set.of(), List.of());
    }

    private static String checksum(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static final class RecordingRepository implements ContractInstanceRepository {
        private ContractInstance instance;
        private int updateCount;
        private boolean rejectUpdate;
        private boolean concurrentGeneratedOnUpdate;

        private RecordingRepository(ContractInstance instance) {
            this.instance = instance;
        }

        @Override
        public Optional<ContractInstance> findById(Long tenantId, Long instanceId) {
            return instance.tenantId().equals(tenantId) && instance.id().equals(instanceId)
                    ? Optional.of(instance) : Optional.empty();
        }

        @Override
        public Optional<ContractInstance> findByIdForUpdate(Long tenantId, Long sourceAppId, Long instanceId) {
            return findById(tenantId, instanceId).filter(value -> sourceAppId.equals(value.sourceAppId()));
        }

        @Override
        public Optional<ContractInstance> findByIdempotencyKey(Long tenantId, String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public List<ContractInstance> findByBizIds(Long tenantId, String bizType, Collection<String> bizIds) {
            return List.of();
        }

        @Override
        public boolean insertIfAbsent(ContractInstance value) {
            return false;
        }

        @Override
        public boolean update(ContractInstance value, long expectedVersionNo) {
            updateCount++;
            if (concurrentGeneratedOnUpdate) {
                concurrentGeneratedOnUpdate = false;
                instance = instance.markGenerated(value.generatedFileCode(), value.updatedAt());
                return false;
            }
            if (rejectUpdate || instance.versionNo() != expectedVersionNo) {
                return false;
            }
            instance = value;
            return true;
        }

        @Override
        public java.util.List<io.saasforge.contract.domain.ContractInstance> findPage(
            Long tenantId,
            String contractNo,
            String bizType,
            String bizId,
            io.saasforge.contract.domain.ContractInstanceStatus status,
            long offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: findPage");
        }

        @Override
        public long count(
            Long tenantId,
            String contractNo,
            String bizType,
            String bizId,
            io.saasforge.contract.domain.ContractInstanceStatus status
    ) {
            throw new AssertionError("Unused repository capability: count");
        }

        @Override
        public long countBySourceAppAndTemplate(Long sourceAppId, Long templateId) {
            throw new AssertionError("Unused repository capability: countBySourceAppAndTemplate");
        }
}
}
