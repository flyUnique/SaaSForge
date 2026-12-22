package io.saasforge.ai.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationSearchCriteria;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusAiInvocationRepository implements AiInvocationRepository {

    private final AiInvocationMapper invocationMapper;
    private final AiInvocationEntityConverter converter;

    public MybatisPlusAiInvocationRepository(
            AiInvocationMapper invocationMapper,
            AiInvocationEntityConverter converter
    ) {
        this.invocationMapper = Objects.requireNonNull(invocationMapper, "invocationMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");

    }

    @Override
    public void insert(AiInvocation invocation) {
        Objects.requireNonNull(invocation, "invocation must not be null");
        if (invocation.id() == null) {
            throw new IllegalArgumentException("invocation id must not be null");
        }
        if (invocationMapper.insert(converter.toEntity(invocation)) != 1) {
            throw new IllegalStateException("AI invocation insert failed");
        }
    }

    @Override
    public Optional<AiInvocation> findById(Long sourceAppId, Long tenantId, Long invocationId) {
        return findOne(
                Wrappers.lambdaQuery(AiInvocationEntity.class)
                        .eq(AiInvocationEntity::getSourceAppId, requireId(sourceAppId, "sourceAppId"))
                        .eq(AiInvocationEntity::getTenantId, requireTenantId(tenantId))
                        .eq(AiInvocationEntity::getId, requireId(invocationId, "invocationId"))
        );
    }

    @Override
    public Optional<AiInvocation> findByIdForUpdate(Long sourceAppId, Long tenantId, Long invocationId) {
        return findOne(
                Wrappers.lambdaQuery(AiInvocationEntity.class)
                        .eq(AiInvocationEntity::getSourceAppId, requireId(sourceAppId, "sourceAppId"))
                        .eq(AiInvocationEntity::getTenantId, requireTenantId(tenantId))
                        .eq(AiInvocationEntity::getId, requireId(invocationId, "invocationId"))
                        .last("FOR UPDATE")
        );
    }

    @Override
    public Optional<AiInvocation> findByIdempotencyKey(
            Long sourceAppId,
            Long tenantId,
            AiInvocationType invocationType,
            String useCaseCode,
            String bizType,
            String bizId,
            String idempotencyKey
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AiInvocationEntity> query =
                Wrappers.lambdaQuery(AiInvocationEntity.class)
                        .eq(AiInvocationEntity::getSourceAppId, requireId(sourceAppId, "sourceAppId"))
                        .eq(AiInvocationEntity::getTenantId, requireTenantId(tenantId))
                        .eq(AiInvocationEntity::getInvocationType, Objects.requireNonNull(invocationType, "invocationType must not be null").name())
                        .eq(AiInvocationEntity::getIdempotencyKey, idempotencyKey.trim());
        if (invocationType == AiInvocationType.STRUCTURED_USE_CASE) {
            query.eq(AiInvocationEntity::getUseCaseCode, requireText(useCaseCode, "useCaseCode"));
        } else {
            query.isNull(AiInvocationEntity::getUseCaseCode)
                    .eq(AiInvocationEntity::getBizType, requireText(bizType, "bizType"))
                    .eq(AiInvocationEntity::getBizId, requireText(bizId, "bizId"));
        }
        return findOne(query);
    }

    @Override
    public Optional<AiInvocation> findByAsyncJobId(Long sourceAppId, Long tenantId, Long asyncJobId) {
        return findOne(
                Wrappers.lambdaQuery(AiInvocationEntity.class)
                        .eq(AiInvocationEntity::getSourceAppId, requireId(sourceAppId, "sourceAppId"))
                        .eq(AiInvocationEntity::getTenantId, requireTenantId(tenantId))
                        .eq(AiInvocationEntity::getAsyncJobId, requireId(asyncJobId, "asyncJobId"))
        );
    }

    @Override
    public List<AiInvocation> findByBusinessReference(
            Long sourceAppId,
            Long tenantId,
            AiInvocationType invocationType,
            String bizType,
            String bizId,
            List<AiInvocationStatus> statuses,
            int limit
    ) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        if (statuses == null || statuses.isEmpty()) {
            throw new IllegalArgumentException("statuses must not be empty");
        }
        return invocationMapper.selectList(
                        Wrappers.lambdaQuery(AiInvocationEntity.class)
                                .eq(AiInvocationEntity::getSourceAppId, requireId(sourceAppId, "sourceAppId"))
                                .eq(AiInvocationEntity::getTenantId, requireTenantId(tenantId))
                                .eq(AiInvocationEntity::getInvocationType, Objects.requireNonNull(
                                        invocationType,
                                        "invocationType must not be null"
                                ).name())
                                .eq(AiInvocationEntity::getBizType, requireText(bizType, "bizType"))
                                .eq(AiInvocationEntity::getBizId, requireText(bizId, "bizId"))
                                .in(AiInvocationEntity::getStatus, statuses.stream().map(AiInvocationStatus::name).toList())
                                .orderByAsc(AiInvocationEntity::getId)
                                .last("LIMIT " + limit)
                )
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public List<AiInvocation> findByUseCaseAndBizIdPrefix(
            Long sourceAppId,
            Long tenantId,
            AiInvocationType invocationType,
            String useCaseCode,
            String bizType,
            String bizIdPrefix,
            List<AiInvocationStatus> statuses,
            int limit
    ) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        if (statuses == null || statuses.isEmpty()) {
            throw new IllegalArgumentException("statuses must not be empty");
        }
        return invocationMapper.selectList(
                        Wrappers.lambdaQuery(AiInvocationEntity.class)
                                .eq(AiInvocationEntity::getSourceAppId, requireId(sourceAppId, "sourceAppId"))
                                .eq(AiInvocationEntity::getTenantId, requireTenantId(tenantId))
                                .eq(AiInvocationEntity::getInvocationType, Objects.requireNonNull(
                                        invocationType,
                                        "invocationType must not be null"
                                ).name())
                                .eq(AiInvocationEntity::getUseCaseCode, requireText(useCaseCode, "useCaseCode"))
                                .eq(AiInvocationEntity::getBizType, requireText(bizType, "bizType"))
                                .likeRight(AiInvocationEntity::getBizId, requireText(bizIdPrefix, "bizIdPrefix"))
                                .in(AiInvocationEntity::getStatus, statuses.stream().map(AiInvocationStatus::name).toList())
                                .orderByDesc(AiInvocationEntity::getCreatedAt)
                                .last("LIMIT " + limit)
                )
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public List<AiInvocation> findPage(Long sourceAppId, Long tenantId, int offset, int limit) {
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        return invocationMapper.selectList(
                        Wrappers.lambdaQuery(AiInvocationEntity.class)
                                .eq(AiInvocationEntity::getSourceAppId, requireId(sourceAppId, "sourceAppId"))
                                .eq(AiInvocationEntity::getTenantId, requireTenantId(tenantId))
                                .orderByDesc(AiInvocationEntity::getCreatedAt)
                                .last("LIMIT " + limit + " OFFSET " + offset)
                )
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public long countByScope(Long sourceAppId, Long tenantId) {
        return invocationMapper.selectCount(
                Wrappers.lambdaQuery(AiInvocationEntity.class)
                        .eq(AiInvocationEntity::getSourceAppId, requireId(sourceAppId, "sourceAppId"))
                        .eq(AiInvocationEntity::getTenantId, requireTenantId(tenantId))
        );
    }

    @Override
    public List<AiInvocation> findPage(Long sourceAppId, Long tenantId,
            AiInvocationSearchCriteria criteria, int offset, int limit) {
        if (offset < 0 || limit < 1) {
            throw new IllegalArgumentException("invalid pagination");
        }
        return invocationMapper.selectList(searchQuery(sourceAppId, tenantId, criteria)
                        .orderByDesc(AiInvocationEntity::getCreatedAt)
                        .orderByDesc(AiInvocationEntity::getId)
                        .last("LIMIT " + limit + " OFFSET " + offset))
                .stream().map(converter::toDomain).toList();
    }

    @Override
    public long countByScope(Long sourceAppId, Long tenantId, AiInvocationSearchCriteria criteria) {
        return invocationMapper.selectCount(searchQuery(sourceAppId, tenantId, criteria));
    }

    @Override
    public boolean updateIfVersionMatches(AiInvocation invocation, long expectedVersionNo) {
        Objects.requireNonNull(invocation, "invocation must not be null");
        if (expectedVersionNo < 0) {
            throw new IllegalArgumentException("expectedVersionNo must not be negative");
        }
        AiInvocationEntity entity = converter.toEntity(invocation);
        int affected = invocationMapper.update(
                entity,
                Wrappers.lambdaUpdate(AiInvocationEntity.class)
                        .eq(AiInvocationEntity::getSourceAppId, invocation.sourceAppId())
                        .eq(AiInvocationEntity::getTenantId, invocation.tenantId())
                        .eq(AiInvocationEntity::getId, invocation.id())
                        .eq(AiInvocationEntity::getVersionNo, expectedVersionNo)
        );
        return affected == 1;
    }

    private Optional<AiInvocation> findOne(com.baomidou.mybatisplus.core.conditions.Wrapper<AiInvocationEntity> query) {
        return Optional.ofNullable(invocationMapper.selectOne(query)).map(converter::toDomain);
    }

    private com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AiInvocationEntity> searchQuery(
            Long sourceAppId,
            Long tenantId,
            AiInvocationSearchCriteria criteria
    ) {
        AiInvocationSearchCriteria filter = criteria == null ? AiInvocationSearchCriteria.emptyCriteria() : criteria;
        var query = Wrappers.lambdaQuery(AiInvocationEntity.class)
                .eq(AiInvocationEntity::getSourceAppId, requireId(sourceAppId, "sourceAppId"))
                .eq(AiInvocationEntity::getTenantId, requireTenantId(tenantId));
        if (filter.invocationType() != null) query.eq(AiInvocationEntity::getInvocationType, filter.invocationType().name());
        if (filter.status() != null) query.eq(AiInvocationEntity::getStatus, filter.status().name());
        if (filter.providerCode() != null) query.eq(AiInvocationEntity::getProviderCode, filter.providerCode());
        if (filter.modelName() != null) query.like(AiInvocationEntity::getModelName, filter.modelName());
        if (filter.bizType() != null) query.eq(AiInvocationEntity::getBizType, filter.bizType());
        if (filter.bizId() != null) query.eq(AiInvocationEntity::getBizId, filter.bizId());
        if (filter.createdFrom() != null) query.ge(AiInvocationEntity::getCreatedAt, filter.createdFrom());
        if (filter.createdTo() != null) query.lt(AiInvocationEntity::getCreatedAt, filter.createdTo());
        return query;
    }

    private static Long requireTenantId(Long tenantId) {
        return Objects.requireNonNull(tenantId, "tenantId must not be null");
    }

    private static Long requireId(Long value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
