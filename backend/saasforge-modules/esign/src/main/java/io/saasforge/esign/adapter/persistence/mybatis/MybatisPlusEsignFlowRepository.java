package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.port.EsignFlowRepository;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusEsignFlowRepository implements EsignFlowRepository {

    private final EsignFlowMapper mapper;
    private final EsignEntityConverter converter;

    public MybatisPlusEsignFlowRepository(EsignFlowMapper mapper, ObjectMapper objectMapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = new EsignEntityConverter(Objects.requireNonNull(objectMapper, "objectMapper must not be null"));
    }

    @Override
    public Optional<EsignFlow> findById(long tenantId, long flowId) {
        return findOne(Wrappers.lambdaQuery(EsignFlowEntity.class)
                .eq(EsignFlowEntity::getTenantId, tenantId)
                .eq(EsignFlowEntity::getId, flowId));
    }

    @Override
    public Optional<EsignFlow> findByIdempotencyKey(long tenantId, String idempotencyKey) {
        return findOne(Wrappers.lambdaQuery(EsignFlowEntity.class)
                .eq(EsignFlowEntity::getTenantId, tenantId)
                .eq(EsignFlowEntity::getIdempotencyKey, requireText(idempotencyKey, "idempotencyKey")));
    }

    @Override
    public List<EsignFlow> findByBizRef(long tenantId, long sourceAppId, String bizType, String bizId) {
        return mapper.selectList(Wrappers.lambdaQuery(EsignFlowEntity.class)
                        .eq(EsignFlowEntity::getTenantId, tenantId)
                        .eq(EsignFlowEntity::getSourceAppId, sourceAppId)
                        .eq(EsignFlowEntity::getBizType, requireText(bizType, "bizType"))
                        .eq(EsignFlowEntity::getBizId, requireText(bizId, "bizId"))
                        .orderByDesc(EsignFlowEntity::getCreatedAt)
                        .orderByDesc(EsignFlowEntity::getId))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public boolean existsActiveByBizRef(long tenantId, long sourceAppId, String bizType, String bizId) {
        Long count = mapper.selectCount(Wrappers.lambdaQuery(EsignFlowEntity.class)
                .eq(EsignFlowEntity::getTenantId, tenantId)
                .eq(EsignFlowEntity::getSourceAppId, sourceAppId)
                .eq(EsignFlowEntity::getBizType, requireText(bizType, "bizType"))
                .eq(EsignFlowEntity::getBizId, requireText(bizId, "bizId"))
                .in(EsignFlowEntity::getStatus, List.of(
                        EsignFlowStatus.PREPARING.name(),
                        EsignFlowStatus.SIGN_URL_READY.name(),
                        EsignFlowStatus.SIGNING.name(),
                        EsignFlowStatus.COMPLETED_PENDING_ARCHIVE.name()
                )));
        return count != null && count > 0;
    }

    @Override
    public List<EsignFlow> findFailedByBizIds(long tenantId, long sourceAppId, String bizType, Collection<String> bizIds) {
        List<String> normalizedBizIds = Objects.requireNonNull(bizIds, "bizIds must not be null")
                .stream()
                .filter(value -> value != null && !value.isBlank())
                .distinct()
                .toList();
        if (normalizedBizIds.isEmpty()) {
            return List.of();
        }
        return mapper.selectList(Wrappers.lambdaQuery(EsignFlowEntity.class)
                        .eq(EsignFlowEntity::getTenantId, tenantId)
                        .eq(EsignFlowEntity::getSourceAppId, sourceAppId)
                        .eq(EsignFlowEntity::getBizType, requireText(bizType, "bizType"))
                        .eq(EsignFlowEntity::getStatus, EsignFlowStatus.FAILED.name())
                        .in(EsignFlowEntity::getBizId, normalizedBizIds)
                        .orderByDesc(EsignFlowEntity::getUpdatedAt)
                        .orderByDesc(EsignFlowEntity::getId))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public Optional<EsignFlow> findByProviderFlowId(long tenantId, EsignProvider provider, String providerFlowId) {
        return findOne(Wrappers.lambdaQuery(EsignFlowEntity.class)
                .eq(EsignFlowEntity::getTenantId, tenantId)
                .eq(EsignFlowEntity::getProvider, Objects.requireNonNull(provider, "provider must not be null").name())
                .eq(EsignFlowEntity::getProviderFlowId, requireText(providerFlowId, "providerFlowId")));
    }

    @Override
    public Optional<EsignFlow> findByProviderFlowId(EsignProvider provider, String providerFlowId) {
        return findOne(Wrappers.lambdaQuery(EsignFlowEntity.class)
                .eq(EsignFlowEntity::getProvider, Objects.requireNonNull(provider, "provider must not be null").name())
                .eq(EsignFlowEntity::getProviderFlowId, requireText(providerFlowId, "providerFlowId")));
    }

    @Override
    public EsignFlow save(EsignFlow flow) {
        Objects.requireNonNull(flow, "flow must not be null");
        EsignFlowEntity entity = converter.toEntity(flow);
        if (mapper.selectOne(scope(flow.tenantId(), flow.id())) == null) {
            mapper.insert(entity);
            return flow;
        }
        int updated = mapper.update(entity, scope(flow.tenantId(), flow.id())
                .eq(EsignFlowEntity::getVersionNo, flow.versionNo()));
        if (updated != 1) {
            throw new IllegalStateException("esign flow was modified concurrently");
        }
        return flow;
    }

    @Override
    public boolean insertIfAbsent(EsignFlow flow) {
        return mapper.insertIfAbsent(converter.toEntity(Objects.requireNonNull(flow, "flow must not be null"))) == 1;
    }

    private Optional<EsignFlow> findOne(Wrapper<EsignFlowEntity> query) {
        return Optional.ofNullable(mapper.selectOne(query)).map(converter::toDomain);
    }

    private static LambdaQueryWrapper<EsignFlowEntity> scope(Long tenantId, Long flowId) {
        return Wrappers.lambdaQuery(EsignFlowEntity.class)
                .eq(EsignFlowEntity::getTenantId, Objects.requireNonNull(tenantId, "tenantId must not be null"))
                .eq(EsignFlowEntity::getId, Objects.requireNonNull(flowId, "flowId must not be null"));
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
