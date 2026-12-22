package io.saasforge.contract.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.domain.ContractTemplate;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.domain.ContractTemplateVersionStatus;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusContractTemplateRepositories {

    private final ContractTemplateRepository templates;
    private final ContractTemplateVersionRepository versions;
    private final ContractTemplateOptionRepository options;

    public MybatisPlusContractTemplateRepositories(
            ContractTemplateMapper templateMapper,
            ContractTemplateVersionMapper versionMapper,
            ContractTemplateOptionMapper optionMapper,
            ObjectMapper objectMapper
    ) {
        this(templateMapper, versionMapper, optionMapper, objectMapper, null);
    }

    public MybatisPlusContractTemplateRepositories(ContractTemplateMapper templateMapper, ContractTemplateVersionMapper versionMapper,
            ContractTemplateOptionMapper optionMapper, ObjectMapper objectMapper,
            io.saasforge.cache.adapter.metadata.NativeMetadataContentCache contentCache) {
        ObjectMapper requiredObjectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        ContractTemplateOptionMapper requiredOptionMapper = Objects.requireNonNull(
                optionMapper,
                "optionMapper must not be null"
        );
        templates = new TemplateRepository(
                Objects.requireNonNull(templateMapper, "templateMapper must not be null"),
                requiredObjectMapper
        );
        versions = new VersionRepository(
                Objects.requireNonNull(versionMapper, "versionMapper must not be null"),
                requiredOptionMapper,
                requiredObjectMapper,
                contentCache
        );
        options = new OptionRepository(requiredOptionMapper);
    }

    public ContractTemplateRepository templates() {
        return templates;
    }

    public ContractTemplateVersionRepository versions() {
        return versions;
    }

    public ContractTemplateOptionRepository options() {
        return options;
    }

    private record TemplateRepository(ContractTemplateMapper mapper, ObjectMapper objectMapper)
            implements ContractTemplateRepository {
        @Override
        public Optional<ContractTemplate> findById(Long appId, Long templateId) {
            return Optional.ofNullable(mapper.selectByAppIdAndId(appId, templateId))
                    .map(ContractEntityConverter::toDomain);
        }

        @Override
        public Optional<ContractTemplate> findByCode(Long appId, String templateCode) {
            return Optional.ofNullable(mapper.selectByAppIdAndCode(appId, templateCode))
                    .map(ContractEntityConverter::toDomain);
        }

        @Override
        public List<ContractTemplate> findPage(Long appId, long offset, int limit) {
            return mapper.selectPage(appId, offset, limit).stream()
                    .map(ContractEntityConverter::toDomain)
                    .toList();
        }

        @Override
        public long count(Long appId) {
            return mapper.countByAppId(appId);
        }

        @Override
        public void insert(ContractTemplate template) {
            mapper.insert(ContractEntityConverter.toEntity(template));
        }

        @Override
        public boolean update(ContractTemplate template, long expectedVersionNo) {
            return mapper.updateByAppIdAndVersion(
                    ContractEntityConverter.toEntity(template),
                    expectedVersionNo
            ) == 1;
        }

        @Override
        public void appendChange(ContractTemplateChange change) {
            mapper.insertChange(ContractEntityConverter.toEntity(change, objectMapper));
        }

        @Override
        public void detachChangeVersion(Long appId, Long templateId, Long versionId) {
            mapper.detachChangeVersion(appId, templateId, versionId);
        }

        @Override
        public boolean detachCurrentPublishedVersion(Long appId, Long templateId, long expectedVersionNo) {
            return mapper.detachCurrentPublishedVersion(appId, templateId, expectedVersionNo) == 1;
        }

        @Override
        public boolean hasRetainedHistory(Long appId, Long templateId) { return mapper.hasRetainedHistory(appId, templateId); }

        @Override
        public void deleteChanges(Long appId, Long templateId) {
            mapper.deleteChanges(appId, templateId);
        }

        @Override
        public boolean deleteTemplate(Long appId, Long templateId, long expectedVersionNo) {
            return mapper.deleteTemplate(appId, templateId, expectedVersionNo) == 1;
        }
    }

    private record VersionRepository(
            ContractTemplateVersionMapper mapper,
            ContractTemplateOptionMapper optionMapper,
            ObjectMapper objectMapper,
            io.saasforge.cache.adapter.metadata.NativeMetadataContentCache contentCache
    ) implements ContractTemplateVersionRepository {
        @Override
        public Optional<ContractTemplateVersion> findById(Long appId, Long versionId) {
            var row = read(appId, () -> mapper.selectByAppIdAndId(appId, versionId), () -> mapper.selectDescriptorById(appId, versionId));
            return Optional.ofNullable(row).map(this::toDomain);
        }

        @Override
        public Optional<ContractTemplateVersion> findCurrentPublished(Long appId, Long templateId) {
            var row = read(appId, () -> mapper.selectCurrentPublished(appId, templateId), () -> mapper.selectPublishedDescriptor(appId, templateId));
            return Optional.ofNullable(row).map(this::toDomain);
        }

        @Override
        public List<ContractTemplateVersion> findPage(Long appId, Long templateId, long offset, int limit) {
            var rows = contentCache == null ? mapper.selectPage(appId, templateId, offset, limit)
                    : contentCache.readAll(ContractTemplateContent.DEFINITION, io.saasforge.cache.core.CacheDataScope.app(appId),
                            () -> mapper.selectPage(appId, templateId, offset, limit),
                            () -> mapper.selectPageDescriptors(appId, templateId, offset, limit), mapper::selectExactContent);
            return toDomains(appId, rows);
        }

        @Override
        public long count(Long appId, Long templateId) {
            return mapper.countByTemplate(appId, templateId);
        }

        @Override
        public int findLatestVersionNo(Long appId, Long templateId) {
            return mapper.selectLatestVersionNo(appId, templateId);
        }

        @Override
        public void insert(ContractTemplateVersion version) {
            mapper.insert(ContractEntityConverter.toEntity(version, objectMapper));
        }

        @Override
        public boolean update(ContractTemplateVersion version, long expectedRowVersionNo) {
            return mapper.updateByAppIdAndVersion(
                    ContractEntityConverter.toEntity(version, objectMapper),
                    expectedRowVersionNo
            ) == 1;
        }

        @Override
        public boolean deleteDraft(Long appId, Long versionId, long expectedRowVersionNo) {
            return mapper.deleteDraftByAppIdAndVersion(appId, versionId, expectedRowVersionNo) == 1;
        }

        @Override
        public void deleteByTemplate(Long appId, Long templateId) {
            mapper.deleteByTemplate(appId, templateId);
        }

        private ContractTemplateVersionEntity read(Long appId, java.util.function.Supplier<ContractTemplateVersionEntity> original,
                java.util.function.Supplier<ContractTemplateVersionEntity> descriptor) {
            return contentCache == null ? original.get() : contentCache.read(ContractTemplateContent.DEFINITION,
                    io.saasforge.cache.core.CacheDataScope.app(appId), original, descriptor, mapper::selectExactContent);
        }

        private List<ContractTemplateVersion> toDomains(Long appId, List<ContractTemplateVersionEntity> rows) {
            if (rows.isEmpty()) return List.of();
            var ids = rows.stream().map(ContractTemplateVersionEntity::getId).toList();
            var policies = optionMapper.selectPolicyBatch(appId, ids).stream().collect(java.util.stream.Collectors.toMap(
                    ContractTemplatePolicyEntity::getTemplateVersionId, java.util.function.Function.identity()));
            var entities = groupOptions(optionMapper.selectEntityOptionsBatch(appId, ids));
            var signers = groupOptions(optionMapper.selectSignerOptionsBatch(appId, ids));
            var seals = groupOptions(optionMapper.selectSealOptionsBatch(appId, ids));
            return rows.stream().map(row -> ContractEntityConverter.toDomain(row, policies.get(row.getId()),
                    entities.getOrDefault(row.getId(), List.of()), signers.getOrDefault(row.getId(), List.of()),
                    seals.getOrDefault(row.getId(), List.of()), objectMapper)).toList();
        }

        private static java.util.Map<Long, List<ContractTemplateOptionEntity>> groupOptions(List<ContractTemplateOptionEntity> options) {
            return options.stream().collect(java.util.stream.Collectors.groupingBy(ContractTemplateOptionEntity::getTemplateVersionId));
        }

        private ContractTemplateVersion toDomain(ContractTemplateVersionEntity entity) {
            return ContractEntityConverter.toDomain(
                    entity,
                    optionMapper.selectPolicy(entity.getAppId(), entity.getId()),
                    optionMapper.selectEntityOptions(entity.getAppId(), entity.getId()),
                    optionMapper.selectSignerOptions(entity.getAppId(), entity.getId()),
                    optionMapper.selectSealOptions(entity.getAppId(), entity.getId()),
                    objectMapper
            );
        }
    }

    private record OptionRepository(ContractTemplateOptionMapper mapper) implements ContractTemplateOptionRepository {
        @Override
        public void replaceDraftOptions(ContractTemplateVersion version) {
            if (version.status() != ContractTemplateVersionStatus.DRAFT
                    && version.status() != ContractTemplateVersionStatus.VALIDATED) {
                throw new IllegalStateException("published template options are immutable");
            }
            mapper.deleteSealOptions(version.appId(), version.id());
            mapper.deleteSignerOptions(version.appId(), version.id());
            mapper.deleteEntityOptions(version.appId(), version.id());
            mapper.deletePolicy(version.appId(), version.id());
            if (version.signingPolicy() != null) {
                mapper.insertPolicy(ContractEntityConverter.toEntity(version.signingPolicy()));
            }
            version.signingOptions().entities().forEach(option -> mapper.insertEntityOption(
                    ContractEntityConverter.toEntity(
                            option.id(), version.appId(), version.id(), option.signingEntityId(),
                            option.defaultOption(), version.updatedAt()
                    )
            ));
            version.signingOptions().signers().forEach(option -> mapper.insertSignerOption(
                    ContractEntityConverter.toEntity(
                            option.id(), version.appId(), version.id(), option.signingAuthorizationId(),
                            option.defaultOption(), version.updatedAt()
                    )
            ));
            version.signingOptions().seals().forEach(option -> mapper.insertSealOption(
                    ContractEntityConverter.toEntity(
                            option.id(), version.appId(), version.id(), option.sealProfileId(),
                            option.defaultOption(), version.updatedAt()
                    )
            ));
        }

        @Override
        public void deleteDraftOptions(Long appId, Long versionId) {
            mapper.deleteSealOptions(appId, versionId);
            mapper.deleteSignerOptions(appId, versionId);
            mapper.deleteEntityOptions(appId, versionId);
            mapper.deletePolicy(appId, versionId);
        }

        @Override
        public void deleteTemplateOptions(Long appId, Long templateId) {
            mapper.deleteTemplateSealOptions(appId, templateId);
            mapper.deleteTemplateSignerOptions(appId, templateId);
            mapper.deleteTemplateEntityOptions(appId, templateId);
            mapper.deleteTemplatePolicies(appId, templateId);
        }
    }
}
