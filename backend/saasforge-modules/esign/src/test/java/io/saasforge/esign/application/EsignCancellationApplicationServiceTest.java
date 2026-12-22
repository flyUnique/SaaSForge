package io.saasforge.esign.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignSignFieldRepository;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EsignCancellationApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    private static io.saasforge.asynctask.port.AsyncJobTrigger controlledThreadTrigger() {
        var trigger = org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD))
                .thenReturn(true);
        return trigger;
    }

    @Test
    void providerFlowIsCancelledRemotelyBeforeLocalStateChanges() {
        EsignFlowRepository flows = mock(EsignFlowRepository.class);
        EsignSignerRepository signers = mock(EsignSignerRepository.class);
        EsignProviderPort provider = mock(EsignProviderPort.class);
        when(provider.provider()).thenReturn(EsignProvider.ESIGNBAO);
        EsignFlow ready = preparing().markSignUrlReady("provider-flow-1", "provider-file-1", NOW);
        when(flows.findById(101L, 8001L)).thenReturn(Optional.of(ready));
        when(flows.save(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(signers.findByFlowId(101L, 8001L)).thenReturn(List.of());
        EsignApplicationService service = service(flows, signers, provider);

        EsignFlowView result = service.cancelFlow(context(), 8001L);

        assertThat(result.status()).isEqualTo(EsignFlowStatus.CANCELLED);
        var order = inOrder(provider, flows);
        order.verify(provider).cancelFlow(101L, "provider-flow-1");
        order.verify(flows).save(org.mockito.ArgumentMatchers.argThat(
                flow -> flow.status() == EsignFlowStatus.CANCELLED
        ));
    }

    @Test
    void providerRejectionLeavesLocalFlowUnchanged() {
        EsignFlowRepository flows = mock(EsignFlowRepository.class);
        EsignSignerRepository signers = mock(EsignSignerRepository.class);
        EsignProviderPort provider = mock(EsignProviderPort.class);
        when(provider.provider()).thenReturn(EsignProvider.ESIGNBAO);
        EsignFlow ready = preparing().markSignUrlReady("provider-flow-1", "provider-file-1", NOW);
        when(flows.findById(101L, 8001L)).thenReturn(Optional.of(ready));
        org.mockito.Mockito.doThrow(EsignException.providerRejected())
                .when(provider).cancelFlow(101L, "provider-flow-1");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service(flows, signers, provider)
                        .cancelFlow(context(), 8001L))
                .isInstanceOf(EsignException.class);

        verify(flows, never()).save(org.mockito.ArgumentMatchers.any());
        verify(signers, never()).saveAll(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void preProviderFlowCancelsPendingPreparationJobBeforeLocalStateChanges() {
        EsignFlowRepository flows = mock(EsignFlowRepository.class);
        EsignSignerRepository signers = mock(EsignSignerRepository.class);
        EsignProviderPort provider = mock(EsignProviderPort.class);
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        AsyncJobControlService control = mock(AsyncJobControlService.class);
        EventPublisher events = mock(EventPublisher.class);
        when(provider.provider()).thenReturn(EsignProvider.ESIGNBAO);
        when(flows.findById(101L, 8001L)).thenReturn(Optional.of(preparing()));
        when(flows.save(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(signers.findByFlowId(101L, 8001L)).thenReturn(List.of());
        AsyncJob prepareJob = AsyncJob.create(101L, 1L, 9001L, "esign_prepare_flow", "ESIGN_FLOW", "8001", Map.of("flowId", "8001"), 3, NOW);
        when(jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, 101L, 1L, "esign_prepare_flow:8001"))
                .thenReturn(Optional.of(prepareJob));

        EsignFlowView result = service(flows, signers, provider, jobs, control, events)
                .cancelFlow(context(), 8001L);

        assertThat(result.status()).isEqualTo(EsignFlowStatus.CANCELLED);
        var order = inOrder(control, flows);
        order.verify(control).cancel(101L, 1L, 9001L);
        order.verify(flows).save(org.mockito.ArgumentMatchers.argThat(
                flow -> flow.status() == EsignFlowStatus.CANCELLED
        ));
        verify(provider, never()).cancelFlow(
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyString()
        );
        verify(events).publish(
                org.mockito.ArgumentMatchers.argThat(event -> event.eventType().equals("esign.flow.cancelled")),
                org.mockito.ArgumentMatchers.any()
        );
    }

    @Test
    void duplicateCancellationReturnsTerminalViewWithoutCallingProviderAgain() {
        EsignFlowRepository flows = mock(EsignFlowRepository.class);
        EsignSignerRepository signers = mock(EsignSignerRepository.class);
        EsignProviderPort provider = mock(EsignProviderPort.class);
        when(provider.provider()).thenReturn(EsignProvider.ESIGNBAO);
        EsignFlow cancelled = preparing()
                .markSignUrlReady("provider-flow-1", "provider-file-1", NOW)
                .cancelAfterProvider(NOW);
        when(flows.findById(101L, 8001L)).thenReturn(Optional.of(cancelled));
        when(signers.findByFlowId(101L, 8001L)).thenReturn(List.of());

        EsignFlowView result = service(flows, signers, provider).cancelFlow(context(), 8001L);

        assertThat(result.status()).isEqualTo(EsignFlowStatus.CANCELLED);
        verify(provider, never()).cancelFlow(
                org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyString()
        );
        verify(flows, never()).save(org.mockito.ArgumentMatchers.any());
    }

    private static EsignApplicationService service(
            EsignFlowRepository flows,
            EsignSignerRepository signers,
            EsignProviderPort provider
    ) {
        AsyncJobRepository jobs = mock(AsyncJobRepository.class);
        return service(
                flows,
                signers,
                provider,
                jobs,
                mock(AsyncJobControlService.class),
                mock(EventPublisher.class)
        );
    }

    private static EsignApplicationService service(
            EsignFlowRepository flows,
            EsignSignerRepository signers,
            EsignProviderPort provider,
            AsyncJobRepository jobs,
            AsyncJobControlService controlService,
            EventPublisher eventPublisher
    ) {
        AsyncJobService jobService = new AsyncJobService(
                jobs, () -> 9001L, Clock.fixed(NOW, ZoneOffset.UTC)
        , controlledThreadTrigger());
        return new EsignApplicationService(
                flows, signers, mock(EsignSignFieldRepository.class), mock(EsignFilePort.class), jobService,
                mock(EsignProviderBindingResolver.class), () -> 1L, () -> 2L, () -> 3L,
                Clock.fixed(NOW, ZoneOffset.UTC),
                controlService, List.of(provider), eventPublisher
        );
    }

    private static EsignFlow preparing() {
        return EsignFlow.create(
                8001L, "ES8001", 101L, 1L, EsignProvider.ESIGNBAO, "CONTRACT_INSTANCE", "5001",
                "FILE-1001", EsignSignMode.PARALLEL, NOW.plusSeconds(3600), "contract-esign:5001:1", NOW
        );
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0),
                new AppContext(1L, "platform", "Platform Console", 0),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of("CONTRACT_ADMIN"), Set.of(), List.of(), "trace-contract"
        );
    }
}
