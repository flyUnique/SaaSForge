package io.saasforge.esign.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowArchived;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.EsignArchivePublicationApplicationService;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderPrepareFlowCommand;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignedFileDownload;
import io.saasforge.esign.port.EsignSourceFile;
import io.saasforge.esign.support.InMemoryEsignFlowRepository;
import io.saasforge.esign.support.RecordingAsyncJobRepository;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EsignArchiveSignedFileJobHandlerTest {

    private static final Instant NOW = Instant.parse("2026-07-27T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private InMemoryEsignFlowRepository flows;
    private RecordingFilePort filePort;
    private RecordingProviderPort provider;
    private RecordingEventPublisher events;
    private RecordingAsyncJobRepository jobs;
    private EsignArchiveSignedFileJobHandler handler;

    @BeforeEach
    void setUp() {
        flows = new InMemoryEsignFlowRepository();
        filePort = new RecordingFilePort();
        provider = new RecordingProviderPort();
        events = new RecordingEventPublisher();
        jobs = new RecordingAsyncJobRepository();
        handler = new EsignArchiveSignedFileJobHandler(
                flows, filePort, provider, new EsignArchivePublicationApplicationService(jobs, flows, events, CLOCK),
                appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L)
        );
    }

    @Test
    void archiveHandlerSavesSignedFileMarksCompletedAndPublishesArchiveEvent() {
        EsignFlow flow = completedPendingArchiveFlow();
        flows.save(flow);
        provider.signedFile = new EsignSignedFileDownload("signed.pdf", "application/pdf", new byte[] {7, 8, 9});
        filePort.nextSignedFileCode = "F_SIGNED";

        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), Map.of("flowId", String.valueOf(flow.id()))));

        assertThat(result.succeeded()).as(result.errorMessage()).isTrue();
        assertThat(result.resultPayload()).containsEntry("signedFileCode", "F_SIGNED");
        EsignFlow saved = flows.findById(flow.tenantId(), flow.id()).orElseThrow();
        assertThat(saved.status()).isEqualTo(EsignFlowStatus.COMPLETED);
        assertThat(saved.signedFileCode()).isEqualTo("F_SIGNED");
        assertThat(provider.downloads()).singleElement().satisfies(download -> {
            assertThat(download.tenantId()).isEqualTo(flow.tenantId());
            assertThat(download.providerFlowId()).isEqualTo("provider-flow-1");
        });
        assertThat(filePort.savedFiles()).singleElement().satisfies(savedFile -> {
            assertThat(savedFile.context().tenantId()).isEqualTo(flow.tenantId());
            assertThat(savedFile.bizType()).isEqualTo("order");
            assertThat(savedFile.bizId()).isEqualTo("123");
            assertThat(savedFile.filename()).isEqualTo("signed.pdf");
            assertThat(savedFile.contentType()).isEqualTo("application/pdf");
            assertThat(savedFile.content()).containsExactly(7, 8, 9);
            assertThat(savedFile.idempotencyKey()).isEqualTo("esign_signed_file:" + flow.id());
        });
        assertThat(events.published()).singleElement().isInstanceOf(EsignFlowArchived.class);
    }

    @Test
    void archiveHandlerNormalizesOctetStreamPdfDownloadContentType() {
        EsignFlow flow = completedPendingArchiveFlow();
        flows.save(flow);
        provider.signedFile = new EsignSignedFileDownload(
                "signed.pdf",
                "application/octet-stream",
                new byte[] {'%', 'P', 'D', 'F', '-', '1'}
        );

        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), Map.of("flowId", String.valueOf(flow.id()))));

        assertThat(result.succeeded()).as(result.errorMessage()).isTrue();
        assertThat(filePort.savedFiles()).singleElement().satisfies(savedFile ->
                assertThat(savedFile.contentType()).isEqualTo("application/pdf")
        );
    }

    @Test
    void archiveHandlerPermanentlyFailsWhenFlowIsNotPendingArchive() {
        EsignFlow flow = signUrlReadyFlow();
        flows.save(flow);

        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), Map.of("flowId", String.valueOf(flow.id()))));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(provider.downloads()).isEmpty();
        assertThat(filePort.savedFiles()).isEmpty();
        assertThat(events.published()).isEmpty();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.SIGN_URL_READY);
    }

    @Test
    void archiveHandlerReportsDownloadFailureAsRetryableJobFailure() {
        EsignFlow flow = completedPendingArchiveFlow();
        flows.save(flow);
        provider.failure = new IllegalStateException("download timeout");

        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), Map.of("flowId", String.valueOf(flow.id()))));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isTrue();
        assertThat(result.errorMessage()).contains("download timeout");
        assertThat(filePort.savedFiles()).isEmpty();
        assertThat(events.published()).isEmpty();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE);
    }

    @Test
    void archiveHandlerTreatsProviderRejectedDownloadAsRetryableJobFailure() {
        EsignFlow flow = completedPendingArchiveFlow();
        flows.save(flow);
        provider.failure = EsignException.providerRejected();

        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), Map.of("flowId", String.valueOf(flow.id()))));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isTrue();
        assertThat(result.errorMessage()).contains("esign provider rejected");
        assertThat(filePort.savedFiles()).isEmpty();
        assertThat(events.published()).isEmpty();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE);
    }

    @Test
    void archiveHandlerReportsSignedFileAccessDeniedAsPermanentJobFailure() {
        EsignFlow flow = completedPendingArchiveFlow();
        flows.save(flow);
        provider.signedFile = new EsignSignedFileDownload("signed.pdf", "application/pdf", new byte[] {7, 8, 9});
        filePort.failure = new FileAccessDeniedException("signed file replacement is denied");

        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), Map.of("flowId", String.valueOf(flow.id()))));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).contains("signed file replacement is denied");
        assertThat(events.published()).isEmpty();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE);
    }

    private static EsignFlow completedPendingArchiveFlow() {
        return signUrlReadyFlow().markCompletedPendingArchive(
                Map.of("eventType", "FLOW_COMPLETED"),
                Instant.parse("2026-07-27T07:30:00Z"),
                NOW.plusSeconds(1)
        );
    }

    private static EsignFlow signUrlReadyFlow() {
        return EsignFlow.create(
                1001L,
                "ES1001",
                1L,
                1L,
                EsignProvider.ESIGNBAO,
                "order",
                "123",
                "F_SOURCE",
                EsignSignMode.PARALLEL,
                Instant.parse("2026-08-03T10:00:00Z"),
                "order:123:esign:v1",
                NOW
        ).markSignUrlReady(
                "provider-flow-1",
                "provider-file-1",
                NOW.plusSeconds(1)
        );
    }

    @Test
    void rejectsAnUnregisteredSourceAppBeforeDownloadingTheSignedFile() {
        EsignFlow flow = completedPendingArchiveFlow();
        flows.save(flow);
        provider.signedFile = new EsignSignedFileDownload("signed.pdf", "application/pdf", new byte[] {7, 8, 9});
        handler = new EsignArchiveSignedFileJobHandler(flows, filePort, provider,
                new EsignArchivePublicationApplicationService(jobs, flows, events, CLOCK), appId -> {
            throw new IllegalArgumentException("source App is not registered");
        });

        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), Map.of("flowId", flow.id().toString())));

        assertThat(result.succeeded()).isFalse();
        assertThat(provider.downloads()).isEmpty();
        assertThat(filePort.savedFiles()).isEmpty();
        assertThat(events.published()).isEmpty();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE);
    }

    @Test
    void rejectsAnotherAppBeforeAnyProviderOrFileSideEffect() {
        EsignFlow flow = completedPendingArchiveFlow();
        flows.save(flow);
        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), 2L,
                Map.of("flowId", String.valueOf(flow.id()), "providerSmsNoticeEnabled", "true")));
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).contains("App");
        assertThat(provider.downloads()).isEmpty();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status()).isEqualTo(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE);
    }

    @Test
    void rejectsNoncanonicalFlowIdentityEvenWhenItWouldResolveToAnExistingFlow() {
        EsignFlow flow = completedPendingArchiveFlow();
        flows.save(flow);
        for (String value : List.of("+" + flow.id(), "0" + flow.id())) {
            AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(),
                    Map.of("flowId", value, "providerSmsNoticeEnabled", "true")));
            assertThat(result.succeeded()).isFalse();
            assertThat(result.retryable()).isFalse();
            assertThat(result.errorMessage()).contains("flowId");
        }
        assertThat(provider.downloads()).isEmpty();
    }

    @Test
    void lateCancellationKeepsFlowPendingAndSuppressesPublication() {
        EsignFlow flow = completedPendingArchiveFlow();
        flows.save(flow);
        provider.signedFile = new EsignSignedFileDownload("signed.pdf", "application/pdf", new byte[]{7, 8, 9});
        var job = jobWithPayload(flow.tenantId(), Map.of("flowId", flow.id().toString()));
        filePort.duringWrite = () -> job.requestCancellation(NOW.plusSeconds(1));

        assertThat(handler.handle(job).succeeded()).isFalse();
        assertThat(events.published()).isEmpty();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE);
    }

    @Test
    void anAlreadyPublishedArchiveReturnsItsOriginalFileWithoutAnotherProviderCall() {
        EsignFlow flow = completedPendingArchiveFlow().markCompleted("F_ARCHIVED", NOW.plusSeconds(3), NOW.plusSeconds(3));
        flows.save(flow);
        var job = jobWithPayload(flow.tenantId(), Map.of("flowId", flow.id().toString()));

        assertThat(handler.handle(job).resultPayload()).containsEntry("signedFileCode", "F_ARCHIVED");
        assertThat(provider.downloads()).isEmpty();
        assertThat(events.published()).isEmpty();
    }

    private AsyncJob jobWithPayload(Long tenantId, Map<String, Object> payload) {
        return jobWithPayload(tenantId, 1L, payload);
    }

    private AsyncJob jobWithPayload(Long tenantId, Long sourceAppId, Map<String, Object> payload) {
        var job = AsyncJob.create(
                tenantId,
                sourceAppId,
                9002L,
                EsignArchiveSignedFileJobHandler.JOB_TYPE,
                "esign_flow",
                String.valueOf(payload.get("flowId")),
                payload,
                3,
                EsignArchiveSignedFileJobHandler.JOB_TYPE + ":" + payload.get("flowId"),
                null,
                0,
                null,
                "trace-esign",
                NOW
        );
        job.markRunning(NOW);
        jobs.insert(job);
        return job;
    }

    private static final class RecordingFilePort implements io.saasforge.esign.port.EsignFilePort {

        private final List<SavedFile> savedFiles = new ArrayList<>();
        private String nextSignedFileCode = "F_DEFAULT_SIGNED";
        private RuntimeException failure;
        private Runnable duringWrite = () -> { };

        @Override
        public EsignSourceFile openSourceFile(SecurityContext context, String fileCode, String bizType, String bizId) {
            throw new UnsupportedOperationException("not needed by archive handler tests");
        }

        @Override
        public String saveSignedFileReplacingActiveRole(
                SecurityContext context,
                String bizType,
                String bizId,
                String filename,
                String contentType,
                byte[] content,
                String idempotencyKey
        ) {
            if (failure != null) {
                throw failure;
            }
            savedFiles.add(new SavedFile(context, bizType, bizId, filename, contentType, content.clone(), idempotencyKey));
            duringWrite.run();
            return nextSignedFileCode;
        }

        List<SavedFile> savedFiles() {
            return List.copyOf(savedFiles);
        }
    }

    private static final class RecordingProviderPort implements EsignProviderPort {

        private final List<Download> downloads = new ArrayList<>();
        private EsignSignedFileDownload signedFile;
        private RuntimeException failure;

        @Override
        public EsignProvider provider() {
            return EsignProvider.ESIGNBAO;
        }

        @Override
        public EsignProviderCreatedFlow createFlow(EsignProviderPrepareFlowCommand command) {
            throw new UnsupportedOperationException("not needed by archive handler tests");
        }

        @Override
        public EsignProviderPreparedSigner prepareSigner(String providerFlowId, EsignSigner signer) {
            throw new UnsupportedOperationException("not needed by archive handler tests");
        }

        @Override
        public EsignProviderCallback verifyAndParseCallback(EsignProviderCallbackRequest request) {
            throw new UnsupportedOperationException("not needed by archive handler tests");
        }

        @Override
        public EsignSignedFileDownload downloadSignedFile(long tenantId, String providerFlowId) {
            downloads.add(new Download(tenantId, providerFlowId));
            if (failure != null) {
                throw failure;
            }
            return signedFile;
        }

        List<Download> downloads() {
            return List.copyOf(downloads);
        }
    }

    private static final class RecordingEventPublisher implements EventPublisher {

        private final List<DomainEvent> published = new ArrayList<>();

        @Override
        public EventEnvelope publish(DomainEvent event, EventContext context) {
            published.add(event);
            return new EventEnvelope(
                    "event-1",
                    event.eventType(),
                    event.schemaVersion(),
                    event.aggregateType(),
                    event.aggregateId(),
                    NOW,
                    event.payload(),
                    context.values()
            );
        }

        List<DomainEvent> published() {
            return List.copyOf(published);
        }
    }

    private record Download(long tenantId, String providerFlowId) {
    }

    private record SavedFile(
            SecurityContext context,
            String bizType,
            String bizId,
            String filename,
            String contentType,
            byte[] content,
            String idempotencyKey
    ) {
        private SavedFile {
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }
    }
}
