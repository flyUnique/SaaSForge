package io.saasforge.contract.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.port.FormalContractSourceProof.Attempt;
import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractFilePort.StoredContractFile;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.application.EsignCreateFlowResult;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.command.CreateEsignFlowCommand;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContractSigningApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-09T08:00:00Z");

    private final RecordingRepository contracts = new RecordingRepository(generated());
    private final EsignFlowRepository flows = mock(EsignFlowRepository.class);
    private final EsignApplicationService esign = mock(EsignApplicationService.class);
    private final ContractSigningInstructionFactory factory = mock(ContractSigningInstructionFactory.class);
    private final ContractFilePort files = mock(ContractFilePort.class);
    private final EventPublisher events = mock(EventPublisher.class);
    private final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
    private ContractSigningApplicationService service;

    @BeforeEach
    void setUp() {
        when(flows.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(List.of());
        when(flows.existsActiveByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(false);
        when(factory.create(any(), any(), org.mockito.ArgumentMatchers.eq(1))).thenReturn(mock(CreateEsignFlowCommand.class));
        when(esign.createFlowForBoundSource(any(), org.mockito.ArgumentMatchers.eq("CONTRACT_GENERATED_FILE"))).thenAnswer(call -> {
            assertThat(contracts.scopedInstanceLocked).as("Contract lock precedes eSign insert").isTrue();
            return new EsignCreateFlowResult(8001L, "ES8001", EsignFlowStatus.PREPARING, 9001L);
        });
        when(files.findAvailableGeneratedPdf(context(), 5001L, "FILE-1001")).thenReturn(Optional.of(
                new StoredContractFile(
                        "FILE-1001", "a".repeat(64), "application/pdf", NOW
                )
        ));
        service = new ContractSigningApplicationService(
                contracts, flows, esign, factory, files, events, Clock.fixed(NOW, ZoneOffset.UTC),
                new ContractGenerationAttemptFence(jobs, Clock.fixed(NOW, ZoneOffset.UTC))
        );
    }

    @Test
    void startSigningCreatesOneEsignAttemptThenAdvancesContract() {
        ContractInstanceView result = service.startSigning(context(), 5001L, contracts.instance.versionNo());

        assertThat(result.status()).isEqualTo(ContractInstanceStatus.SIGNING);
        verify(factory).create(any(), any(), org.mockito.ArgumentMatchers.eq(1));
        verify(esign).createFlowForBoundSource(any(), org.mockito.ArgumentMatchers.eq("CONTRACT_GENERATED_FILE"));
    }

    @Test
    void cancelledGenerationCannotAdmitSigningAfterItsPdfWasPublished() {
        var executor = SecurityContext.systemExecution(context().tenantContext(), context().appContext(),
                "trace-sign", "async_job:9001");
        var started = NOW.minusSeconds(2);
        var job = AsyncJob.create(101L, 1L, 9001L, ContractApplicationService.GENERATE_JOB_TYPE,
                ContractApplicationService.INSTANCE_BIZ_TYPE, "5001", Map.of("contractInstanceId", "5001", "startSigning", true),
                3, ContractApplicationService.generateJobKey(5001L), AsyncJobTriggerMode.SCHEDULED, 0, null, null, started);
        job.markRunning(started);
        var cancellationRequested = spy(job);
        doReturn(NOW.minusSeconds(1)).when(cancellationRequested).cancellationRequestedAt();
        when(jobs.findByIdForUpdate(101L, 1L, 9001L)).thenReturn(Optional.of(cancellationRequested));

        assertThatThrownBy(() -> service.startSigningFromGeneration(executor, 5001L,
                contracts.instance.versionNo(), new Attempt(job.jobId(), job.attempts(), started)))
                .isInstanceOf(ContractException.class);
        assertThat(contracts.instance.status()).isEqualTo(ContractInstanceStatus.GENERATED);
        verifyNoInteractions(flows, esign, files);
    }

    @Test
    void startSigningRejectsMissingGeneratedPdfBeforeFlowOrEsignWork() {
        when(files.findAvailableGeneratedPdf(context(), 5001L, "FILE-1001")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.startSigning(context(), 5001L, contracts.instance.versionNo()))
                .isInstanceOfSatisfying(ContractException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("CONTRACT_INSTANCE_INVALID"));

        assertThat(contracts.instance.status()).isEqualTo(ContractInstanceStatus.GENERATED);
        verify(flows, never()).findByBizRef(anyLong(), anyLong(), any(), any());
        verify(flows, never()).existsActiveByBizRef(anyLong(), anyLong(), any(), any());
        verify(factory, never()).create(any(), any(), org.mockito.ArgumentMatchers.anyInt());
        verify(esign, never()).createFlowForBoundSource(any(), any());
    }

    @Test
    void signingRetryStillRejectsAStaleGeneratedPdfBeforeIdempotentReturn() {
        contracts.instance = contracts.instance.startSigning(NOW);
        when(files.findAvailableGeneratedPdf(context(), 5001L, "FILE-1001")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.startSigning(context(), 5001L, contracts.instance.versionNo()))
                .isInstanceOfSatisfying(ContractException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("CONTRACT_INSTANCE_INVALID"));

        assertThat(contracts.instance.status()).isEqualTo(ContractInstanceStatus.SIGNING);
        verify(flows, never()).findByBizRef(anyLong(), anyLong(), any(), any());
        verify(flows, never()).existsActiveByBizRef(anyLong(), anyLong(), any(), any());
        verify(factory, never()).create(any(), any(), org.mockito.ArgumentMatchers.anyInt());
        verify(esign, never()).createFlowForBoundSource(any(), any());
    }

    @Test
    void failedEsignAttemptReturnsContractToGeneratedAndPublishesBusinessEvent() {
        contracts.instance = contracts.instance.startSigning(NOW);
        when(flows.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(List.of(attempt(8001L)));

        ContractInstanceView result = service.markSigningAttemptFailed(context(), 5001L, 8001L, "provider unavailable");

        assertThat(result.status()).isEqualTo(ContractInstanceStatus.GENERATED);
        verify(events).publish(
                org.mockito.ArgumentMatchers.argThat(event ->
                        event.eventType().equals("contract.signing-attempt-failed")),
                any()
        );
    }

    @Test
    void rejectsEventThatDoesNotBelongToTheLatestAttempt() {
        contracts.instance = contracts.instance.startSigning(NOW);
        when(flows.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(List.of(attempt(8002L)));

        assertThatThrownBy(() -> service.markSigningAttemptFailed(
                context(), 5001L, 8001L, "provider unavailable"
        )).isInstanceOf(ContractException.class);

        assertThat(contracts.instance.status()).isEqualTo(ContractInstanceStatus.SIGNING);
        verify(events, never()).publish(any(), any());
    }

    @Test
    void generatedContractCancelsLocallyWithoutCallingEsign() {
        ContractInstanceView result = service.cancel(context(), 5001L, contracts.instance.versionNo());

        assertThat(result.status()).isEqualTo(ContractInstanceStatus.CANCELLED);
        verify(esign, never()).cancelFlow(any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void providerCancellationFailureLeavesSigningContractUnchanged() {
        contracts.instance = contracts.instance.startSigning(NOW);
        when(flows.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(List.of(attempt(8001L)));
        when(esign.cancelFlow(any(), org.mockito.ArgumentMatchers.eq(8001L)))
                .thenThrow(EsignException.providerRejected());

        assertThatThrownBy(() -> service.cancel(context(), 5001L, contracts.instance.versionNo()))
                .isInstanceOf(EsignException.class);

        assertThat(contracts.instance.status()).isEqualTo(ContractInstanceStatus.SIGNING);
    }

    @Test
    void signingContractDelegatesCancellationAndReturnsEventDrivenTerminalState() {
        contracts.instance = contracts.instance.startSigning(NOW);
        when(flows.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(List.of(attempt(8001L)));
        when(esign.cancelFlow(any(), org.mockito.ArgumentMatchers.eq(8001L))).thenAnswer(invocation -> {
            service.markCancelled(context(), 5001L, 8001L, NOW);
            return mock(io.saasforge.esign.application.EsignFlowView.class);
        });

        ContractInstanceView result = service.cancel(context(), 5001L, contracts.instance.versionNo());

        assertThat(result.status()).isEqualTo(ContractInstanceStatus.CANCELLED);
        verify(esign).cancelFlow(any(), org.mockito.ArgumentMatchers.eq(8001L));
    }

    @Test
    void signingContractCancelsLocallyWhenLatestEsignAttemptAlreadyFailed() {
        contracts.instance = contracts.instance.startSigning(NOW);
        when(flows.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(List.of(
                attempt(8001L).markFailed("provider unavailable", NOW.plusSeconds(1))
        ));

        ContractInstanceView result = service.cancel(context(), 5001L, contracts.instance.versionNo());

        assertThat(result.status()).isEqualTo(ContractInstanceStatus.CANCELLED);
        verify(esign, never()).cancelFlow(any(), anyLong());
        verify(events).publish(
                org.mockito.ArgumentMatchers.argThat(event -> event.eventType().equals("contract.cancelled")),
                any()
        );
    }

    @Test
    void signingContractCancelsLocallyWhenNoEsignAttemptWasPersisted() {
        contracts.instance = contracts.instance.startSigning(NOW);

        ContractInstanceView result = service.cancel(context(), 5001L, contracts.instance.versionNo());

        assertThat(result.status()).isEqualTo(ContractInstanceStatus.CANCELLED);
        verify(esign, never()).cancelFlow(any(), anyLong());
        verify(events).publish(
                org.mockito.ArgumentMatchers.argThat(event -> event.eventType().equals("contract.cancelled")),
                any()
        );
    }

    @Test
    void cancelReconcilesCompletedPendingArchiveAttemptBeforeLocalCancellation() {
        contracts.instance = contracts.instance.startSigning(NOW);
        when(flows.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(List.of(
                attempt(8001L)
                        .markSignUrlReady("provider-flow-1", "provider-file-1", NOW.plusSeconds(1))
                        .markCompletedPendingArchive(Map.of("eventType", "FLOW_COMPLETED"), NOW.plusSeconds(20),
                                NOW.plusSeconds(21))
        ));

        ContractInstanceView result = service.cancel(context(), 5001L, contracts.instance.versionNo());

        assertThat(result.status()).isEqualTo(ContractInstanceStatus.SIGNED);
        assertThat(result.signedFileCode()).isNull();
        verify(esign, never()).cancelFlow(any(), anyLong());
        verify(events).publish(
                org.mockito.ArgumentMatchers.argThat(event -> event.eventType().equals("contract.signed")),
                any()
        );
    }

    @Test
    void duplicateCompletedEventDoesNotPublishASecondBusinessEvent() {
        contracts.instance = contracts.instance.startSigning(NOW);
        when(flows.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(List.of(attempt(8001L)));

        service.markSigned(context(), 5001L, 8001L, "FILE-SIGNED", NOW);
        ContractInstanceView duplicate = service.markSigned(context(), 5001L, 8001L, "FILE-SIGNED", NOW);

        assertThat(duplicate.status()).isEqualTo(ContractInstanceStatus.SIGNED);
        verify(events, times(1)).publish(
                org.mockito.ArgumentMatchers.argThat(event -> event.eventType().equals("contract.signed")),
                any()
        );
    }

    @Test
    void completedSigningMarksContractSignedBeforeSignedFileIsArchived() {
        contracts.instance = contracts.instance.startSigning(NOW);
        when(flows.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(List.of(attempt(8001L)));

        ContractInstanceView result = service.markSigned(context(), 5001L, 8001L, null, NOW.plusSeconds(10));

        assertThat(result.status()).isEqualTo(ContractInstanceStatus.SIGNED);
        assertThat(result.signedFileCode()).isNull();
        verify(events).publish(
                org.mockito.ArgumentMatchers.argThat(event ->
                        event.eventType().equals("contract.signed")
                                && !event.payload().containsKey("signedFileCode")),
                any()
        );
    }

    @Test
    void archivedSignedFileIsAttachedWithoutRepublishingBusinessCompletion() {
        contracts.instance = contracts.instance.startSigning(NOW);
        when(flows.findByBizRef(101L, 1L, "CONTRACT_INSTANCE", "5001")).thenReturn(List.of(attempt(8001L)));

        service.markSigned(context(), 5001L, 8001L, null, NOW.plusSeconds(10));
        ContractInstanceView archived = service.markSigned(
                context(), 5001L, 8001L, "FILE-SIGNED", NOW.plusSeconds(20));

        assertThat(archived.status()).isEqualTo(ContractInstanceStatus.SIGNED);
        assertThat(archived.signedFileCode()).isEqualTo("FILE-SIGNED");
        verify(events, times(1)).publish(
                org.mockito.ArgumentMatchers.argThat(event -> event.eventType().equals("contract.signed")),
                any()
        );
    }

    private static ContractInstance generated() {
        return ContractInstance.preparing(
                5001L, 101L, 1L, "ORDER", "ORD-1001", "CT-5001", 2001L, 2101L,
                "create-contract:ORD-1001", 1101L, 1201L, 1401L,
                Map.of("customerName", "Acme Limited"), Map.of("entityName", "Platform Console Limited"),
                List.of(Map.of("signerKey", "OUR_COMPANY")), Map.of("signMode", "SEQUENTIAL"),
                List.of(Map.of("fieldKey", "our_company_seal")), NOW
        ).markGenerated("FILE-1001", NOW);
    }

    private static EsignFlow attempt(Long id) {
        return EsignFlow.create(
                id,
                "ES" + id,
                101L,
                1L,
                EsignProvider.ESIGNBAO,
                "CONTRACT_INSTANCE",
                "5001",
                "FILE-1001",
                EsignSignMode.SEQUENTIAL,
                NOW.plusSeconds(3600),
                "contract-esign:5001:1",
                NOW
        );
    }

    private static SecurityContext context() {
        return io.saasforge.security.SecurityContext.systemExecution(new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0), new AppContext(1L, "platform", "Platform Console", 0), "trace-contract", "test:ContractSigningApplicationServiceTest:execution", Set.of(), List.of());
    }

    private static final class RecordingRepository implements ContractInstanceRepository {
        private ContractInstance instance;
        private boolean scopedInstanceLocked;

        private RecordingRepository(ContractInstance instance) { this.instance = instance; }
        @Override public Optional<ContractInstance> findById(Long tenantId, Long instanceId) {
            return instance.tenantId().equals(tenantId) && instance.id().equals(instanceId)
                    ? Optional.of(instance) : Optional.empty();
        }
        @Override
        public Optional<ContractInstance> findByIdForUpdate(Long tenantId, Long sourceAppId, Long instanceId) {
            var found = findById(tenantId, instanceId).filter(value -> sourceAppId.equals(value.sourceAppId()));
            scopedInstanceLocked = found.isPresent();
            return found;
        }

        @Override public Optional<ContractInstance> findByIdempotencyKey(Long tenantId, String key) {
            return Optional.empty();
        }
        @Override public List<ContractInstance> findByBizIds(
                Long tenantId, String bizType, Collection<String> bizIds) { return List.of(); }
        @Override public boolean insertIfAbsent(ContractInstance value) { return false; }
        @Override public boolean update(ContractInstance value, long expectedVersionNo) {
            if (instance.versionNo() != expectedVersionNo) return false;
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
