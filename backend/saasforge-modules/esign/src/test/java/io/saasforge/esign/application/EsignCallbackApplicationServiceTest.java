package io.saasforge.esign.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.esign.application.command.HandleEsignCallbackCommand;
import io.saasforge.esign.domain.EsignCallbackEventType;
import io.saasforge.esign.domain.EsignCallbackProcessedResult;
import io.saasforge.esign.domain.EsignCallbackRecord;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowCancelled;
import io.saasforge.esign.domain.EsignFlowExpired;
import io.saasforge.esign.domain.EsignFlowRejected;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerStatus;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.port.EsignCallbackRecordRepository;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderPrepareFlowCommand;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignedFileDownload;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.esign.support.InMemoryEsignFlowRepository;
import io.saasforge.esign.support.InMemoryEsignSignerRepository;
import io.saasforge.esign.support.RecordingAsyncJobRepository;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.TenantIds;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class EsignCallbackApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-27T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private InMemoryEsignFlowRepository flows;
    private InMemoryEsignSignerRepository signers;
    private RecordingCallbackRecordRepository callbacks;
    private RecordingAsyncJobRepository asyncJobs;
    private StubProviderPort provider;
    private RecordingEventPublisher events;
    private AppContextResolver appContextResolver;
    private EsignCallbackApplicationService service;

    @BeforeEach
    void setUp() {
        flows = new InMemoryEsignFlowRepository();
        signers = new InMemoryEsignSignerRepository();
        callbacks = new RecordingCallbackRecordRepository();
        asyncJobs = new RecordingAsyncJobRepository();
        provider = new StubProviderPort();
        events = new RecordingEventPublisher();
        appContextResolver = appId -> {
            if (Long.valueOf(1L).equals(appId)) {
                return new AppContext(1L, "app-one", "App One", 0L);
            }
            if (Long.valueOf(2L).equals(appId)) {
                return new AppContext(2L, "partner", "Partner App", 3L);
            }
            throw new IllegalArgumentException("unknown appId=" + appId);
        };
        AtomicLong ids = new AtomicLong(10L);
        service = new EsignCallbackApplicationService(
                flows,
                signers,
                callbacks,
                new AsyncJobService(asyncJobs, ids::incrementAndGet, CLOCK, controlledThreadTrigger()),
                List.of(provider),
                events,
                appContextResolver,
                ids::incrementAndGet,
                CLOCK
        );
    }

    private static io.saasforge.asynctask.port.AsyncJobTrigger controlledThreadTrigger() {
        var trigger = org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD))
                .thenReturn(true);
        return trigger;
    }

    @Test
    void signerCompletedCallbackDoesNotArchiveUntilAllRequiredSignersSigned() {
        EsignFlow flow = readyFlow(EsignSignMode.PARALLEL);
        flows.insertIfAbsent(flow);
        signers.saveAll(List.of(
                readySigner(11L, "customer_1001", "provider-signer-1"),
                readySigner(12L, "company_2001", "provider-signer-2")
        ));
        provider.callback = signedCallback("evt-signer-1", "provider-flow-1", "provider-signer-1");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.archiveJobId()).isNull();
        assertThat(flows.findById(10L, flow.id()).orElseThrow().status()).isEqualTo(EsignFlowStatus.SIGNING);
        assertThat(signers.findByFlowId(10L, flow.id()))
                .filteredOn(signer -> signer.signerKey().equals("customer_1001"))
                .singleElement()
                .extracting(EsignSigner::status)
                .isEqualTo(EsignSignerStatus.SIGNED);
    }

    @Test
    void signerCallbackFallsBackToSignerKeyOnlyWithinProviderFlow() {
        EsignFlow flow = readyFlow(EsignSignMode.PARALLEL);
        flows.insertIfAbsent(flow);
        signers.saveAll(List.of(
                readySigner(11L, flow.id(), "customer_1001", "stored-provider-signer", 1),
                readySigner(99L, 99L, "customer_1001", "other-flow-provider-signer", 1)
        ));
        provider.callback = signedCallback(
                "evt-signer-key", "provider-flow-1", "callback-provider-signer", "customer_1001");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.SUCCEEDED);
        assertThat(signers.findByFlowId(10L, flow.id())).singleElement()
                .extracting(EsignSigner::status)
                .isEqualTo(EsignSignerStatus.SIGNED);
        assertThat(signers.findByFlowId(10L, 99L)).singleElement()
                .extracting(EsignSigner::status)
                .isEqualTo(EsignSignerStatus.SIGN_URL_READY);
    }

    @Test
    void sequentialSignerCallbackSubmitsPrepareJobForNextOrder() {
        EsignFlow flow = readyFlow(EsignSignMode.SEQUENTIAL);
        flows.insertIfAbsent(flow);
        signers.saveAll(List.of(
                readySigner(11L, flow.id(), "customer_1001", "provider-signer-1", 1),
                pendingSigner(12L, flow.id(), "company_2001", 2)
        ));
        provider.callback = signedCallback("evt-sequential-1", "provider-flow-1", "provider-signer-1");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.archiveJobId()).isNull();
        assertThat(flows.findById(10L, flow.id()).orElseThrow().status()).isEqualTo(EsignFlowStatus.SIGNING);
        assertThat(signers.findByFlowId(10L, flow.id()))
                .filteredOn(signer -> signer.signOrder() == 2)
                .singleElement()
                .extracting(EsignSigner::status, EsignSigner::signUrl)
                .containsExactly(EsignSignerStatus.PENDING, null);
        assertThat(asyncJobs.submitted()).singleElement().satisfies(job -> {
            assertThat(job.jobType()).isEqualTo("esign_prepare_flow");
            assertThat(job.payload()).containsEntry("flowId", String.valueOf(flow.id()));
            assertThat(job.idempotencyKey()).isEqualTo("esign_prepare_flow:" + flow.id() + ":order:2");
        });
    }

    @Test
    void finalSignerCompletedCallbackPublishesCompletionBeforeArchiveAndSubmitsArchiveJob() {
        EsignFlow flow = signingFlow(EsignSignMode.PARALLEL);
        flows.insertIfAbsent(flow);
        signers.saveAll(List.of(
                signedSigner(11L, "customer_1001", "provider-signer-1"),
                readySigner(12L, "company_2001", "provider-signer-2")
        ));
        provider.callback = signedCallback("evt-signer-2", "provider-flow-1", "provider-signer-2");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.archiveJobId()).isNotNull();
        assertThat(flows.findById(10L, flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE);
        assertThat(events.published())
                .filteredOn(io.saasforge.esign.domain.EsignFlowCompleted.class::isInstance)
                .singleElement()
                .satisfies(event -> {
                    io.saasforge.esign.domain.EsignFlowCompleted completed =
                            (io.saasforge.esign.domain.EsignFlowCompleted) event;
                    assertThat(completed.signedFileCode()).isNull();
                    assertThat(completed.archivedAt()).isNull();
                });
    }

    @Test
    void rejectedSequentialSignerDoesNotActivateNextOrderOrArchive() {
        EsignFlow flow = readyFlow(EsignSignMode.SEQUENTIAL);
        flows.insertIfAbsent(flow);
        signers.saveAll(List.of(
                readySigner(11L, flow.id(), "customer_1001", "provider-signer-1", 1),
                pendingSigner(12L, flow.id(), "company_2001", 2)
        ));
        provider.callback = rejectedSignerCallback(
                "evt-signer-3", "provider-flow-1", "provider-signer-1", "customer refused");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.SUCCEEDED);
        assertThat(result.archiveJobId()).isNull();
        assertThat(flows.findById(10L, flow.id()).orElseThrow().status()).isEqualTo(EsignFlowStatus.REJECTED);
        assertThat(signers.findByFlowId(10L, flow.id())).satisfiesExactlyInAnyOrder(
                signer -> {
                    assertThat(signer.signerKey()).isEqualTo("customer_1001");
                    assertThat(signer.status()).isEqualTo(EsignSignerStatus.REJECTED);
                    assertThat(signer.rejectReason()).isEqualTo("customer refused");
                },
                signer -> {
                    assertThat(signer.signerKey()).isEqualTo("company_2001");
                    assertThat(signer.status()).isEqualTo(EsignSignerStatus.PENDING);
                    assertThat(signer.signUrl()).isNull();
                }
        );
        assertThat(asyncJobs.submitted()).isEmpty();
        assertThat(events.published()).singleElement().satisfies(event -> {
            EsignFlowRejected rejected = (EsignFlowRejected) event;
            assertThat(rejected.rejectedSignerKey()).isEqualTo("customer_1001");
            assertThat(rejected.rejectReason()).isEqualTo("customer refused");
        });
    }

    @Test
    void rejectedSignerCallbackAfterFlowRejectedPublishesSignerAwareRejectedEvent() {
        EsignFlow flow = readyFlow(EsignSignMode.SEQUENTIAL)
                .markRejected(
                        Map.of("statusDescription", "没有联系地址"),
                        NOW,
                        "没有联系地址",
                        NOW
                );
        flows.insertIfAbsent(flow);
        signers.saveAll(List.of(
                readySigner(11L, flow.id(), "OUR_COMPANY", "provider-signer-1", 1),
                pendingSigner(12L, flow.id(), "CUSTOMER", 2)
        ));
        provider.callback = rejectedSignerCallback(
                "evt-signer-after-flow-rejected",
                "provider-flow-1",
                "provider-signer-1",
                "没有联系地址"
        );

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.SUCCEEDED);
        assertThat(signers.findByFlowId(10L, flow.id()))
                .filteredOn(signer -> signer.signerKey().equals("OUR_COMPANY"))
                .singleElement()
                .satisfies(signer -> {
                    assertThat(signer.status()).isEqualTo(EsignSignerStatus.REJECTED);
                    assertThat(signer.rejectReason()).isEqualTo("没有联系地址");
                });
        assertThat(events.published()).singleElement().satisfies(event -> {
            EsignFlowRejected rejected = (EsignFlowRejected) event;
            assertThat(rejected.rejectedSignerKey()).isEqualTo("OUR_COMPANY");
            assertThat(rejected.rejectReason()).isEqualTo("没有联系地址");
        });
    }

    @Test
    void signerCallbackWithoutMatchingSignerRecordsFailure() {
        EsignFlow flow = readyFlow(EsignSignMode.PARALLEL);
        flows.insertIfAbsent(flow);
        signers.saveAll(List.of(readySigner(11L, "customer_1001", "provider-signer-1")));
        provider.callback = signedCallback("evt-signer-4", "provider-flow-1", "provider-signer-missing");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.FAILED);
        assertThat(flows.findById(10L, flow.id()).orElseThrow().status()).isEqualTo(EsignFlowStatus.SIGN_URL_READY);
        assertThat(signers.findByFlowId(10L, flow.id())).singleElement()
                .extracting(EsignSigner::status)
                .isEqualTo(EsignSignerStatus.SIGN_URL_READY);
    }

    @Test
    void concurrentDuplicateSignerCallbackContinuesWithoutPublishingSignerEventAgain() {
        ConcurrentSignerRepository raceSigners = new ConcurrentSignerRepository();
        RecordingCallbackRecordRepository raceCallbacks = new RecordingCallbackRecordRepository();
        RecordingAsyncJobRepository raceAsyncJobs = new RecordingAsyncJobRepository();
        AtomicLong ids = new AtomicLong(40L);
        EsignCallbackApplicationService raceService = new EsignCallbackApplicationService(
                flows,
                raceSigners,
                raceCallbacks,
                new AsyncJobService(raceAsyncJobs, ids::incrementAndGet, CLOCK, controlledThreadTrigger()),
                List.of(provider),
                events,
                appContextResolver,
                ids::incrementAndGet,
                CLOCK
        );
        EsignFlow flow = readyFlow(EsignSignMode.PARALLEL);
        flows.insertIfAbsent(flow);
        raceSigners.saveAll(List.of(readySigner(11L, "customer_1001", "provider-signer-1")));
        raceSigners.failNextSaveAfterSaving();
        provider.callback = signedCallback("evt-signer-concurrent", "provider-flow-1", "provider-signer-1");

        EsignCallbackHandleResult result = raceService.handle(validCommand());

        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.SUCCEEDED);
        assertThat(raceSigners.findByFlowId(10L, flow.id())).singleElement()
                .extracting(EsignSigner::status)
                .isEqualTo(EsignSignerStatus.SIGNED);
        assertThat(raceAsyncJobs.submitted()).singleElement();
        assertThat(events.published())
                .noneMatch(io.saasforge.esign.domain.EsignSignerSigned.class::isInstance)
                .anyMatch(io.saasforge.esign.domain.EsignFlowCompleted.class::isInstance);
    }

    @Test
    void concurrentDistinctSignerCallbacksRetryAggregationAndArchiveWhenBothAreSigned() {
        ConcurrentSignerAggregationFlowRepository raceFlows = new ConcurrentSignerAggregationFlowRepository();
        InMemoryEsignSignerRepository raceSigners = new InMemoryEsignSignerRepository();
        RecordingCallbackRecordRepository raceCallbacks = new RecordingCallbackRecordRepository();
        RecordingAsyncJobRepository raceAsyncJobs = new RecordingAsyncJobRepository();
        AtomicLong ids = new AtomicLong(30L);
        EsignCallbackApplicationService raceService = new EsignCallbackApplicationService(
                raceFlows,
                raceSigners,
                raceCallbacks,
                new AsyncJobService(raceAsyncJobs, ids::incrementAndGet, CLOCK, controlledThreadTrigger()),
                List.of(provider),
                events,
                appContextResolver,
                ids::incrementAndGet,
                CLOCK
        );
        EsignFlow flow = readyFlow(EsignSignMode.PARALLEL);
        EsignSigner secondSigner = readySigner(12L, "company_2001", "provider-signer-2");
        raceFlows.save(flow);
        raceSigners.saveAll(List.of(
                readySigner(11L, "customer_1001", "provider-signer-1"),
                secondSigner
        ));
        raceFlows.failNextSaveAfter(() -> raceSigners.saveAll(List.of(
                secondSigner.markSigned(Map.of("eventId", "evt-signer-2"), NOW, NOW)
        )));
        provider.callback = signedCallback("evt-signer-1", "provider-flow-1", "provider-signer-1");

        EsignCallbackHandleResult result = raceService.handle(validCommand());

        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.SUCCEEDED);
        assertThat(result.archiveJobId()).isNotNull();
        assertThat(raceFlows.findById(10L, flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE);
        assertThat(raceSigners.findByFlowId(10L, flow.id()))
                .extracting(EsignSigner::status)
                .containsOnly(EsignSignerStatus.SIGNED);
        assertThat(raceAsyncJobs.submitted()).singleElement();
    }

    @Test
    void duplicateProviderEventIsIgnoredWithoutSubmittingArchiveAgain() {
        callbacks.save(EsignCallbackRecord.succeeded(
                10L,
                1L,
                EsignProvider.ESIGNBAO,
                "evt-1",
                "FLOW_COMPLETED",
                "provider-flow-1",
                100L,
                "digest-1",
                Map.of("eventId", "evt-1"),
                NOW
        ));
        provider.callback = completedCallback("evt-1", "provider-flow-1");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.duplicate()).isTrue();
        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.DUPLICATE);
        assertThat(asyncJobs.submitted()).isEmpty();
        assertThat(events.published()).isEmpty();
    }

    @Test
    void completedCallbackMarksPendingArchiveAndSubmitsArchiveJob() {
        EsignFlow flow = readyFlowWithProviderFlowId("provider-flow-1");
        flows.save(flow);
        provider.callback = completedCallback("evt-2", "provider-flow-1");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.duplicate()).isFalse();
        EsignFlow saved = flows.findById(flow.tenantId(), flow.id()).orElseThrow();
        assertThat(saved.status()).isEqualTo(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE);
        assertThat(saved.completedAt()).isEqualTo(provider.callback.occurredAt());
        assertThat(callbacks.records()).singleElement()
                .extracting(EsignCallbackRecord::processedResult)
                .isEqualTo(EsignCallbackProcessedResult.SUCCEEDED);
        assertThat(asyncJobs.submitted()).singleElement().satisfies(job -> {
            assertThat(job.tenantId()).isEqualTo(flow.tenantId());
            assertThat(job.sourceAppId()).isEqualTo(flow.sourceAppId());
            assertThat(job.jobType()).isEqualTo("esign_archive_signed_file");
            assertThat(job.bizType()).isEqualTo("esign_flow");
            assertThat(job.bizId()).isEqualTo(String.valueOf(flow.id()));
            assertThat(job.payload()).containsEntry("flowId", String.valueOf(flow.id()));
            assertThat(job.maxAttempts()).isEqualTo(10);
            assertThat(job.idempotencyKey()).isEqualTo("esign_archive_signed_file:" + flow.id());
            assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        });
    }

    @Test
    void flowCompletedCallbackReconcilesAllRequiredSignersAsSigned() {
        EsignFlow flow = readyFlow(EsignSignMode.SEQUENTIAL);
        flows.save(flow);
        signers.saveAll(List.of(
                readySigner(11L, flow.id(), "customer_1001", "provider-signer-1", 1),
                pendingSigner(12L, flow.id(), "company_2001", 2)
        ));
        provider.callback = completedCallback("evt-flow-completed", "provider-flow-1");

        service.handle(validCommand());

        assertThat(signers.findByFlowId(10L, flow.id()))
                .extracting(EsignSigner::status)
                .containsOnly(EsignSignerStatus.SIGNED);
        assertThat(flows.findById(10L, flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.COMPLETED_PENDING_ARCHIVE);
    }

    @Test
    void rejectedCallbackMarksRejectedAndPublishesRejectedEvent(CapturedOutput output) {
        EsignFlow flow = readyFlowWithProviderFlowId("provider-flow-1");
        flows.save(flow);
        provider.callback = rejectedCallback("evt-3", "provider-flow-1", "没有联系地址");

        service.handle(validCommand());

        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.REJECTED);
        assertThat(asyncJobs.submitted()).isEmpty();
        assertThat(events.published()).singleElement().satisfies(event -> {
            EsignFlowRejected rejected = (EsignFlowRejected) event;
            assertThat(rejected.rejectedSignerKey()).isNull();
            assertThat(rejected.rejectReason()).isEqualTo("没有联系地址");
        });
        assertThat(output.getOut())
                .contains("esignCallbackProcessed provider=ESIGNBAO")
                .contains("providerEventId=evt-3")
                .contains("eventType=FLOW_REJECTED")
                .contains("providerFlowId=provider-flow-1")
                .contains("flowId=" + flow.id())
                .contains("duplicate=false")
                .contains("result=SUCCEEDED")
                .doesNotContain("没有联系地址")
                .doesNotContain("digest-evt-3");
    }

    @Test
    void expiredCallbackMarksExpiredAndPublishesExpiredEvent() {
        EsignFlow flow = readyFlowWithProviderFlowId("provider-flow-1");
        flows.save(flow);
        provider.callback = expiredCallback("evt-5", "provider-flow-1");

        service.handle(validCommand());

        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.EXPIRED);
        assertThat(asyncJobs.submitted()).isEmpty();
        assertThat(events.published()).singleElement().isInstanceOf(EsignFlowExpired.class);
    }

    @Test
    void callbackEventContextUsesTenantAndNonDefaultAppFromPersistedFlow() {
        EsignFlow flow = readyFlowWithProviderFlowId("provider-flow-2", 2L);
        flows.save(flow);
        provider.callback = expiredCallback("evt-app-context", "provider-flow-2");

        service.handle(validCommand());

        assertThat(events.contexts()).singleElement().satisfies(context -> assertThat(context.values())
                .containsEntry("tenantId", "10")
                .containsEntry("sourceAppId", "2")
                .containsEntry("sourceAppCode", "partner")
                .containsEntry("sourceAppName", "Partner App")
                .containsEntry("sourceAppVersion", "3")
                .containsEntry("executionSourceType", "PROVIDER_CALLBACK")
                .containsEntry("executionSourceId", "ESIGNBAO:evt-app-context")
                .doesNotContainKeys("principalType", "principalId"));
    }

    @Test
    void flowExpiredCallbackReconcilesOnlyNonTerminalSigners() {
        EsignFlow flow = readyFlowWithProviderFlowId("provider-flow-1");
        flows.save(flow);
        signers.saveAll(List.of(
                readySigner(11L, flow.id(), "customer_1001", "provider-signer-1", 1),
                pendingSigner(12L, flow.id(), "company_2001", 2),
                signedSigner(13L, "director_3001", "provider-signer-3")
        ));
        provider.callback = expiredCallback("evt-flow-expired", "provider-flow-1");

        service.handle(validCommand());

        assertThat(signers.findByFlowId(10L, flow.id()))
                .extracting(EsignSigner::status)
                .containsExactly(EsignSignerStatus.EXPIRED, EsignSignerStatus.EXPIRED, EsignSignerStatus.SIGNED);
    }

    @Test
    void cancelledCallbackMarksCancelledAndPublishesCancelledEvent() {
        EsignFlow flow = readyFlowWithProviderFlowId("provider-flow-1");
        flows.save(flow);
        provider.callback = cancelledCallback("evt-6", "provider-flow-1");

        service.handle(validCommand());

        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.CANCELLED);
        assertThat(asyncJobs.submitted()).isEmpty();
        assertThat(events.published()).singleElement().isInstanceOf(EsignFlowCancelled.class);
    }

    @Test
    void flowCancelledCallbackReconcilesNonTerminalSigners() {
        EsignFlow flow = readyFlowWithProviderFlowId("provider-flow-1");
        flows.save(flow);
        signers.saveAll(List.of(
                readySigner(11L, flow.id(), "customer_1001", "provider-signer-1", 1),
                pendingSigner(12L, flow.id(), "company_2001", 2)
        ));
        provider.callback = cancelledCallback("evt-flow-cancelled", "provider-flow-1");

        service.handle(validCommand());

        assertThat(signers.findByFlowId(10L, flow.id()))
                .extracting(EsignSigner::status)
                .containsOnly(EsignSignerStatus.CANCELLED);
    }

    @Test
    void ignoredCallbackIsRecordedWithoutChangingFlow() {
        EsignFlow flow = readyFlowWithProviderFlowId("provider-flow-1");
        flows.save(flow);
        provider.callback = ignoredCallback("evt-7", "provider-flow-1");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.IGNORED);
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.SIGN_URL_READY);
        assertThat(callbacks.records()).singleElement()
                .extracting(EsignCallbackRecord::processedResult)
                .isEqualTo(EsignCallbackProcessedResult.IGNORED);
        assertThat(asyncJobs.submitted()).isEmpty();
        assertThat(events.published()).isEmpty();
    }

    @Test
    void incompatibleTerminalFlowRecordsFailedCallback() {
        EsignFlow flow = readyFlowWithProviderFlowId("provider-flow-1")
                .markRejected(Map.of("eventId", "previous-event"), NOW.minusSeconds(30), "previous rejection", NOW);
        flows.save(flow);
        provider.callback = completedCallback("evt-8", "provider-flow-1");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.FAILED);
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.REJECTED);
        assertThat(callbacks.records()).singleElement().satisfies(record -> {
            assertThat(record.processedResult()).isEqualTo(EsignCallbackProcessedResult.FAILED);
            assertThat(record.lastError()).contains("FLOW_COMPLETED", "REJECTED");
        });
        assertThat(asyncJobs.submitted()).isEmpty();
        assertThat(events.published()).isEmpty();
    }

    @Test
    void concurrentDuplicateCallbackReturnsDuplicateAfterFlowConflict() {
        ConcurrentConflictFlowRepository raceFlows = new ConcurrentConflictFlowRepository();
        RecordingCallbackRecordRepository raceCallbacks = new RecordingCallbackRecordRepository();
        RecordingAsyncJobRepository raceAsyncJobs = new RecordingAsyncJobRepository();
        AtomicLong ids = new AtomicLong(20L);
        EsignCallbackApplicationService raceService = new EsignCallbackApplicationService(
                raceFlows,
                signers,
                raceCallbacks,
                new AsyncJobService(raceAsyncJobs, ids::incrementAndGet, CLOCK, controlledThreadTrigger()),
                List.of(provider),
                events,
                appContextResolver,
                ids::incrementAndGet,
                CLOCK
        );
        EsignFlow flow = readyFlowWithProviderFlowId("provider-flow-1");
        raceFlows.save(flow);
        raceCallbacks.save(EsignCallbackRecord.succeeded(
                21L,
                flow.tenantId(),
                EsignProvider.ESIGNBAO,
                "evt-9",
                "FLOW_COMPLETED",
                "provider-flow-1",
                flow.id(),
                "digest-evt-9",
                Map.of("eventId", "evt-9"),
                NOW
        ));
        raceCallbacks.hideNextLookup(EsignProvider.ESIGNBAO, "evt-9");
        raceFlows.failNextSave();
        provider.callback = completedCallback("evt-9", "provider-flow-1");

        EsignCallbackHandleResult result = raceService.handle(validCommand());

        assertThat(result.duplicate()).isTrue();
        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.DUPLICATE);
        assertThat(result.flowId()).isEqualTo(flow.id());
        assertThat(raceAsyncJobs.submitted()).isEmpty();
        assertThat(events.published()).isEmpty();
    }

    @Test
    void missingFlowRecordsFailedCallbackWithoutSubmittingArchive() {
        provider.callback = completedCallback("evt-4", "provider-flow-missing");

        EsignCallbackHandleResult result = service.handle(validCommand());

        assertThat(result.duplicate()).isFalse();
        assertThat(result.processedResult()).isEqualTo(EsignCallbackProcessedResult.FAILED);
        assertThat(asyncJobs.submitted()).isEmpty();
        assertThat(events.published()).isEmpty();
        assertThat(callbacks.records()).singleElement().satisfies(record -> {
            assertThat(record.tenantId()).isEqualTo(TenantIds.DEFAULT_PLATFORM_TENANT_ID);
            assertThat(record.providerEventId()).isEqualTo("evt-4");
            assertThat(record.processedResult()).isEqualTo(EsignCallbackProcessedResult.FAILED);
            assertThat(record.lastError()).contains("provider-flow-missing");
        });
    }

    private static HandleEsignCallbackCommand validCommand() {
        return new HandleEsignCallbackCommand(
                EsignProvider.ESIGNBAO,
                Map.of("x-test", "callback"),
                Map.of(),
                "{}".getBytes(StandardCharsets.UTF_8)
        );
    }

    private static EsignProviderCallback completedCallback(String eventId, String providerFlowId) {
        return callback(eventId, EsignCallbackEventType.FLOW_COMPLETED, providerFlowId, Map.of("eventId", eventId));
    }

    private static EsignProviderCallback rejectedCallback(String eventId, String providerFlowId, String reason) {
        return callback(
                eventId,
                EsignCallbackEventType.FLOW_REJECTED,
                providerFlowId,
                Map.of("eventId", eventId, "statusDescription", reason)
        );
    }

    private static EsignProviderCallback signedCallback(
            String eventId,
            String providerFlowId,
            String providerSignerId
    ) {
        return signedCallback(eventId, providerFlowId, providerSignerId, null);
    }

    private static EsignProviderCallback signedCallback(
            String eventId,
            String providerFlowId,
            String providerSignerId,
            String signerKey
    ) {
        return callback(
                eventId,
                EsignCallbackEventType.FLOW_COMPLETED,
                providerFlowId,
                providerSignerId,
                signerKey,
                EsignSignerStatus.SIGNED,
                Map.of("eventId", eventId)
        );
    }

    private static EsignProviderCallback rejectedSignerCallback(
            String eventId,
            String providerFlowId,
            String providerSignerId,
            String reason
    ) {
        return callback(
                eventId,
                EsignCallbackEventType.FLOW_REJECTED,
                providerFlowId,
                providerSignerId,
                null,
                EsignSignerStatus.REJECTED,
                Map.of("eventId", eventId, "resultDescription", reason)
        );
    }

    private static EsignProviderCallback expiredCallback(String eventId, String providerFlowId) {
        return callback(eventId, EsignCallbackEventType.FLOW_EXPIRED, providerFlowId, Map.of("eventId", eventId));
    }

    private static EsignProviderCallback cancelledCallback(String eventId, String providerFlowId) {
        return callback(eventId, EsignCallbackEventType.FLOW_CANCELLED, providerFlowId, Map.of("eventId", eventId));
    }

    private static EsignProviderCallback ignoredCallback(String eventId, String providerFlowId) {
        return callback(eventId, EsignCallbackEventType.IGNORED, providerFlowId, Map.of("eventId", eventId));
    }

    private static EsignProviderCallback callback(
            String eventId,
            EsignCallbackEventType eventType,
            String providerFlowId,
            Map<String, Object> payload
    ) {
        return callback(eventId, eventType, providerFlowId, null, null, null, payload);
    }

    private static EsignProviderCallback callback(
            String eventId,
            EsignCallbackEventType eventType,
            String providerFlowId,
            String providerSignerId,
            String signerKey,
            EsignSignerStatus signerStatus,
            Map<String, Object> payload
    ) {
        return new EsignProviderCallback(
                eventId,
                eventType,
                providerFlowId,
                providerSignerId,
                signerKey,
                signerStatus,
                payload,
                "digest-" + eventId,
                NOW.minusSeconds(5)
        );
    }

    private static EsignFlow readyFlowWithProviderFlowId(String providerFlowId) {
        return readyFlowWithProviderFlowId(providerFlowId, 1L);
    }

    private static EsignFlow readyFlowWithProviderFlowId(String providerFlowId, Long sourceAppId) {
        return EsignFlow.create(
                10L,
                "ES1001",
                10L,
                sourceAppId,
                EsignProvider.ESIGNBAO,
                "order",
                "123",
                "F_SOURCE",
                EsignSignMode.PARALLEL,
                Instant.parse("2026-08-03T10:00:00Z"),
                "order:123:esign:v1",
                NOW
        ).markSignUrlReady(
                providerFlowId,
                "provider-file-1",
                NOW.plusSeconds(1)
        );
    }

    private static EsignFlow readyFlow(EsignSignMode signMode) {
        return EsignFlow.create(
                10L,
                "ES1001",
                10L,
                1L,
                EsignProvider.ESIGNBAO,
                "order",
                "123",
                "F_SOURCE",
                signMode,
                Instant.parse("2026-08-03T10:00:00Z"),
                "order:123:esign:v1",
                NOW
        ).markSignUrlReady("provider-flow-1", "provider-file-1", NOW.plusSeconds(1));
    }

    private static EsignFlow signingFlow(EsignSignMode signMode) {
        return readyFlow(signMode).markSigning(NOW.plusSeconds(2));
    }

    private static EsignSigner readySigner(Long id, String signerKey, String providerSignerId) {
        return readySigner(id, 10L, signerKey, providerSignerId, 1);
    }

    private static EsignSigner readySigner(
            Long id,
            Long flowId,
            String signerKey,
            String providerSignerId,
            int signOrder
    ) {
        return EsignSigner.create(
                id,
                10L,
                1L,
                flowId,
                signerKey,
                EsignSignerType.PERSON,
                "CUSTOMER",
                "Alice",
                "13800000000",
                null,
                null,
                null,
                null,
                null,
                null,
                "customer",
                signerKey,
                signOrder,
                true,
                null,
                null,
                null,
                NOW
        ).markSignUrlReady(
                providerSignerId,
                "provider-account-" + id,
                null,
                "https://esignbao.test/sign/" + signerKey,
                NOW.plusSeconds(1800),
                NOW.plusSeconds(1)
        );
    }

    private static EsignSigner pendingSigner(Long id, Long flowId, String signerKey, int signOrder) {
        return EsignSigner.create(
                id,
                10L,
                1L,
                flowId,
                signerKey,
                EsignSignerType.PERSON,
                "CUSTOMER",
                "Alice",
                "13800000000",
                null,
                null,
                null,
                null,
                null,
                null,
                "customer",
                signerKey,
                signOrder,
                true,
                null,
                null,
                null,
                NOW
        );
    }

    private static EsignSigner signedSigner(Long id, String signerKey, String providerSignerId) {
        return readySigner(id, signerKey, providerSignerId)
                .markSigned(Map.of("eventId", "previous-event"), NOW.plusSeconds(2), NOW.plusSeconds(2));
    }

    private static final class RecordingCallbackRecordRepository implements EsignCallbackRecordRepository {

        private final Map<String, EsignCallbackRecord> records = new LinkedHashMap<>();
        private final Set<String> hiddenLookupKeys = new HashSet<>();

        @Override
        public Optional<EsignCallbackRecord> findByProviderEventId(EsignProvider provider, String providerEventId) {
            String key = key(provider, providerEventId);
            if (hiddenLookupKeys.remove(key)) {
                return Optional.empty();
            }
            return Optional.ofNullable(records.get(key));
        }

        @Override
        public EsignCallbackRecord save(EsignCallbackRecord record) {
            records.put(key(record.provider(), record.providerEventId()), record);
            return record;
        }

        @Override
        public boolean insertIfAbsent(EsignCallbackRecord record) {
            String key = key(record.provider(), record.providerEventId());
            if (records.containsKey(key)) {
                return false;
            }
            records.put(key, record);
            return true;
        }

        List<EsignCallbackRecord> records() {
            return List.copyOf(records.values());
        }

        void hideNextLookup(EsignProvider provider, String providerEventId) {
            hiddenLookupKeys.add(key(provider, providerEventId));
        }

        private static String key(EsignProvider provider, String providerEventId) {
            return provider.name() + ":" + providerEventId;
        }
    }

    private static final class ConcurrentConflictFlowRepository implements EsignFlowRepository {

        private final InMemoryEsignFlowRepository delegate = new InMemoryEsignFlowRepository();
        private boolean failNextSave;

        @Override
        public Optional<EsignFlow> findById(long tenantId, long flowId) {
            return delegate.findById(tenantId, flowId);
        }

        @Override
        public Optional<EsignFlow> findByIdempotencyKey(long tenantId, String idempotencyKey) {
            return delegate.findByIdempotencyKey(tenantId, idempotencyKey);
        }

        @Override
        public Optional<EsignFlow> findByProviderFlowId(
                long tenantId,
                EsignProvider provider,
                String providerFlowId
        ) {
            return delegate.findByProviderFlowId(tenantId, provider, providerFlowId);
        }

        @Override
        public Optional<EsignFlow> findByProviderFlowId(EsignProvider provider, String providerFlowId) {
            return delegate.findByProviderFlowId(provider, providerFlowId);
        }

        @Override
        public EsignFlow save(EsignFlow flow) {
            if (failNextSave) {
                failNextSave = false;
                throw new IllegalStateException("esign flow was modified concurrently");
            }
            return delegate.save(flow);
        }

        @Override
        public boolean insertIfAbsent(EsignFlow flow) {
            return delegate.insertIfAbsent(flow);
        }

        void failNextSave() {
            failNextSave = true;
        }

        @Override
        public java.util.List<io.saasforge.esign.domain.EsignFlow> findByBizRef(long tenantId, long sourceAppId, String bizType, String bizId) {
            throw new AssertionError("Unused repository capability: findByBizRef");
        }

        @Override
        public boolean existsActiveByBizRef(long tenantId, long sourceAppId, String bizType, String bizId) {
            throw new AssertionError("Unused repository capability: existsActiveByBizRef");
        }

        @Override
        public java.util.List<io.saasforge.esign.domain.EsignFlow> findFailedByBizIds(long tenantId, long sourceAppId, String bizType, java.util.Collection<String> bizIds) {
            throw new AssertionError("Unused repository capability: findFailedByBizIds");
        }
}

    private static final class ConcurrentSignerRepository implements EsignSignerRepository {

        private final InMemoryEsignSignerRepository delegate = new InMemoryEsignSignerRepository();
        private boolean failNextSaveAfterSaving;

        @Override
        public void saveAll(List<EsignSigner> signers) {
            delegate.saveAll(signers);
            if (failNextSaveAfterSaving) {
                failNextSaveAfterSaving = false;
                throw new IllegalStateException("esign signer was modified concurrently");
            }
        }

        @Override
        public List<EsignSigner> findByFlowId(Long tenantId, Long flowId) {
            return delegate.findByFlowId(tenantId, flowId);
        }

        void failNextSaveAfterSaving() {
            failNextSaveAfterSaving = true;
        }
    }

    private static final class ConcurrentSignerAggregationFlowRepository implements EsignFlowRepository {

        private final InMemoryEsignFlowRepository delegate = new InMemoryEsignFlowRepository();
        private Runnable concurrentSignerCallback;

        @Override
        public Optional<EsignFlow> findById(long tenantId, long flowId) {
            return delegate.findById(tenantId, flowId);
        }

        @Override
        public Optional<EsignFlow> findByIdempotencyKey(long tenantId, String idempotencyKey) {
            return delegate.findByIdempotencyKey(tenantId, idempotencyKey);
        }

        @Override
        public Optional<EsignFlow> findByProviderFlowId(
                long tenantId,
                EsignProvider provider,
                String providerFlowId
        ) {
            return delegate.findByProviderFlowId(tenantId, provider, providerFlowId);
        }

        @Override
        public Optional<EsignFlow> findByProviderFlowId(EsignProvider provider, String providerFlowId) {
            return delegate.findByProviderFlowId(provider, providerFlowId);
        }

        @Override
        public EsignFlow save(EsignFlow flow) {
            if (concurrentSignerCallback != null) {
                Runnable callback = concurrentSignerCallback;
                concurrentSignerCallback = null;
                delegate.save(flow);
                callback.run();
                throw new IllegalStateException("esign flow was modified concurrently");
            }
            return delegate.save(flow);
        }

        @Override
        public boolean insertIfAbsent(EsignFlow flow) {
            return delegate.insertIfAbsent(flow);
        }

        void failNextSaveAfter(Runnable callback) {
            concurrentSignerCallback = callback;
        }

        @Override
        public java.util.List<io.saasforge.esign.domain.EsignFlow> findByBizRef(long tenantId, long sourceAppId, String bizType, String bizId) {
            throw new AssertionError("Unused repository capability: findByBizRef");
        }

        @Override
        public boolean existsActiveByBizRef(long tenantId, long sourceAppId, String bizType, String bizId) {
            throw new AssertionError("Unused repository capability: existsActiveByBizRef");
        }

        @Override
        public java.util.List<io.saasforge.esign.domain.EsignFlow> findFailedByBizIds(long tenantId, long sourceAppId, String bizType, java.util.Collection<String> bizIds) {
            throw new AssertionError("Unused repository capability: findFailedByBizIds");
        }
}

    private static final class StubProviderPort implements EsignProviderPort {

        private EsignProviderCallback callback;

        @Override
        public EsignProvider provider() {
            return EsignProvider.ESIGNBAO;
        }

        @Override
        public EsignProviderCreatedFlow createFlow(EsignProviderPrepareFlowCommand command) {
            throw new UnsupportedOperationException("not needed by callback service tests");
        }

        @Override
        public EsignProviderPreparedSigner prepareSigner(String providerFlowId, EsignSigner signer) {
            throw new UnsupportedOperationException("not needed by callback service tests");
        }

        @Override
        public EsignProviderCallback verifyAndParseCallback(EsignProviderCallbackRequest request) {
            return callback;
        }

        @Override
        public EsignSignedFileDownload downloadSignedFile(long tenantId, String providerFlowId) {
            throw new UnsupportedOperationException("not needed by callback service tests");
        }
    }

    private static final class RecordingEventPublisher implements EventPublisher {

        private final List<DomainEvent> published = new ArrayList<>();
        private final List<EventContext> contexts = new ArrayList<>();

        @Override
        public EventEnvelope publish(DomainEvent event, EventContext context) {
            published.add(event);
            contexts.add(context);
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

        List<EventContext> contexts() {
            return List.copyOf(contexts);
        }
    }
}
