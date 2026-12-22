package io.saasforge.esign.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.support.InMemoryEsignFlowRepository;
import io.saasforge.event.publisher.EventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class EsignPrepareFlowFailureHookTest {

    private static final Instant NOW = Instant.parse("2026-07-27T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private InMemoryEsignFlowRepository flows;
    private EsignPrepareFlowFailureHook hook;
    private EventPublisher eventPublisher;

    @BeforeEach
    void setUp() {
        flows = new InMemoryEsignFlowRepository();
        eventPublisher = mock(EventPublisher.class);
        hook = new EsignPrepareFlowFailureHook(flows, eventPublisher, CLOCK,
                id -> new io.saasforge.security.AppContext(id, "test-app", "Test App", 0L));
    }

    @Test
    void marksPreparingFlowFailedWhenPrepareJobFinallyFails() {
        EsignFlow flow = preparingFlow();
        flows.save(flow);

        hook.onFailed(failedJob(EsignPrepareFlowJobHandler.JOB_TYPE, "1001", "provider unavailable"));

        EsignFlow saved = flows.findById(flow.tenantId(), flow.id()).orElseThrow();
        assertThat(saved.status()).isEqualTo(EsignFlowStatus.FAILED);
        assertThat(saved.lastError()).isEqualTo("provider unavailable");
        verify(eventPublisher).publish(
                org.mockito.ArgumentMatchers.argThat(event -> event.eventType().equals("esign.flow.failed")),
                org.mockito.ArgumentMatchers.argThat(context -> "APP".equals(context.values().get("executionScope"))
                        && flow.tenantId().toString().equals(context.values().get("tenantId"))
                        && flow.sourceAppId().toString().equals(context.values().get("sourceAppId"))
                        && "test-app".equals(context.values().get("sourceAppCode")))
        );
    }

    @Test
    void ignoresNonPrepareJobFailures() {
        EsignFlow flow = preparingFlow();
        flows.save(flow);

        hook.onFailed(failedJob("other_job", "1001", "provider unavailable"));

        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.PREPARING);
    }

    @Test
    void ignoresFlowThatAlreadyLeftPreparing() {
        EsignFlow flow = preparingFlow().markSignUrlReady(
                "provider-flow-1",
                "provider-file-1",
                NOW.plusSeconds(1)
        );
        flows.save(flow);

        hook.onFailed(failedJob(EsignPrepareFlowJobHandler.JOB_TYPE, "1001", "late failure"));

        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.SIGN_URL_READY);
    }

    @Test
    void rejectsMissingOrMalformedPayloadWithoutBorrowingTheBusinessReference() {
        flows.save(preparingFlow());
        for (Map<String, Object> payload : List.<Map<String, Object>>of(Map.of(), Map.of("flowId", "+1001"),
                Map.of("flowId", "01001"), Map.of("flowId", "0"))) {
            assertThatThrownBy(() -> hook.onFailed(failedJob(EsignPrepareFlowJobHandler.JOB_TYPE, "1001", payload, 1L, "failed")))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(flows.findById(1L, 1001L).orElseThrow().status()).isEqualTo(EsignFlowStatus.PREPARING);
        }
        assertThatThrownBy(() -> hook.onFailed(failedJob(EsignPrepareFlowJobHandler.JOB_TYPE, "1002", Map.of("flowId", "1001"), 1L, "failed")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void cannotCompensateAFlowOwnedByAnotherAppWithinTheSameTenant() {
        flows.save(preparingFlow());
        assertThatThrownBy(() -> hook.onFailed(failedJob(EsignPrepareFlowJobHandler.JOB_TYPE, "1001", Map.of("flowId", "1001"), 2L, "failed")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(flows.findById(1L, 1001L).orElseThrow().status()).isEqualTo(EsignFlowStatus.PREPARING);
        verifyNoInteractions(eventPublisher);
    }

    private static EsignFlow preparingFlow() {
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
        );
    }

    private static AsyncJob failedJob(String jobType, String flowId, String lastError) {
        return failedJob(jobType, flowId, Map.of("flowId", flowId), 1L, lastError);
    }

    private static AsyncJob failedJob(String jobType, String flowId, Map<String, Object> payload, Long sourceAppId, String lastError) {
        return AsyncJob.rehydrate(
                1L,
                sourceAppId,
                9001L,
                AsyncJobRequester.system(),
                jobType,
                "esign_flow",
                flowId,
                payload,
                3,
                jobType + ":" + flowId,
                AsyncJobTriggerMode.THREAD,
                0,
                null,
                "trace-esign",
                NOW,
                List.of(),
                AsyncJobStatus.FAILED,
                3,
                0,
                "",
                Map.of(),
                lastError,
                NOW,
                NOW,
                NOW,
                NOW,
                0L
        );
    }
}
