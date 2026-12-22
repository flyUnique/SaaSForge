package io.saasforge.workflow.adapter.persistence.mybatis.instance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstancePage;
import io.saasforge.workflow.core.WorkflowInstancePageQuery;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MybatisPlusWorkflowInstanceRepositoryTest {

    @BeforeAll
    static void initializeTableMetadata() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new Configuration(), "workflow-instance-repository-test"),
                WorkflowInstanceEntity.class
        );
    }

    @Test
    void loadsTenantAggregateThroughForUpdateMapperQuery() {
        WorkflowInstanceMapper instanceMapper = mock(WorkflowInstanceMapper.class);
        WorkflowInstanceEntityConverter converter = mock(WorkflowInstanceEntityConverter.class);
        WorkflowInstanceEntity instanceEntity = new WorkflowInstanceEntity();
        WorkflowInstance instance = mock(WorkflowInstance.class);
        when(instanceMapper.selectByTenantAndIdForUpdate(2L, 8001L)).thenReturn(instanceEntity);
        when(converter.toDomain(instanceEntity)).thenReturn(instance);
        MybatisPlusWorkflowInstanceRepository repository = new MybatisPlusWorkflowInstanceRepository(instanceMapper, converter);

        assertThat(repository.findByIdForUpdate(2L, 8001L)).contains(instance);

        verify(instanceMapper).selectByTenantAndIdForUpdate(2L, 8001L);
    }

    @Test
    void loadsMultipleAggregatesByInstanceIdsWithOneInstanceAndOneNodeQuery() {
        WorkflowInstanceMapper instanceMapper = mock(WorkflowInstanceMapper.class);
        WorkflowInstanceEntityConverter converter = mock(WorkflowInstanceEntityConverter.class);
        WorkflowInstanceEntity firstEntity = instanceEntity(8001L);
        WorkflowInstanceEntity secondEntity = instanceEntity(8002L);
        WorkflowInstance firstInstance = mock(WorkflowInstance.class);
        WorkflowInstance secondInstance = mock(WorkflowInstance.class);
        when(instanceMapper.selectList(any())).thenReturn(List.of(firstEntity, secondEntity));
        when(converter.toDomain(firstEntity)).thenReturn(firstInstance);
        when(converter.toDomain(secondEntity)).thenReturn(secondInstance);
        MybatisPlusWorkflowInstanceRepository repository = new MybatisPlusWorkflowInstanceRepository(instanceMapper, converter);

        assertThat(repository.findByIds(2L, List.of(8001L, 8002L)))
                .containsExactly(firstInstance, secondInstance);

        verify(instanceMapper, times(1)).selectList(any());
    }

    @Test
    void checksActiveRunReferenceByTemplateScope() {
        WorkflowInstanceMapper instanceMapper = mock(WorkflowInstanceMapper.class);
        WorkflowInstanceEntityConverter converter = mock(WorkflowInstanceEntityConverter.class);
        when(instanceMapper.countActiveByTemplate(1L, 2L, "agent_onboarding", 3)).thenReturn(1);
        MybatisPlusWorkflowInstanceRepository repository = new MybatisPlusWorkflowInstanceRepository(instanceMapper, converter);

        assertThat(repository.existsActiveByTemplate(1L, 2L, "agent_onboarding", 3)).isTrue();

        verify(instanceMapper).countActiveByTemplate(1L, 2L, "agent_onboarding", 3);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void pagesRunsByTrustedScopeFiltersAndNewestFirstWithoutLoadingNodes() {
        WorkflowInstanceMapper instanceMapper = mock(WorkflowInstanceMapper.class);
        WorkflowInstanceEntityConverter converter = mock(WorkflowInstanceEntityConverter.class);
        WorkflowInstanceEntity instanceEntity = instanceEntity(8001L);
        WorkflowInstance instance = mock(WorkflowInstance.class);
        Page<WorkflowInstanceEntity> selected = new Page<>(2, 10);
        selected.setRecords(List.of(instanceEntity));
        selected.setTotal(21);
        when(instanceMapper.selectPage(any(Page.class), any(LambdaQueryWrapper.class))).thenReturn(selected);
        when(converter.toDomain(instanceEntity)).thenReturn(instance);
        MybatisPlusWorkflowInstanceRepository repository = new MybatisPlusWorkflowInstanceRepository(instanceMapper, converter);
        Instant createdFrom = Instant.parse("2026-08-26T00:00:00Z");
        Instant createdTo = Instant.parse("2026-08-27T00:00:00Z");

        WorkflowInstancePage page = repository.page(new WorkflowInstancePageQuery(
                1L,
                2L,
                "agent_onboarding",
                WorkflowInstanceStatus.ACTIVE,
                createdFrom,
                createdTo,
                2,
                10
        ));

        ArgumentCaptor<Page<WorkflowInstanceEntity>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        ArgumentCaptor<LambdaQueryWrapper<WorkflowInstanceEntity>> queryCaptor =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(instanceMapper).selectPage(pageCaptor.capture(), queryCaptor.capture());
        assertThat(pageCaptor.getValue().getCurrent()).isEqualTo(2);
        assertThat(pageCaptor.getValue().getSize()).isEqualTo(10);
        assertThat(page.items()).containsExactly(instance);
        assertThat(page.total()).isEqualTo(21);
        LambdaQueryWrapper<WorkflowInstanceEntity> wrapper = queryCaptor.getValue();
        String sqlSegment = wrapper.getSqlSegment();
        assertThat(wrapper.getParamNameValuePairs()).containsValues(
                1L,
                2L,
                "agent_onboarding",
                WorkflowInstanceStatus.ACTIVE.name(),
                createdFrom,
                createdTo
        );
        assertThat(sqlSegment.replace(" ", ""))
                .contains("source_app_id")
                .contains("tenant_id")
                .contains("flow_code")
                .contains("status")
                .contains("created_at")
                .doesNotContain("WITH")
                .endsWith("ORDERBYcreated_atDESC,idDESC");
    }

    private static WorkflowInstanceEntity instanceEntity(Long instanceId) {
        WorkflowInstanceEntity entity = new WorkflowInstanceEntity();
        entity.setId(instanceId);
        return entity;
    }

}
