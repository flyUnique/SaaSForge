package io.saasforge.workflow.adapter.persistence.mybatis.instance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstancePage;
import io.saasforge.workflow.core.WorkflowInstancePageQuery;
import io.saasforge.workflow.port.WorkflowInstanceRepository;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisPlusWorkflowInstanceRepository implements WorkflowInstanceRepository {

    private final WorkflowInstanceMapper instanceMapper;
    private final WorkflowInstanceEntityConverter converter;

    public MybatisPlusWorkflowInstanceRepository(
            WorkflowInstanceMapper instanceMapper,
            WorkflowInstanceEntityConverter converter
    ) {
        this.instanceMapper = Objects.requireNonNull(instanceMapper, "instanceMapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void save(WorkflowInstance instance) {
        WorkflowInstanceEntity incoming = converter.toInstanceEntity(instance);
        WorkflowInstanceEntity existing = instanceMapper.selectById(incoming.getId());
        if (existing == null) {
            if (instanceMapper.insert(incoming) != 1) {
                throw new ApplicationException(ErrorType.INTERNAL, "WORKFLOW_INSTANCE_INSERT_FAILED",
                        "Workflow instance insert did not affect exactly one row");
            }
        } else {
            if (!sameIdentity(existing, incoming)) {
                throw new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_INSTANCE_IDENTITY_CONFLICT",
                        "Workflow instance identity cannot be changed");
            }
            int updated = instanceMapper.updateState(incoming);
            if (updated != 1) {
                throw new ApplicationException(updated == 0 ? ErrorType.CONFLICT : ErrorType.INTERNAL,
                        "WORKFLOW_INSTANCE_UPDATE_FAILED", "Workflow instance update did not affect exactly one row");
            }
        }

    }

    private static boolean sameIdentity(WorkflowInstanceEntity existing, WorkflowInstanceEntity incoming) {
        return Objects.equals(existing.getId(), incoming.getId())
                && Objects.equals(existing.getSourceAppId(), incoming.getSourceAppId())
                && Objects.equals(existing.getTenantId(), incoming.getTenantId())
                && Objects.equals(existing.getFlowCode(), incoming.getFlowCode())
                && existing.getFlowVersion() == incoming.getFlowVersion()
                && Objects.equals(existing.getFlowMode(), incoming.getFlowMode())
                && Objects.equals(existing.getTemplateId(), incoming.getTemplateId())
                && Objects.equals(existing.getExpectedContentHash(), incoming.getExpectedContentHash());
    }

    @Override
    public Optional<WorkflowInstance> findById(Long instanceId) {
        return Optional.ofNullable(instanceMapper.selectById(Objects.requireNonNull(instanceId, "instanceId must not be null")))
                .map(instanceEntity -> converter.toDomain(instanceEntity));
    }

    @Override
    public Optional<WorkflowInstance> findById(Long tenantId, Long instanceId) {
        Long requiredTenantId = requireTenantId(tenantId);
        return Optional.ofNullable(instanceMapper.selectOne(
                        Wrappers.lambdaQuery(WorkflowInstanceEntity.class)
                                .eq(WorkflowInstanceEntity::getTenantId, requiredTenantId)
                                .eq(WorkflowInstanceEntity::getId, Objects.requireNonNull(instanceId, "instanceId must not be null"))
                ))
                .map(instanceEntity -> converter.toDomain(instanceEntity));
    }

    @Override
    public Optional<WorkflowInstance> findById(Long sourceAppId, Long tenantId, Long instanceId) {
        Long requiredSourceAppId = requireSourceAppId(sourceAppId);
        Long requiredTenantId = requireTenantId(tenantId);
        Long requiredInstanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        return Optional.ofNullable(instanceMapper.selectOne(
                        Wrappers.lambdaQuery(WorkflowInstanceEntity.class)
                                .eq(WorkflowInstanceEntity::getSourceAppId, requiredSourceAppId)
                                .eq(WorkflowInstanceEntity::getTenantId, requiredTenantId)
                                .eq(WorkflowInstanceEntity::getId, requiredInstanceId)
                ))
                .map(instanceEntity -> converter.toDomain(instanceEntity));
    }

    @Override
    public Optional<WorkflowInstance> findByIdForUpdate(Long tenantId, Long instanceId) {
        Long requiredTenantId = requireTenantId(tenantId);
        Long requiredInstanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        return Optional.ofNullable(instanceMapper.selectByTenantAndIdForUpdate(requiredTenantId, requiredInstanceId))
                .map(instanceEntity -> converter.toDomain(instanceEntity));
    }

    @Override
    public Optional<WorkflowInstance> findByIdForUpdate(Long sourceAppId, Long tenantId, Long instanceId) {
        Long requiredSourceAppId = requireSourceAppId(sourceAppId);
        Long requiredTenantId = requireTenantId(tenantId);
        Long requiredInstanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        return Optional.ofNullable(instanceMapper.selectBySourceAppTenantAndIdForUpdate(
                        requiredSourceAppId,
                        requiredTenantId,
                        requiredInstanceId
                ))
                .map(instanceEntity -> converter.toDomain(instanceEntity));
    }

    @Override
    public boolean existsActiveByTemplate(Long sourceAppId, Long tenantId, String flowCode, int flowVersion) {
        Long requiredSourceAppId = requireSourceAppId(sourceAppId);
        Long requiredTenantId = requireTenantId(tenantId);
        String requiredFlowCode = Objects.requireNonNull(flowCode, "flowCode must not be null");
        return instanceMapper.countActiveByTemplate(
                requiredSourceAppId,
                requiredTenantId,
                requiredFlowCode,
                flowVersion
        ) > 0;
    }

    @Override
    public boolean existsActiveByAppTemplate(Long sourceAppId, String flowCode, int flowVersion) {
        if (sourceAppId == null || sourceAppId <= 0 || flowCode == null || flowCode.isBlank() || flowVersion <= 0) {
            throw new IllegalArgumentException("App-wide active workflow predicate requires a positive App/version and nonblank flowCode");
        }
        return instanceMapper.existsActiveByAppTemplate(sourceAppId, flowCode, flowVersion);
    }

    @Override
    public WorkflowInstancePage page(WorkflowInstancePageQuery query) {
        WorkflowInstancePageQuery requiredQuery = Objects.requireNonNull(query, "query must not be null");
        LambdaQueryWrapper<WorkflowInstanceEntity> wrapper = Wrappers.lambdaQuery(WorkflowInstanceEntity.class)
                .eq(WorkflowInstanceEntity::getSourceAppId, requiredQuery.sourceAppId())
                .eq(WorkflowInstanceEntity::getTenantId, requiredQuery.tenantId());
        if (requiredQuery.flowCode() != null) {
            wrapper.eq(WorkflowInstanceEntity::getFlowCode, requiredQuery.flowCode());
        }
        if (requiredQuery.status() != null) {
            wrapper.eq(WorkflowInstanceEntity::getStatus, requiredQuery.status().name());
        }
        if (requiredQuery.createdFrom() != null) {
            wrapper.ge(WorkflowInstanceEntity::getCreatedAt, requiredQuery.createdFrom());
        }
        if (requiredQuery.createdTo() != null) {
            wrapper.le(WorkflowInstanceEntity::getCreatedAt, requiredQuery.createdTo());
        }
        wrapper.orderByDesc(WorkflowInstanceEntity::getCreatedAt)
                .orderByDesc(WorkflowInstanceEntity::getId);
        Page<WorkflowInstanceEntity> selected = instanceMapper.selectPage(
                new Page<>(requiredQuery.pageNo(), requiredQuery.pageSize()),
                wrapper
        );
        return new WorkflowInstancePage(
                selected.getRecords().stream()
                        .map(entity -> converter.toDomain(entity))
                        .toList(),
                selected.getTotal()
        );
    }

    @Override
    public List<WorkflowInstance> findByIds(Long tenantId, List<Long> instanceIds) {
        if (tenantId == null || instanceIds == null || instanceIds.isEmpty()) {
            return List.of();
        }
        List<Long> normalizedInstanceIds = instanceIds.stream().filter(Objects::nonNull).distinct().toList();
        if (normalizedInstanceIds.isEmpty()) {
            return List.of();
        }
        List<WorkflowInstanceEntity> instanceEntities = instanceMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowInstanceEntity.class)
                                .eq(WorkflowInstanceEntity::getTenantId, tenantId)
                                .in(WorkflowInstanceEntity::getId, normalizedInstanceIds)
                                .orderByAsc(WorkflowInstanceEntity::getCreatedAt)
                                .orderByAsc(WorkflowInstanceEntity::getId)
                );
        if (instanceEntities.isEmpty()) {
            return List.of();
        }
        return instanceEntities.stream().map(converter::toDomain).toList();
    }

    @Override
    public List<WorkflowInstance> findByIds(Long sourceAppId, Long tenantId, List<Long> instanceIds) {
        if (sourceAppId == null || tenantId == null || instanceIds == null || instanceIds.isEmpty()) {
            return List.of();
        }
        List<Long> normalizedInstanceIds = instanceIds.stream().filter(Objects::nonNull).distinct().toList();
        if (normalizedInstanceIds.isEmpty()) {
            return List.of();
        }
        List<WorkflowInstanceEntity> instanceEntities = instanceMapper.selectList(
                Wrappers.lambdaQuery(WorkflowInstanceEntity.class)
                        .eq(WorkflowInstanceEntity::getSourceAppId, sourceAppId)
                        .eq(WorkflowInstanceEntity::getTenantId, tenantId)
                        .in(WorkflowInstanceEntity::getId, normalizedInstanceIds)
                        .orderByAsc(WorkflowInstanceEntity::getCreatedAt)
                        .orderByAsc(WorkflowInstanceEntity::getId)
        );
        if (instanceEntities.isEmpty()) {
            return List.of();
        }
        return instanceEntities.stream().map(converter::toDomain).toList();
    }

    private static Long requireTenantId(Long tenantId) {
        return Objects.requireNonNull(tenantId, "tenantId must not be null");
    }

    private static Long requireSourceAppId(Long sourceAppId) {
        return Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
    }
}
