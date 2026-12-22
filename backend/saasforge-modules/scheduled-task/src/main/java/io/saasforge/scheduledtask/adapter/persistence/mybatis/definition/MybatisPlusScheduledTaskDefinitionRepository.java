package io.saasforge.scheduledtask.adapter.persistence.mybatis.definition;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionStatus;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusScheduledTaskDefinitionRepository implements ScheduledTaskDefinitionRepository {

    private final ScheduledTaskDefinitionMapper mapper;
    private final ScheduledTaskDefinitionEntityConverter converter;

    public MybatisPlusScheduledTaskDefinitionRepository(
            ScheduledTaskDefinitionMapper mapper,
            ScheduledTaskDefinitionEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public Optional<ScheduledTaskDefinition> findByIdForPlatformExecution(Long definitionId) {
        return Optional.ofNullable(mapper.selectById(Objects.requireNonNull(definitionId, "definitionId must not be null")))
                .map(converter::toDomain);
    }

    @Override
    public void save(ScheduledTaskDefinition definition) {
        MybatisPlusRepositorySupport.upsertById(mapper, converter.toEntity(definition));
    }

    @Override
    public void insert(ScheduledTaskDefinition definition) {
        mapper.insert(converter.toEntity(definition));
    }

    @Override
    public boolean updateIfVersionMatches(ScheduledTaskDefinition definition, long expectedVersionNo) {
        Objects.requireNonNull(definition, "definition must not be null");
        return mapper.update(
                converter.toEntity(definition),
                Wrappers.lambdaUpdate(ScheduledTaskDefinitionEntity.class)
                        .eq(ScheduledTaskDefinitionEntity::getId, definition.id())
                        .eq(ScheduledTaskDefinitionEntity::getVersionNo, expectedVersionNo)
        ) == 1;
    }

    @Override
    public Optional<ScheduledTaskDefinition> findById(Long appId, Long definitionId) {
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(ScheduledTaskDefinitionEntity.class)
                        .eq(ScheduledTaskDefinitionEntity::getMetadataScope, "APP")
                        .eq(ScheduledTaskDefinitionEntity::getAppId, Objects.requireNonNull(appId, "appId must not be null"))
                        .eq(ScheduledTaskDefinitionEntity::getId, Objects.requireNonNull(definitionId, "definitionId must not be null"))))
                .map(converter::toDomain);
    }

    @Override
    public Optional<ScheduledTaskDefinition> findByCode(Long appId, String taskCode) {
        if (taskCode == null || taskCode.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.selectOne(Wrappers.lambdaQuery(ScheduledTaskDefinitionEntity.class)
                        .eq(ScheduledTaskDefinitionEntity::getMetadataScope, "APP")
                        .eq(ScheduledTaskDefinitionEntity::getAppId, Objects.requireNonNull(appId, "appId must not be null"))
                        .eq(ScheduledTaskDefinitionEntity::getTaskCode, taskCode)
                        .ne(ScheduledTaskDefinitionEntity::getStatus, "ARCHIVED")))
                .map(converter::toDomain);
    }

    @Override
    public List<ScheduledTaskDefinition> findActiveByAppId(Long appId) {
        return mapper.selectList(Wrappers.lambdaQuery(ScheduledTaskDefinitionEntity.class)
                        .eq(ScheduledTaskDefinitionEntity::getMetadataScope, "APP")
                        .eq(ScheduledTaskDefinitionEntity::getAppId, Objects.requireNonNull(appId, "appId must not be null"))
                        .eq(ScheduledTaskDefinitionEntity::getStatus, ScheduledTaskDefinitionStatus.ACTIVE.name())
                        .orderByAsc(ScheduledTaskDefinitionEntity::getTaskCode))
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public Optional<ScheduledTaskDefinition> findGlobalById(Long definitionId) {
        return Optional.ofNullable(mapper.selectOne(globalQuery()
                .eq(ScheduledTaskDefinitionEntity::getId, Objects.requireNonNull(definitionId))))
                .map(converter::toDomain);
    }

    @Override
    public Optional<ScheduledTaskDefinition> findGlobalByCode(String taskCode) {
        return Optional.ofNullable(mapper.selectOne(globalQuery()
                .eq(ScheduledTaskDefinitionEntity::getTaskCode, Objects.requireNonNull(taskCode))
                .ne(ScheduledTaskDefinitionEntity::getStatus, "ARCHIVED")))
                .map(converter::toDomain);
    }

    @Override
    public List<ScheduledTaskDefinition> findActiveGlobal() {
        return mapper.selectList(globalQuery().eq(ScheduledTaskDefinitionEntity::getStatus, "ACTIVE"))
                .stream().map(converter::toDomain).toList();
    }

    @Override
    public List<ScheduledTaskDefinition> findAllByCodeForRegistration(String taskCode) {
        return mapper.selectList(Wrappers.lambdaQuery(ScheduledTaskDefinitionEntity.class)
                        .eq(ScheduledTaskDefinitionEntity::getTaskCode, Objects.requireNonNull(taskCode))
                        .ne(ScheduledTaskDefinitionEntity::getStatus, "ARCHIVED"))
                .stream().map(converter::toDomain).toList();
    }

    @Override
    public boolean hasSchedulesOutsideApp(Long definitionId, Long appId) {
        return mapper.hasSchedulesOutsideApp(definitionId, appId);
    }

    private LambdaQueryWrapper<ScheduledTaskDefinitionEntity> globalQuery() {
        return Wrappers.lambdaQuery(ScheduledTaskDefinitionEntity.class)
                .eq(ScheduledTaskDefinitionEntity::getMetadataScope, "GLOBAL")
                .isNull(ScheduledTaskDefinitionEntity::getAppId);
    }

    @Override
    public ScheduledTaskDefinitionPage pageVisible(ScheduledTaskDefinitionPageQuery query) {
        Objects.requireNonNull(query.appId(), "appId must not be null");
        return page(query, Wrappers.lambdaQuery(ScheduledTaskDefinitionEntity.class)
                .and(scope -> scope
                        .nested(app -> app.eq(ScheduledTaskDefinitionEntity::getMetadataScope, "APP")
                                .eq(ScheduledTaskDefinitionEntity::getAppId, query.appId()))
                        .or(global -> global.eq(ScheduledTaskDefinitionEntity::getMetadataScope, "GLOBAL")
                                .isNull(ScheduledTaskDefinitionEntity::getAppId))));
    }

    @Override
    public ScheduledTaskDefinitionPage page(ScheduledTaskDefinitionPageQuery query) {
        return page(query, Wrappers.lambdaQuery(ScheduledTaskDefinitionEntity.class)
                .eq(ScheduledTaskDefinitionEntity::getMetadataScope, "APP")
                .eq(ScheduledTaskDefinitionEntity::getAppId, Objects.requireNonNull(query.appId())));
    }

    private ScheduledTaskDefinitionPage page(ScheduledTaskDefinitionPageQuery query,
            LambdaQueryWrapper<ScheduledTaskDefinitionEntity> wrapper) {
        Objects.requireNonNull(query, "query must not be null");
        if (query.status() != null) {
            wrapper.eq(ScheduledTaskDefinitionEntity::getStatus, query.status().name());
        }
        if (hasText(query.keyword())) {
            wrapper.and(nested -> nested
                    .like(ScheduledTaskDefinitionEntity::getTaskCode, query.keyword())
                    .or()
                    .like(ScheduledTaskDefinitionEntity::getTaskName, query.keyword()));
        }
        wrapper.orderByDesc(ScheduledTaskDefinitionEntity::getUpdatedAt)
                .orderByDesc(ScheduledTaskDefinitionEntity::getId);
        Page<ScheduledTaskDefinitionEntity> page = mapper.selectPage(new Page<>(query.pageNo(), query.pageSize()), wrapper);
        return new ScheduledTaskDefinitionPage(
                page.getRecords().stream().map(converter::toDomain).toList(),
                page.getTotal(),
                query.pageNo(),
                query.pageSize()
        );
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
