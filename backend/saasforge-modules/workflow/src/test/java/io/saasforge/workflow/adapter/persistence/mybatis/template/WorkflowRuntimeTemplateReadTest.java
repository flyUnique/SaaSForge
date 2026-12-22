package io.saasforge.workflow.adapter.persistence.mybatis.template;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.error.ApplicationException;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.adapter.transaction.SpringWorkflowTemplateLifecycleTransactionGuard;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class WorkflowRuntimeTemplateReadTest {
    @AfterEach
    void clearTransactionMarkers() {
        TransactionSynchronizationManager.clear();
    }

    @ParameterizedTest
    @MethodSource("visibleIds")
    void exactIdNeverDriftsToVisibleOverrideOrAnotherApp(Long app, Long tenant, Long id, boolean visible) {
        var memory = new InMemoryWorkflowTemplateRepository();
        for (long ownerApp : new long[]{11L, 12L}) {
            for (Long owner : Arrays.asList(null, 101L, 102L)) {
                memory.insert(ExactWorkflowTemplateReadTest.template(ownerApp * 1000 + (owner == null ? 0 : owner), ownerApp, owner));
            }
        }
        var result = memory.findByIdForRuntime(app, tenant, id);
        assertThat(result.isPresent()).isEqualTo(visible);
        var mapper = mock(WorkflowTemplateMapper.class);
        if (visible) {
            WorkflowTemplate expected = result.orElseThrow();
            when(mapper.selectByIdForRuntime(app, tenant, id))
                    .thenReturn(new WorkflowTemplateEntityConverter(new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC)).toEntity(expected));
        }
        var persisted = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC))
                .findByIdForRuntime(app, tenant, id);
        assertThat(persisted).usingRecursiveComparison().isEqualTo(result);
        persisted.ifPresent(template -> {
            assertThat(template.id()).isEqualTo(id);
            assertThat(template.appId()).isEqualTo(app);
            assertThat(template.tenantId()).isEqualTo(id % 1000 == 0 ? null : id % 1000);
            ExactWorkflowTemplateReadTest.assertSnapshot(template);
        });
        verify(mapper).selectByIdForRuntime(app, tenant, id);
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void validatesRuntimeIdsBeforeQuery() {
        var mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        var memory = new InMemoryWorkflowTemplateRepository();
        for (WorkflowTemplateRepository candidate : List.of(repository, memory)) {
            for (Long invalid : Arrays.asList(null, 0L, -1L)) {
                assertThatThrownBy(() -> candidate.findByIdForRuntime(invalid, 101L, 11000L)).isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> candidate.findByIdForRuntime(11L, invalid, 11000L)).isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> candidate.findByIdForRuntime(11L, 101L, invalid)).isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> candidate.findCurrentPublishedForStart(invalid, 101L, "same_flow")).isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> candidate.findCurrentPublishedForStart(11L, invalid, "same_flow")).isInstanceOf(IllegalArgumentException.class);
            }
            for (String invalid : Arrays.asList(null, "", " ")) {
                assertThatThrownBy(() -> candidate.findCurrentPublishedForStart(11L, 101L, invalid)).isInstanceOf(IllegalArgumentException.class);
            }
        }
        verifyNoInteractions(mapper);
    }

    @ParameterizedTest
    @MethodSource("unsupportedTransactions")
    void unsupportedTransactionFailsBeforeAnyStartSql(boolean active, boolean readOnly, Integer isolation) {
        TransactionSynchronizationManager.setActualTransactionActive(active);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(readOnly);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(isolation);
        var mapper = mock(WorkflowTemplateMapper.class);
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC));
        assertThatThrownBy(() -> repository.findCurrentPublishedForStart(11L, 101L, "same_flow"))
                .isInstanceOfSatisfying(ApplicationException.class, exception -> {
                    assertThat(exception.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_LIFECYCLE_TRANSACTION_UNSUPPORTED");
                    assertThat(exception.getMessage()).isEqualTo("Workflow template lifecycle requires a read-committed transaction");
                    assertThat(exception.getCause()).isNull();
                });
        verifyNoInteractions(mapper);
    }

    @Test
    void explicitReadCommittedInvokesSharedGuardBeforeLockingQueryAndPreservesActualOwner() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var events = new ArrayList<String>();
        var mapper = mock(WorkflowTemplateMapper.class);
        when(mapper.selectCurrentPublishedForStart(11L, 101L, "same_flow")).thenAnswer(call -> {
            events.add("query");
            return new WorkflowTemplateEntityConverter(new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC)).toEntity(published(11000L, 11L, null, 3));
        });
        var repository = new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC), () -> {
            events.add("guard");
            new SpringWorkflowTemplateLifecycleTransactionGuard().requireReadCommittedTransaction();
        });
        var selected = repository.findCurrentPublishedForStart(11L, 101L, "same_flow").orElseThrow();
        assertThat(events).containsExactly("guard", "query");
        assertThat(selected.id()).isEqualTo(11000L);
        assertThat(selected.tenantId()).isNull();
        assertThat(selected.status()).isEqualTo(WorkflowTemplateStatus.PUBLISHED);
        ExactWorkflowTemplateReadTest.assertSnapshot(selected);
        verify(mapper).selectCurrentPublishedForStart(11L, 101L, "same_flow");
        verifyNoMoreInteractions(mapper);
    }

    @Test
    void memoryStartSelectsTenantThenVersionAndKeepsAppAndOtherTenantOut() {
        var memory = new InMemoryWorkflowTemplateRepository();
        memory.insert(published(11000L, 11L, null, 9));
        memory.insert(published(11101L, 11L, 101L, 3));
        memory.insert(published(11102L, 11L, 101L, 4));
        memory.insert(published(11200L, 11L, 102L, 20));
        memory.insert(published(12000L, 12L, null, 30));
        memory.insert(ExactWorkflowTemplateReadTest.template(12101L, 12L, 101L));
        assertThat(memory.findCurrentPublishedForStart(11L, 101L, "same_flow")).get().extracting(WorkflowTemplate::id).isEqualTo(11102L);
        assertThat(memory.findCurrentPublishedForStart(11L, 102L, "same_flow")).get().extracting(WorkflowTemplate::id).isEqualTo(11200L);
        assertThat(memory.findCurrentPublishedForStart(12L, 101L, "same_flow")).get().extracting(WorkflowTemplate::id).isEqualTo(12000L);
        assertThat(memory.findCurrentPublishedForStart(12L, 102L, "missing")).isEmpty();
    }

    @Test
    void mapperUsesExactVisibleIdAndSeparateOrderedShareLockWithoutChangingOrdinaryReads() {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(WorkflowTemplateMapper.class);
        var exact = configuration.getMappedStatement(WorkflowTemplateMapper.class.getName() + ".selectByIdForRuntime")
                .getBoundSql(Map.of("appId", 11L, "tenantId", 101L, "templateId", 11000L));
        assertThat(exact.getSql().replaceAll("\\s+", " ").trim()).isEqualTo("select * from workflow_template where id = ?"
                + " and app_id = ? and (tenant_id is null or tenant_id = ?)");
        assertThat(exact.getParameterMappings()).extracting(mapping -> mapping.getProperty())
                .containsExactly("templateId", "appId", "tenantId");
        var start = configuration.getMappedStatement(WorkflowTemplateMapper.class.getName() + ".selectCurrentPublishedForStart")
                .getBoundSql(Map.of("appId", 11L, "tenantId", 101L, "flowCode", "same_flow"));
        assertThat(start.getSql().replaceAll("\\s+", " ").trim()).isEqualTo("select * from workflow_template where app_id = ?"
                + " and (tenant_id is null or tenant_id = ?) and flow_code = ? and status = 'PUBLISHED'"
                + " order by case when tenant_id = ? then 1 else 0 end desc, version desc limit 1 for share");
        assertThat(start.getParameterMappings()).extracting(mapping -> mapping.getProperty())
                .containsExactly("appId", "tenantId", "flowCode", "tenantId");
        var ordinary = configuration.getMappedStatement(WorkflowTemplateMapper.class.getName() + ".selectVisibleByAppTenantFlowCodeAndVersion")
                .getBoundSql(Map.of("appId", 11L, "tenantId", 101L, "flowCode", "same_flow", "version", 3));
        assertThat(ordinary.getSql().toLowerCase()).doesNotContain("for share", "for update");
        var mapper = mock(WorkflowTemplateMapper.class);
        when(mapper.selectRuntimeRows(any())).thenReturn(List.of());
        assertThat(new MybatisPlusWorkflowTemplateRepository(mapper, new tools.jackson.databind.json.JsonMapper(), java.time.Clock.fixed(java.time.Instant.parse("2026-10-01T00:00:00Z"), java.time.ZoneOffset.UTC))
                .findCurrentPublished(11L, 101L, "same_flow")).isEmpty();
        verify(mapper).selectRuntimeRows(any());
        verifyNoMoreInteractions(mapper);
    }

    static Stream<Arguments> visibleIds() {
        return Stream.of(Arguments.of(11L, 101L, 11000L, true), Arguments.of(11L, 102L, 11000L, true),
                Arguments.of(11L, 101L, 11101L, true), Arguments.of(11L, 102L, 11101L, false),
                Arguments.of(11L, 102L, 11102L, true), Arguments.of(11L, 101L, 11102L, false),
                Arguments.of(12L, 101L, 12000L, true), Arguments.of(12L, 102L, 12102L, true),
                Arguments.of(12L, 101L, 11000L, false), Arguments.of(11L, 101L, 12101L, false),
                Arguments.of(11L, 101L, 999L, false));
    }

    static Stream<Arguments> unsupportedTransactions() {
        return Stream.of(Arguments.of(false, false, null), Arguments.of(false, false, 2),
                Arguments.of(true, false, null), Arguments.of(true, true, 2), Arguments.of(true, false, 1),
                Arguments.of(true, false, 4), Arguments.of(true, false, 8));
    }

    private static WorkflowTemplate published(Long id, Long app, Long tenant, int version) {
        var t = ExactWorkflowTemplateReadTest.template(id, app, tenant);
        return new WorkflowTemplate(t.id(), t.appId(), t.tenantId(), t.flowCode(), t.flowName(), t.flowMode(), version,
                WorkflowTemplateStatus.PUBLISHED, t.serviceScope(), t.nodes(), t.templateConfig(), t.graphDefinition(),
                t.compiledPayload(), t.contentHash(), t.description(), t.publishedAt(), t.audit());
    }
}
