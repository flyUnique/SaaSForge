package io.saasforge.contract.port;

import io.saasforge.contract.domain.ContractSignerProfile;

import java.util.Optional;
import java.util.List;

public interface ContractSignerProfileRepository {

    Optional<ContractSignerProfile> findById(Long appId, Long signerProfileId);

    Optional<ContractSignerProfile> findByCode(Long appId, String signerCode);

    List<ContractSignerProfile> findAll(Long appId, boolean includeDisabled);

    void insert(ContractSignerProfile profile);

    boolean update(ContractSignerProfile profile, long expectedVersionNo);
}
