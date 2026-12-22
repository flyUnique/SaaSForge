package io.saasforge.contract.port;

import io.saasforge.contract.domain.ContractSigningAuthorization;

import java.util.List;
import java.util.Optional;

public interface ContractSigningAuthorizationRepository {

    Optional<ContractSigningAuthorization> findById(Long appId, Long authorizationId);

    List<ContractSigningAuthorization> findByEntityAndSigner(
            Long appId,
            Long signingEntityId,
            Long signerProfileId
    );

    List<ContractSigningAuthorization> findAll(Long appId, boolean includeDisabled);

    void insert(ContractSigningAuthorization authorization);

    boolean update(ContractSigningAuthorization authorization, long expectedVersionNo);
}
