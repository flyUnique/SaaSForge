package io.saasforge.contract.adapter.persistence.mybatis;

import io.saasforge.contract.domain.ContractSealProfile;
import io.saasforge.contract.domain.ContractSignerProfile;
import io.saasforge.contract.domain.ContractSigningAuthorization;
import io.saasforge.contract.domain.ContractSigningEntity;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusContractSigningIdentityRepositories {

    private final ContractSigningEntityRepository entities;
    private final ContractSignerProfileRepository signers;
    private final ContractSigningAuthorizationRepository authorizations;
    private final ContractSealProfileRepository seals;

    public MybatisPlusContractSigningIdentityRepositories(
            ContractSigningEntityMapper entityMapper,
            ContractSignerProfileMapper signerMapper,
            ContractSigningAuthorizationMapper authorizationMapper,
            ContractSealProfileMapper sealMapper
    ) {
        entities = new EntityRepository(Objects.requireNonNull(entityMapper, "entityMapper must not be null"));
        signers = new SignerRepository(Objects.requireNonNull(signerMapper, "signerMapper must not be null"));
        authorizations = new AuthorizationRepository(Objects.requireNonNull(
                authorizationMapper,
                "authorizationMapper must not be null"
        ));
        seals = new SealRepository(Objects.requireNonNull(sealMapper, "sealMapper must not be null"));
    }

    public ContractSigningEntityRepository entities() {
        return entities;
    }

    public ContractSignerProfileRepository signers() {
        return signers;
    }

    public ContractSigningAuthorizationRepository authorizations() {
        return authorizations;
    }

    public ContractSealProfileRepository seals() {
        return seals;
    }

    private record EntityRepository(ContractSigningEntityMapper mapper)
            implements ContractSigningEntityRepository {

        @Override
        public Optional<ContractSigningEntity> findById(Long appId, Long entityId) {
            return Optional.ofNullable(mapper.selectByAppIdAndId(appId, entityId))
                    .map(ContractEntityConverter::toDomain);
        }

        @Override
        public Optional<ContractSigningEntity> findByCode(Long appId, String entityCode) {
            return Optional.ofNullable(mapper.selectByAppIdAndCode(appId, entityCode))
                    .map(ContractEntityConverter::toDomain);
        }

        @Override
        public List<ContractSigningEntity> findAll(Long appId, boolean includeDisabled) {
            return mapper.selectAllByAppId(appId, includeDisabled).stream()
                    .map(ContractEntityConverter::toDomain)
                    .toList();
        }

        @Override
        public void insert(ContractSigningEntity entity) {
            mapper.insert(ContractEntityConverter.toEntity(entity));
        }

        @Override
        public boolean update(ContractSigningEntity entity, long expectedVersionNo) {
            return mapper.updateByAppIdAndVersion(
                    ContractEntityConverter.toEntity(entity),
                    expectedVersionNo
            ) == 1;
        }
    }

    private record SignerRepository(ContractSignerProfileMapper mapper)
            implements ContractSignerProfileRepository {

        @Override
        public Optional<ContractSignerProfile> findById(Long appId, Long signerProfileId) {
            return Optional.ofNullable(mapper.selectByAppIdAndId(appId, signerProfileId))
                    .map(ContractEntityConverter::toDomain);
        }

        @Override
        public Optional<ContractSignerProfile> findByCode(Long appId, String signerCode) {
            return Optional.ofNullable(mapper.selectByAppIdAndCode(appId, signerCode))
                    .map(ContractEntityConverter::toDomain);
        }

        @Override
        public List<ContractSignerProfile> findAll(Long appId, boolean includeDisabled) {
            return mapper.selectAllByAppId(appId, includeDisabled).stream()
                    .map(ContractEntityConverter::toDomain)
                    .toList();
        }

        @Override
        public void insert(ContractSignerProfile profile) {
            mapper.insert(ContractEntityConverter.toEntity(profile));
        }

        @Override
        public boolean update(ContractSignerProfile profile, long expectedVersionNo) {
            return mapper.updateByAppIdAndVersion(
                    ContractEntityConverter.toEntity(profile),
                    expectedVersionNo
            ) == 1;
        }
    }

    private record AuthorizationRepository(ContractSigningAuthorizationMapper mapper)
            implements ContractSigningAuthorizationRepository {

        @Override
        public Optional<ContractSigningAuthorization> findById(Long appId, Long authorizationId) {
            return Optional.ofNullable(mapper.selectByAppIdAndId(appId, authorizationId))
                    .map(ContractEntityConverter::toDomain);
        }

        @Override
        public List<ContractSigningAuthorization> findByEntityAndSigner(
                Long appId,
                Long signingEntityId,
                Long signerProfileId
        ) {
            return mapper.selectByEntityAndSigner(appId, signingEntityId, signerProfileId).stream()
                    .map(ContractEntityConverter::toDomain)
                    .toList();
        }

        @Override
        public List<ContractSigningAuthorization> findAll(Long appId, boolean includeDisabled) {
            return mapper.selectAllByAppId(appId, includeDisabled).stream()
                    .map(ContractEntityConverter::toDomain)
                    .toList();
        }

        @Override
        public void insert(ContractSigningAuthorization authorization) {
            mapper.insert(ContractEntityConverter.toEntity(authorization));
        }

        @Override
        public boolean update(ContractSigningAuthorization authorization, long expectedVersionNo) {
            return mapper.updateByAppIdAndVersion(
                    ContractEntityConverter.toEntity(authorization),
                    expectedVersionNo
            ) == 1;
        }
    }

    private record SealRepository(ContractSealProfileMapper mapper) implements ContractSealProfileRepository {

        @Override
        public Optional<ContractSealProfile> findById(Long appId, Long sealProfileId) {
            return Optional.ofNullable(mapper.selectByAppIdAndId(appId, sealProfileId))
                    .map(ContractEntityConverter::toDomain);
        }

        @Override
        public Optional<ContractSealProfile> findByEntityAndCode(
                Long appId,
                Long signingEntityId,
                String sealCode
        ) {
            return Optional.ofNullable(mapper.selectByEntityAndCode(appId, signingEntityId, sealCode))
                    .map(ContractEntityConverter::toDomain);
        }

        @Override
        public List<ContractSealProfile> findAll(Long appId, boolean includeDisabled) {
            return mapper.selectAllByAppId(appId, includeDisabled).stream()
                    .map(ContractEntityConverter::toDomain)
                    .toList();
        }

        @Override
        public void insert(ContractSealProfile profile) {
            mapper.insert(ContractEntityConverter.toEntity(profile));
        }

        @Override
        public boolean update(ContractSealProfile profile, long expectedVersionNo) {
            return mapper.updateByAppIdAndVersion(
                    ContractEntityConverter.toEntity(profile),
                    expectedVersionNo
            ) == 1;
        }
    }
}
