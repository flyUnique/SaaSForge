package io.saasforge.esign.support;

import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.port.EsignFlowRepository;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashMap;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class TransactionAwareEsignFlowRepository implements EsignFlowRepository {

    private final Map<Long, EsignFlow> committedFlows = new LinkedHashMap<>();

    @Override
    public synchronized Optional<EsignFlow> findById(long tenantId, long flowId) {
        return Optional.ofNullable(committedFlows.get(flowId)).filter(flow -> flow.tenantId() == tenantId);
    }

    @Override
    public synchronized Optional<EsignFlow> findByIdempotencyKey(long tenantId, String idempotencyKey) {
        return committedFlows.values().stream()
                .filter(flow -> flow.tenantId() == tenantId)
                .filter(flow -> flow.idempotencyKey().equals(idempotencyKey))
                .findFirst();
    }

    @Override
    public synchronized List<EsignFlow> findByBizRef(long tenantId, long sourceAppId, String bizType, String bizId) {
        return committedFlows.values().stream()
                .filter(flow -> flow.tenantId() == tenantId)
                .filter(flow -> flow.sourceAppId() == sourceAppId)
                .filter(flow -> flow.bizType().equals(bizType) && flow.bizId().equals(bizId))
                .sorted(Comparator.comparing(EsignFlow::createdAt).reversed()
                        .thenComparing(EsignFlow::id, Comparator.reverseOrder()))
                .toList();
    }

    @Override
    public synchronized boolean existsActiveByBizRef(long tenantId, long sourceAppId, String bizType, String bizId) {
        return findByBizRef(tenantId, sourceAppId, bizType, bizId).stream().anyMatch(flow -> switch (flow.status()) {
            case PREPARING, SIGN_URL_READY, SIGNING, COMPLETED_PENDING_ARCHIVE -> true;
            default -> false;
        });
    }

    @Override
    public synchronized Optional<EsignFlow> findByProviderFlowId(
            long tenantId,
            EsignProvider provider,
            String providerFlowId
    ) {
        return committedFlows.values().stream()
                .filter(flow -> flow.tenantId() == tenantId)
                .filter(flow -> flow.provider() == provider)
                .filter(flow -> providerFlowId.equals(flow.providerFlowId()))
                .findFirst();
    }

    @Override
    public synchronized Optional<EsignFlow> findByProviderFlowId(EsignProvider provider, String providerFlowId) {
        return committedFlows.values().stream()
                .filter(flow -> flow.provider() == provider)
                .filter(flow -> providerFlowId.equals(flow.providerFlowId()))
                .findFirst();
    }

    @Override
    public EsignFlow save(EsignFlow flow) {
        return insert(flow);
    }

    @Override
    public boolean insertIfAbsent(EsignFlow flow) {
        if (findByIdempotencyKey(flow.tenantId(), flow.idempotencyKey()).isPresent()) {
            return false;
        }
        insert(flow);
        return true;
    }

    private synchronized EsignFlow insert(EsignFlow flow) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    synchronized (TransactionAwareEsignFlowRepository.this) {
                        committedFlows.put(flow.id(), flow);
                    }
                }
            });
            return flow;
        }
        committedFlows.put(flow.id(), flow);
        return flow;
    }

        @Override
        public java.util.List<io.saasforge.esign.domain.EsignFlow> findFailedByBizIds(long tenantId, long sourceAppId, String bizType, java.util.Collection<String> bizIds) {
            throw new AssertionError("Unused repository capability: findFailedByBizIds");
        }
}
