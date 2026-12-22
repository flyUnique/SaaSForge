package io.saasforge.contract.port;

import io.saasforge.contract.domain.ContractSealProfile;

import java.util.Optional;
import java.util.List;

public interface ContractSealProfileRepository {

    Optional<ContractSealProfile> findById(Long appId, Long sealProfileId);

    Optional<ContractSealProfile> findByEntityAndCode(Long appId, Long signingEntityId, String sealCode);

    List<ContractSealProfile> findAll(Long appId, boolean includeDisabled);

    void insert(ContractSealProfile profile);

    boolean update(ContractSealProfile profile, long expectedVersionNo);
}
