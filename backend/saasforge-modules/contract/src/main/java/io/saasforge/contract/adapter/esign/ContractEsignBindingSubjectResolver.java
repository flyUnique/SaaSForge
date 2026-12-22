package io.saasforge.contract.adapter.esign;

import io.saasforge.contract.domain.ContractSigningIdentityStatus;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.esign.domain.EsignSubjectRefType;
import io.saasforge.esign.port.EsignBindingSubjectResolverPort;

import java.util.Objects;

public final class ContractEsignBindingSubjectResolver implements EsignBindingSubjectResolverPort {

    private final ContractSigningEntityRepository entityRepository;
    private final ContractSignerProfileRepository signerRepository;
    private final ContractSealProfileRepository sealRepository;

    public ContractEsignBindingSubjectResolver(
            ContractSigningEntityRepository entityRepository,
            ContractSignerProfileRepository signerRepository,
            ContractSealProfileRepository sealRepository
    ) {
        this.entityRepository = Objects.requireNonNull(entityRepository, "entityRepository must not be null");
        this.signerRepository = Objects.requireNonNull(signerRepository, "signerRepository must not be null");
        this.sealRepository = Objects.requireNonNull(sealRepository, "sealRepository must not be null");
    }

    @Override
    public boolean exists(Long appId, EsignSubjectRefType type, String subjectId) {
        if (appId == null || appId <= 0 || type == null) {
            return false;
        }
        Long id = parsePositiveLong(subjectId);
        if (id == null) {
            return false;
        }
        return switch (type) {
            case CONTRACT_SIGNING_ENTITY -> entityRepository.findById(appId, id)
                    .filter(entity -> entity.status() == ContractSigningIdentityStatus.ACTIVE)
                    .isPresent();
            case CONTRACT_SIGNER_PROFILE -> signerRepository.findById(appId, id)
                    .filter(signer -> signer.status() == ContractSigningIdentityStatus.ACTIVE)
                    .isPresent();
            case CONTRACT_SEAL_PROFILE -> sealRepository.findById(appId, id)
                    .filter(seal -> seal.status() == ContractSigningIdentityStatus.ACTIVE)
                    .isPresent();
        };
    }

    private static Long parsePositiveLong(String value) {
        try {
            long id = Long.parseLong(value);
            return id > 0 ? id : null;
        } catch (NumberFormatException | NullPointerException ex) {
            return null;
        }
    }
}
