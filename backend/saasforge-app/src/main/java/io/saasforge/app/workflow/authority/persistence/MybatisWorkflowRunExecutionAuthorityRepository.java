package io.saasforge.app.workflow.authority.persistence;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthority;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;

import java.util.Objects;
import java.util.Optional;

public final class MybatisWorkflowRunExecutionAuthorityRepository
        implements WorkflowRunExecutionAuthorityRepository {

    private final WorkflowRunExecutionAuthorityMapper mapper;
    private final WorkflowRunExecutionAuthorityEntityConverter converter;

    public MybatisWorkflowRunExecutionAuthorityRepository(
            WorkflowRunExecutionAuthorityMapper mapper,
            WorkflowRunExecutionAuthorityEntityConverter converter
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public void insert(WorkflowRunExecutionAuthority authority) {
        int inserted = mapper.insert(converter.toEntity(Objects.requireNonNull(
                authority,
                "authority must not be null"
        )));
        if (inserted != 1) {
            throw new IllegalStateException("workflow run execution authority insert must affect one row");
        }
    }

    @Override
    public Optional<WorkflowRunExecutionAuthority> find(
            Long tenantId,
            Long sourceAppId,
            Long workflowInstanceId
    ) {
        WorkflowRunExecutionAuthorityEntity row = mapper.selectOne(
                Wrappers.query(new WorkflowRunExecutionAuthorityEntity())
                        .eq("tenant_id", requirePositive(tenantId, "tenantId"))
                        .eq("source_app_id", requirePositive(sourceAppId, "sourceAppId"))
                        .eq("workflow_instance_id", requirePositive(workflowInstanceId, "workflowInstanceId"))
        );
        return Optional.ofNullable(row).map(converter::toAggregate);
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
