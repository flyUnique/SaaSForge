package io.saasforge.contract.port;

import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.contract.domain.ContractInstanceStatus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ContractInstanceRepository {

    Optional<ContractInstance> findById(Long tenantId, Long instanceId);

    Optional<ContractInstance> findByIdForUpdate(Long tenantId, Long sourceAppId, Long instanceId);

    Optional<ContractInstance> findByIdempotencyKey(Long tenantId, String idempotencyKey);

    List<ContractInstance> findByBizIds(Long tenantId, String bizType, Collection<String> bizIds);

    List<ContractInstance> findPage(
            Long tenantId,
            String contractNo,
            String bizType,
            String bizId,
            ContractInstanceStatus status,
            long offset,
            int limit
    );

    long count(
            Long tenantId,
            String contractNo,
            String bizType,
            String bizId,
            ContractInstanceStatus status
    );

    long countBySourceAppAndTemplate(Long sourceAppId, Long templateId);

    boolean insertIfAbsent(ContractInstance instance);

    boolean update(ContractInstance instance, long expectedVersionNo);
}
