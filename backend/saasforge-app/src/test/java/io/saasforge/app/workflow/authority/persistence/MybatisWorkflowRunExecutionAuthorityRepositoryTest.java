package io.saasforge.app.workflow.authority.persistence;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthority;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MybatisWorkflowRunExecutionAuthorityRepositoryTest {

    private static final Instant CREATED_AT = Instant.parse("2026-08-30T01:30:00Z");

    @Test
    void insertsAndFindsTheCompleteTrustedSnapshotByTenantAppAndInstance() {
        WorkflowRunExecutionAuthorityMapper mapper = mock(WorkflowRunExecutionAuthorityMapper.class);
        WorkflowRunExecutionAuthorityEntityConverter converter = new WorkflowRunExecutionAuthorityEntityConverter();
        MybatisWorkflowRunExecutionAuthorityRepository repository =
                new MybatisWorkflowRunExecutionAuthorityRepository(mapper, converter);
        WorkflowRunExecutionAuthority authority = authority();
        when(mapper.insert(any(WorkflowRunExecutionAuthorityEntity.class))).thenReturn(1);

        repository.insert(authority);

        ArgumentCaptor<WorkflowRunExecutionAuthorityEntity> inserted =
                ArgumentCaptor.forClass(WorkflowRunExecutionAuthorityEntity.class);
        verify(mapper).insert(inserted.capture());
        WorkflowRunExecutionAuthorityEntity row = inserted.getValue();
        assertThat(row.getTenantId()).isEqualTo(101L);
        assertThat(row.getSourceAppId()).isEqualTo(202L);
        assertThat(row.getWorkflowInstanceId()).isEqualTo(303L);
        assertThat(row.getPrincipalId()).isEqualTo(404L);
        assertThat(row.getSessionId()).isEqualTo(505L);
        assertThat(converter.toAggregate(row)).isEqualTo(authority);

        when(mapper.selectOne(any())).thenReturn(row);
        Optional<WorkflowRunExecutionAuthority> found = repository.find(101L, 202L, 303L);

        assertThat(found).contains(authority);
        Wrapper<WorkflowRunExecutionAuthorityEntity> query = capturedSelectOne(mapper);
        assertThat(query.getSqlSegment()).contains("tenant_id", "source_app_id", "workflow_instance_id");
    }

    @Test
    void doesNotHideDuplicateWorkflowAuthorityInsertion() {
        WorkflowRunExecutionAuthorityMapper mapper = mock(WorkflowRunExecutionAuthorityMapper.class);
        MybatisWorkflowRunExecutionAuthorityRepository repository =
                new MybatisWorkflowRunExecutionAuthorityRepository(
                        mapper,
                        new WorkflowRunExecutionAuthorityEntityConverter()
                );
        when(mapper.insert(any(WorkflowRunExecutionAuthorityEntity.class)))
                .thenThrow(new DuplicateKeyException("duplicate workflow authority"));

        assertThatThrownBy(() -> repository.insert(authority()))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<WorkflowRunExecutionAuthorityEntity> capturedSelectOne(
            WorkflowRunExecutionAuthorityMapper mapper
    ) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectOne(captor.capture());
        return captor.getValue();
    }

    private static WorkflowRunExecutionAuthority authority() {
        return new WorkflowRunExecutionAuthority(
                101L,
                202L,
                303L,
                new AgentRunIdentitySnapshot(
                        202L,
                        "business-app",
                        "Business App",
                        7L,
                        101L,
                        PrincipalType.SYS_USER,
                        404L,
                        AuthenticationMethod.BEARER,
                        505L,
                        "trace-workflow-authority",
                        "a".repeat(64),
                        "b".repeat(64),
                        "c".repeat(64),
                        "d".repeat(64)
                ),
                CREATED_AT
        );
    }
}
