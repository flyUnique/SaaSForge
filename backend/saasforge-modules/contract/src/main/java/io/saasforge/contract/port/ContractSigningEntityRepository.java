package io.saasforge.contract.port;

import io.saasforge.contract.domain.ContractSigningEntity;

import java.util.Optional;
import java.util.List;

public interface ContractSigningEntityRepository {

    Optional<ContractSigningEntity> findById(Long appId, Long entityId);

    Optional<ContractSigningEntity> findByCode(Long appId, String entityCode);

    List<ContractSigningEntity> findAll(Long appId, boolean includeDisabled);

    void insert(ContractSigningEntity entity);

    boolean update(ContractSigningEntity entity, long expectedVersionNo);
}
