package io.saasforge.contract.adapter.persistence.mybatis;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.domain.ContractInstance;
import io.saasforge.contract.domain.ContractInstanceStatus;
import io.saasforge.contract.port.ContractInstanceRepository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusContractInstanceRepository implements ContractInstanceRepository {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<Map<String, Object>>> LIST_TYPE = new TypeReference<>() { };

    private final ContractInstanceMapper mapper;
    private final ObjectMapper objectMapper;

    public MybatisPlusContractInstanceRepository(ContractInstanceMapper mapper, ObjectMapper objectMapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    public Optional<ContractInstance> findById(Long tenantId, Long instanceId) {
        return Optional.ofNullable(mapper.selectByTenantIdAndId(tenantId, instanceId)).map(this::toDomain);
    }

    @Override
    public Optional<ContractInstance> findByIdForUpdate(Long tenantId, Long sourceAppId, Long instanceId) {
        return Optional.ofNullable(mapper.selectByScopeAndIdForUpdate(tenantId, sourceAppId, instanceId)).map(this::toDomain);
    }

    @Override
    public Optional<ContractInstance> findByIdempotencyKey(Long tenantId, String idempotencyKey) {
        return Optional.ofNullable(mapper.selectByTenantIdAndIdempotencyKey(tenantId, idempotencyKey))
                .map(this::toDomain);
    }

    @Override
    public List<ContractInstance> findByBizIds(Long tenantId, String bizType, Collection<String> bizIds) {
        if (bizIds == null || bizIds.isEmpty()) {
            return List.of();
        }
        return mapper.selectByTenantIdAndBizIds(tenantId, bizType, List.copyOf(bizIds)).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<ContractInstance> findPage(
            Long tenantId,
            String contractNo,
            String bizType,
            String bizId,
            ContractInstanceStatus status,
            long offset,
            int limit
    ) {
        String statusValue = status == null ? null : status.name();
        return mapper.selectPage(tenantId, contractNo, bizType, bizId, statusValue, offset, limit).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public long count(
            Long tenantId,
            String contractNo,
            String bizType,
            String bizId,
            ContractInstanceStatus status
    ) {
        return mapper.countPage(tenantId, contractNo, bizType, bizId, status == null ? null : status.name());
    }

    @Override
    public long countBySourceAppAndTemplate(Long sourceAppId, Long templateId) {
        return mapper.countBySourceAppIdAndTemplateId(sourceAppId, templateId);
    }

    @Override
    public boolean insertIfAbsent(ContractInstance instance) {
        return mapper.insertIfAbsent(toEntity(instance)) == 1;
    }

    @Override
    public boolean update(ContractInstance instance, long expectedVersionNo) {
        return mapper.updateByTenantIdAndVersion(toEntity(instance), expectedVersionNo) == 1;
    }

    private ContractInstanceEntity toEntity(ContractInstance instance) {
        ContractInstanceEntity entity = new ContractInstanceEntity();
        entity.setId(instance.id());
        entity.setTenantId(instance.tenantId());
        entity.setSourceAppId(instance.sourceAppId());
        entity.setBizType(instance.bizType());
        entity.setBizId(instance.bizId());
        entity.setContractNo(instance.contractNo());
        entity.setTemplateId(instance.templateId());
        entity.setTemplateVersionId(instance.templateVersionId());
        entity.setGeneratedFileCode(instance.generatedFileCode());
        entity.setSignedFileCode(instance.signedFileCode());
        entity.setStatus(instance.status().name());
        entity.setIdempotencyKey(instance.idempotencyKey());
        entity.setSigningEntityId(instance.signingEntityId());
        entity.setSignerProfileId(instance.signerProfileId());
        entity.setSealProfileId(instance.sealProfileId());
        entity.setVariableSnapshot(write(instance.variableSnapshot()));
        entity.setSigningEntitySnapshot(write(instance.signingEntitySnapshot()));
        entity.setSignerSnapshot(write(instance.signerSnapshot()));
        entity.setSigningPolicySnapshot(write(instance.signingPolicySnapshot()));
        entity.setSignFieldSnapshot(write(instance.signFieldSnapshot()));
        entity.setCreatedAt(instance.createdAt());
        entity.setUpdatedAt(instance.updatedAt());
        entity.setVersionNo(instance.versionNo());
        return entity;
    }

    private ContractInstance toDomain(ContractInstanceEntity entity) {
        return new ContractInstance(
                entity.getId(), entity.getTenantId(), entity.getSourceAppId(), entity.getBizType(), entity.getBizId(),
                entity.getContractNo(), entity.getTemplateId(), entity.getTemplateVersionId(),
                entity.getGeneratedFileCode(), entity.getSignedFileCode(), ContractInstanceStatus.valueOf(entity.getStatus()),
                entity.getIdempotencyKey(), entity.getSigningEntityId(), entity.getSignerProfileId(),
                entity.getSealProfileId(), readMap(entity.getVariableSnapshot()),
                readMap(entity.getSigningEntitySnapshot()), readList(entity.getSignerSnapshot()),
                readMap(entity.getSigningPolicySnapshot()), readList(entity.getSignFieldSnapshot()),
                entity.getCreatedAt(), entity.getUpdatedAt(), entity.getVersionNo()
        );
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("failed to serialize contract instance snapshot", ex);
        }
    }

    private Map<String, Object> readMap(String json) {
        return read(json, MAP_TYPE);
    }

    private List<Map<String, Object>> readList(String json) {
        return read(json, LIST_TYPE);
    }

    private <T> T read(String json, TypeReference<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JacksonException ex) {
            throw new IllegalStateException("failed to parse contract instance snapshot", ex);
        }
    }
}
