package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignProvider;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface EsignFlowRepository {
    Optional<EsignFlow> findById(long tenantId, long flowId);
    Optional<EsignFlow> findByIdempotencyKey(long tenantId, String idempotencyKey);
    List<EsignFlow> findByBizRef(long tenantId, long sourceAppId, String bizType, String bizId);
    boolean existsActiveByBizRef(long tenantId, long sourceAppId, String bizType, String bizId);
    List<EsignFlow> findFailedByBizIds(long tenantId, long sourceAppId, String bizType, Collection<String> bizIds);
    Optional<EsignFlow> findByProviderFlowId(long tenantId, EsignProvider provider, String providerFlowId);
    Optional<EsignFlow> findByProviderFlowId(EsignProvider provider, String providerFlowId);
    EsignFlow save(EsignFlow flow);
    boolean insertIfAbsent(EsignFlow flow);
}
