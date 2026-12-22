package io.saasforge.esign.application;

import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.esign.support.TransactionAwareEsignFlowRepository;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EsignProviderPreparationApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-30T10:00:00Z");

    @Test
    void markingProviderFlowCreatedReloadsPersistedOptimisticLockVersion() {
        EsignFlowRepository flowRepository = mock(EsignFlowRepository.class);
        EsignSignerRepository signerRepository = mock(EsignSignerRepository.class);
        EsignFlow flow = preparingFlow();
        EsignFlow persisted = withVersion(
                flow.markProviderFlowCreated("provider-flow-1", "provider-file-1", NOW), 1L);
        when(flowRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(flowRepository.findById(flow.tenantId(), flow.id())).thenReturn(Optional.of(persisted));
        EsignProviderPreparationApplicationService service = new EsignProviderPreparationApplicationService(
                flowRepository, signerRepository, noopPublisher(), Clock.fixed(NOW, ZoneOffset.UTC));

        EsignFlow result = service.markProviderFlowCreated(
                flow, new EsignProviderCreatedFlow("provider-flow-1", "provider-file-1"));

        assertThat(result.versionNo()).isEqualTo(1L);
        assertThat(result.providerFlowId()).isEqualTo("provider-flow-1");
    }

    @Test
    void markingSignerPreparedRollsBackFlowWhenSignerPersistenceFails() {
        TransactionAwareEsignFlowRepository flowRepository = new TransactionAwareEsignFlowRepository();
        FailingSignerRepository signerRepository = new FailingSignerRepository();
        EsignProviderPreparationApplicationService service = new EsignProviderPreparationApplicationService(
                flowRepository,
                signerRepository,
                noopPublisher(),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        EsignFlow flow = preparingFlow().markProviderFlowCreated("provider-flow-1", "provider-file-1", NOW);
        flowRepository.save(flow);

        assertThatThrownBy(() -> new TransactionTemplate(new TestTransactionManager()).executeWithoutResult(status ->
                service.markSignerPrepared(executor(), flow, personSigner(), preparedSigner())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("signer persistence failed");

        assertThat(flowRepository.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(io.saasforge.esign.domain.EsignFlowStatus.PREPARING);
    }

    @Test
    void signerReadyPublishesTheActualPreparationJobScope() {
        var flowRepository = mock(EsignFlowRepository.class);
        var signerRepository = mock(EsignSignerRepository.class);
        var events = mock(EventPublisher.class);
        var service = new EsignProviderPreparationApplicationService(
                flowRepository, signerRepository, events, Clock.fixed(NOW, ZoneOffset.UTC));
        EsignFlow flow = preparingFlow().markProviderFlowCreated("provider-flow-1", "provider-file-1", NOW);
        when(flowRepository.save(any())).thenAnswer(call -> call.getArgument(0));

        service.markSignerPrepared(executor(), flow, personSigner(), preparedSigner());

        var eventContext = org.mockito.ArgumentCaptor.forClass(io.saasforge.event.model.EventContext.class);
        org.mockito.Mockito.verify(events).publish(any(), eventContext.capture());
        assertThat(eventContext.getValue().values()).containsEntry("executionScope", "APP")
                .containsEntry("sourceAppId", "1").containsEntry("sourceAppCode", "esign-app")
                .containsEntry("tenantId", "10").containsEntry("executionReference", "async_job:901")
                .containsEntry("flowId", "20");
    }

    private static SecurityContext executor() {
        return SecurityContext.systemExecution(new TenantContext(10L, "tenant", "PLATFORM", "Tenant", 0L),
                new AppContext(1L, "esign-app", "eSign App", 0L), "trace-esign", "async_job:901");
    }

    private static EsignFlow preparingFlow() {
        return EsignFlow.create(
                20L, "ES20", 10L, 1L, EsignProvider.ESIGNBAO, "order", "123", "F_SOURCE",
                EsignSignMode.PARALLEL, NOW.plusSeconds(3600), "idem-1", NOW
        );
    }

    private static EsignSigner personSigner() {
        return EsignSigner.create(
                11L, 10L, 1L, 20L, "customer_1001", EsignSignerType.PERSON, "CUSTOMER", "Alice",
                "13800000000", null, null, null, null, null, null, "customer", "1001", 1, true,
                null, null, null, NOW
        );
    }

    private static EsignProviderPreparedSigner preparedSigner() {
        return new EsignProviderPreparedSigner(
                "customer_1001", null, "account-1", null,
                URI.create("https://esign.example/customer"), NOW.plusSeconds(1800));
    }

    private static EventPublisher noopPublisher() {
        return (event, context) -> null;
    }

    private static EsignFlow withVersion(EsignFlow flow, Long versionNo) {
        return new EsignFlow(
                flow.id(), flow.flowNo(), flow.tenantId(), flow.sourceAppId(), flow.provider(), flow.bizType(),
                flow.bizId(), flow.sourceFileCode(), flow.signedFileCode(), flow.status(), flow.signMode(),
                flow.idempotencyKey(), flow.providerFlowId(), flow.providerFileId(), flow.lastCallbackPayload(),
                flow.expiresAt(), flow.completedAt(), flow.rejectedAt(), flow.cancelledAt(), flow.archivedAt(),
                flow.lastError(), versionNo, flow.createdAt(), flow.updatedAt()
        );
    }

    private static final class FailingSignerRepository implements EsignSignerRepository {

        @Override
        public void saveAll(List<EsignSigner> signers) {
            throw new IllegalStateException("signer persistence failed");
        }

        @Override
        public List<EsignSigner> findByFlowId(Long tenantId, Long flowId) {
            return List.of();
        }
    }

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
