package io.saasforge.esign.adapter.persistence.mybatis;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderBindingStatus;
import io.saasforge.esign.domain.EsignProviderSealBinding;
import io.saasforge.esign.domain.EsignProviderSubjectBinding;
import io.saasforge.esign.domain.EsignProviderSubjectType;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusEsignProviderBindingRepositories {

    private final EsignProviderSubjectBindingRepository subjects;
    private final EsignProviderSealBindingRepository seals;

    public MybatisPlusEsignProviderBindingRepositories(
            EsignProviderSubjectBindingMapper subjectMapper,
            EsignProviderSealBindingMapper sealMapper
    ) {
        subjects = new SubjectRepository(Objects.requireNonNull(subjectMapper, "subjectMapper must not be null"));
        seals = new SealRepository(Objects.requireNonNull(sealMapper, "sealMapper must not be null"));
    }

    public EsignProviderSubjectBindingRepository subjects() {
        return subjects;
    }

    public EsignProviderSealBindingRepository seals() {
        return seals;
    }

    private record SubjectRepository(EsignProviderSubjectBindingMapper mapper)
            implements EsignProviderSubjectBindingRepository {

        @Override
        public Optional<EsignProviderSubjectBinding> findById(Long appId, Long bindingId) {
            return Optional.ofNullable(mapper.selectByAppIdAndId(appId, bindingId)).map(SubjectRepository::toDomain);
        }

        @Override
        public Optional<EsignProviderSubjectBinding> findActive(
                Long appId,
                EsignProvider provider,
                EsignProviderSubjectType subjectType,
                String subjectId
        ) {
            return Optional.ofNullable(mapper.selectActive(appId, provider.name(), subjectType.name(), subjectId))
                    .map(SubjectRepository::toDomain);
        }

        @Override
        public List<EsignProviderSubjectBinding> findAll(Long appId, EsignProvider provider) {
            return mapper.selectAll(appId, provider.name()).stream().map(SubjectRepository::toDomain).toList();
        }

        @Override
        public void insert(EsignProviderSubjectBinding binding) {
            mapper.insert(toEntity(binding));
        }

        @Override
        public boolean update(EsignProviderSubjectBinding binding, long expectedVersionNo) {
            return mapper.updateByAppIdAndVersion(toEntity(binding), expectedVersionNo) == 1;
        }

        private static EsignProviderSubjectBinding toDomain(EsignProviderSubjectBindingEntity entity) {
            return new EsignProviderSubjectBinding(
                    entity.getId(), entity.getAppId(), EsignProvider.valueOf(entity.getProvider()),
                    EsignProviderSubjectType.valueOf(entity.getSubjectType()), entity.getSubjectId(),
                    entity.getProviderAccountId(), entity.getProviderOrganizationId(),
                    EsignProviderBindingStatus.valueOf(entity.getStatus()), entity.getCreatedAt(),
                    entity.getUpdatedAt(), entity.getVersionNo()
            );
        }

        private static EsignProviderSubjectBindingEntity toEntity(EsignProviderSubjectBinding binding) {
            EsignProviderSubjectBindingEntity entity = new EsignProviderSubjectBindingEntity();
            entity.setId(binding.id());
            entity.setAppId(binding.appId());
            entity.setProvider(binding.provider().name());
            entity.setSubjectType(binding.subjectType().name());
            entity.setSubjectId(binding.subjectId());
            entity.setProviderAccountId(binding.providerAccountId());
            entity.setProviderOrganizationId(binding.providerOrganizationId());
            entity.setStatus(binding.status().name());
            entity.setCreatedAt(binding.createdAt());
            entity.setUpdatedAt(binding.updatedAt());
            entity.setVersionNo(binding.versionNo());
            return entity;
        }
    }

    private record SealRepository(EsignProviderSealBindingMapper mapper)
            implements EsignProviderSealBindingRepository {

        @Override
        public Optional<EsignProviderSealBinding> findById(Long appId, Long bindingId) {
            return Optional.ofNullable(mapper.selectByAppIdAndId(appId, bindingId)).map(SealRepository::toDomain);
        }

        @Override
        public Optional<EsignProviderSealBinding> findActive(
                Long appId,
                EsignProvider provider,
                Long sealProfileId
        ) {
            return Optional.ofNullable(mapper.selectActive(appId, provider.name(), sealProfileId))
                    .map(SealRepository::toDomain);
        }

        @Override
        public List<EsignProviderSealBinding> findAll(Long appId, EsignProvider provider) {
            return mapper.selectAll(appId, provider.name()).stream().map(SealRepository::toDomain).toList();
        }

        @Override
        public void insert(EsignProviderSealBinding binding) {
            mapper.insert(toEntity(binding));
        }

        @Override
        public boolean update(EsignProviderSealBinding binding, long expectedVersionNo) {
            return mapper.updateByAppIdAndVersion(toEntity(binding), expectedVersionNo) == 1;
        }

        private static EsignProviderSealBinding toDomain(EsignProviderSealBindingEntity entity) {
            return new EsignProviderSealBinding(
                    entity.getId(), entity.getAppId(), EsignProvider.valueOf(entity.getProvider()),
                    entity.getSealProfileId(), entity.getProviderSealId(),
                    EsignProviderBindingStatus.valueOf(entity.getStatus()), entity.getCreatedAt(),
                    entity.getUpdatedAt(), entity.getVersionNo()
            );
        }

        private static EsignProviderSealBindingEntity toEntity(EsignProviderSealBinding binding) {
            EsignProviderSealBindingEntity entity = new EsignProviderSealBindingEntity();
            entity.setId(binding.id());
            entity.setAppId(binding.appId());
            entity.setProvider(binding.provider().name());
            entity.setSealProfileId(binding.sealProfileId());
            entity.setProviderSealId(binding.providerSealId());
            entity.setStatus(binding.status().name());
            entity.setCreatedAt(binding.createdAt());
            entity.setUpdatedAt(binding.updatedAt());
            entity.setVersionNo(binding.versionNo());
            return entity;
        }
    }
}
