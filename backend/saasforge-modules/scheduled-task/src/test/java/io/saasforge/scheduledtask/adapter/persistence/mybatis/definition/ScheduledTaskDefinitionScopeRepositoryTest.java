package io.saasforge.scheduledtask.adapter.persistence.mybatis.definition;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule.MybatisPlusScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule.ScheduledTaskScheduleEntityConverter;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule.ScheduledTaskScheduleMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.MybatisPlusScheduledTaskTriggerRecordRepository;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordEntityConverter;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecordPageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.security.ExecutionScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionActor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPageQuery;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.service.ScheduledTaskConflictException;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskHandlerRegistry;
import io.saasforge.scheduledtask.core.service.ScheduledTaskNotFoundException;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.apache.ibatis.session.SqlSession;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class ScheduledTaskDefinitionScopeRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-09-20T01:00:00Z");
    private SqlSession session;
    private PostgreSQLContainer database;
    private JdbcTemplate jdbc;
    private MybatisPlusScheduledTaskDefinitionRepository repository;
    private MybatisPlusScheduledTaskScheduleRepository schedules;
    private ScheduledTaskDefinitionService service;
    private MybatisPlusScheduledTaskTriggerRecordRepository triggers;

    @BeforeEach
    void setUp() throws Exception {
        database = new PostgreSQLContainer("postgres:18-alpine");
        database.start();
        var dataSource = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
        PlatformSchemaFixture.initialize(dataSource);
        PlatformSchemaFixture.seedScope(dataSource, 1L, 1L);
        PlatformSchemaFixture.seedScope(dataSource, 2L, 1L);
        PlatformSchemaFixture.seedScope(dataSource, 1L, 2L);
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("truncate scheduled_task_trigger_record, scheduled_task_schedule, scheduled_task_definition cascade");
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.addMapper(ScheduledTaskDefinitionMapper.class);
        configuration.addMapper(ScheduledTaskScheduleMapper.class);
        configuration.addMapper(ScheduledTaskTriggerRecordMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        session = new SqlSessionTemplate(factory.getObject());
        repository = new MybatisPlusScheduledTaskDefinitionRepository(session.getMapper(ScheduledTaskDefinitionMapper.class),
                new ScheduledTaskDefinitionEntityConverter(new tools.jackson.databind.json.JsonMapper()));
        schedules = new MybatisPlusScheduledTaskScheduleRepository(session.getMapper(ScheduledTaskScheduleMapper.class),
                session.getMapper(ScheduledTaskTriggerRecordMapper.class),
                new ScheduledTaskScheduleEntityConverter(new tools.jackson.databind.json.JsonMapper()));
        triggers = new MybatisPlusScheduledTaskTriggerRecordRepository(session.getMapper(ScheduledTaskTriggerRecordMapper.class),
                new ScheduledTaskTriggerRecordEntityConverter(new tools.jackson.databind.json.JsonMapper()));
        service = new ScheduledTaskDefinitionService(repository,
                new ScheduledTaskHandlerRegistry(List.of(new Handler())), new AtomicLong(100)::incrementAndGet,
                Clock.fixed(NOW.plusSeconds(30), ZoneOffset.UTC));
    }

    @AfterEach
    void close() {
        if (database != null) database.close();
    }

    @Test
    void globalAndTwoAppDefinitionsHaveIndependentLookupsAndVisiblePages() {
        repository.insert(ScheduledTaskDefinition.createGlobal(10L, descriptor("global"), NOW));
        repository.insert(ScheduledTaskDefinition.create(11L, 1L, descriptor("same-code"), NOW));
        repository.insert(ScheduledTaskDefinition.create(12L, 2L, descriptor("same-code"), NOW));

        assertThat(repository.findById(1L, 10L)).isEmpty();
        assertThat(repository.findById(1L, 12L)).isEmpty();
        assertThat(repository.findGlobalByCode("same-code")).isEmpty();
        assertThat(repository.findVisibleById(2L, 10L)).isPresent();
        assertThat(service.listActive(1L)).extracting(ScheduledTaskDefinition::id).containsExactlyInAnyOrder(10L, 11L);
        assertThat(service.listActive(2L)).extracting(ScheduledTaskDefinition::id).containsExactlyInAnyOrder(10L, 12L);
        assertThat(service.page(new ScheduledTaskDefinitionPageQuery(2L, null, null, 1, 20)).items())
                .extracting(ScheduledTaskDefinition::id).containsExactlyInAnyOrder(10L, 12L);
    }

    @Test
    void administratorCanRestrictToCurrentAppAndReopenGloballyWithoutLosingCreatorOrLeavingAppId() {
        repository.insert(ScheduledTaskDefinition.createGlobal(10L, descriptor("cleanup"), NOW));

        ScheduledTaskDefinition restricted = service.changeScope(context(2L), 10L, MetadataScope.APP, 0);
        assertThat(repository.findVisibleById(1L, 10L)).isEmpty();
        assertThat(restricted.appId()).isEqualTo(2L);
        assertThat(restricted.updatedBy().id()).isEqualTo(42L);
        assertThatThrownBy(() -> service.changeScope(context(1L), 10L, MetadataScope.GLOBAL, 1))
                .isInstanceOf(ScheduledTaskNotFoundException.class);
        assertThatThrownBy(() -> service.changeScope(context(2L), 10L, MetadataScope.GLOBAL, 0))
                .isInstanceOf(ScheduledTaskConflictException.class);

        service.changeScope(context(2L), 10L, MetadataScope.GLOBAL, 1);

        ScheduledTaskDefinition global = repository.findGlobalById(10L).orElseThrow();
        assertThat(global.appId()).isNull();
        assertThat(global.versionNo()).isEqualTo(2);
        assertThat(global.createdAt()).isEqualTo(NOW);
        assertThat(global.createdBy()).isEqualTo(ScheduledTaskDefinitionActor.system("code-definition-bootstrap"));
        assertThat(global.updatedBy().type()).isEqualTo(PrincipalType.SYS_USER);
    }

    @Test
    void registrationPreservesAdminAppScopeAndDoesNotRecreateGlobalDefinition() {
        repository.insert(ScheduledTaskDefinition.createGlobal(10L, descriptor("cleanup"), NOW));
        service.changeScope(context(2L), 10L, MetadataScope.APP, 0);

        service.registerGlobalCodeDefinitions();

        assertThat(repository.findGlobalByCode("cleanup")).isEmpty();
        assertThat(repository.findByCode(2L, "cleanup")).hasValueSatisfying(definition -> {
            assertThat(definition.updatedBy().id()).isEqualTo(42L);
            assertThat(definition.versionNo()).isEqualTo(1);
        });
        assertThat(jdbc.queryForObject("select count(*) from scheduled_task_definition", Integer.class)).isEqualTo(1);
    }

    @Test
    void refusesScopeNarrowingWhileAnotherAppHasAnyPlan() {
        repository.insert(ScheduledTaskDefinition.createGlobal(10L, descriptor("cleanup"), NOW));
        insertPlan(20L, 1L, 2L, 10L);

        assertThatThrownBy(() -> service.changeScope(context(1L), 10L, MetadataScope.APP, 0))
                .isInstanceOf(ScheduledTaskConflictException.class)
                .satisfies(error -> assertThat(((ScheduledTaskConflictException) error).errorCode())
                        .isEqualTo("SCHEDULED_TASK_DEFINITION_USED_BY_OTHER_APPS"));
        assertThat(repository.findGlobalById(10L)).isPresent();
        assertThat(repository.findGlobalById(10L).orElseThrow().versionNo()).isZero();
    }

    @Test
    void archivedDuplicateRemainsReadableForHistoryButCannotRegisterOrBeReactivated() {
        repository.insert(ScheduledTaskDefinition.createGlobal(11L, descriptor("cleanup"), NOW));
        jdbc.update("update scheduled_task_definition set status = 'ARCHIVED' where id = 11");
        repository.insert(ScheduledTaskDefinition.createGlobal(10L, descriptor("cleanup"), NOW));

        assertThat(repository.findGlobalById(11L)).isPresent();
        assertThat(repository.findGlobalByCode("cleanup").orElseThrow().id()).isEqualTo(10L);
        assertThat(service.registerGlobalCodeDefinitions()).extracting(ScheduledTaskDefinition::id)
                .containsExactly(10L);
        assertThatThrownBy(() -> service.activate(context(1L), 11L)).isInstanceOf(ScheduledTaskNotFoundException.class);
        assertThatThrownBy(() -> service.changeScope(context(1L), 11L, MetadataScope.APP, 0))
                .isInstanceOf(ScheduledTaskNotFoundException.class);
    }

    @Test
    void scheduleDefinitionFilterIncludesGlobalDefinitionsAndPreservesAppAndTenantIsolation() {
        repository.insert(ScheduledTaskDefinition.createGlobal(10L, descriptor("cleanup"), NOW));
        repository.insert(ScheduledTaskDefinition.create(11L, 1L, descriptor("local"), NOW));
        repository.insert(ScheduledTaskDefinition.create(12L, 2L, descriptor("local"), NOW));
        insertPlan(20L, 1L, 1L, 10L);
        insertPlan(21L, 1L, 2L, 10L);
        insertPlan(22L, 2L, 1L, 10L);
        insertPlan(23L, 1L, 1L, 11L);
        insertPlan(24L, 1L, 2L, 12L);

        assertThat(schedules.page(planQuery(1L, "cleanup")).items()).extracting(ScheduledTaskSchedule::id)
                .containsExactly(20L);
        assertThat(schedules.page(planQuery(2L, "cleanup")).items()).extracting(ScheduledTaskSchedule::id)
                .containsExactly(21L);
        assertThat(schedules.page(planQuery(1L, "local")).items()).extracting(ScheduledTaskSchedule::id)
                .containsExactly(23L);
        assertThat(schedules.page(planQuery(2L, "local")).items()).extracting(ScheduledTaskSchedule::id)
                .containsExactly(24L);
    }

    @Test
    void platformPlansAndTriggerPagesUseDefinitionVisibilityWhilePreservingTenantAndAppIsolation() {
        repository.insert(ScheduledTaskDefinition.createGlobal(10L, descriptor("global"), NOW));
        repository.insert(ScheduledTaskDefinition.create(11L, 1L, descriptor("local"), NOW));
        repository.insert(ScheduledTaskDefinition.create(12L, 2L, descriptor("local"), NOW));
        insertExecution(20L, 1L, null, 10L, ExecutionScope.PLATFORM);
        insertExecution(21L, 1L, null, 11L, ExecutionScope.PLATFORM);
        insertExecution(22L, 1L, null, 12L, ExecutionScope.PLATFORM);
        insertExecution(23L, 1L, 1L, 10L, ExecutionScope.APP);
        insertExecution(24L, 1L, 2L, 10L, ExecutionScope.APP);
        insertExecution(25L, 2L, 1L, 10L, ExecutionScope.APP);

        assertThat(schedules.page(planQuery(1L, null)).items()).extracting(ScheduledTaskSchedule::id)
                .containsExactlyInAnyOrder(20L, 21L, 23L);
        assertThat(schedules.page(planQuery(2L, null)).items()).extracting(ScheduledTaskSchedule::id)
                .containsExactlyInAnyOrder(20L, 22L, 24L);
        assertThat(schedules.page(planQuery(1L, "local")).items()).extracting(ScheduledTaskSchedule::id)
                .containsExactly(21L);
        assertThat(schedules.page(planQuery(2L, "local")).items()).extracting(ScheduledTaskSchedule::id)
                .containsExactly(22L);
        assertThat(triggers.page(new ScheduledTaskTriggerRecordPageQuery(1L, 1L, null, null, 1, 20)).items())
                .extracting(ScheduledTaskTriggerRecord::scheduleId).containsExactlyInAnyOrder(20L, 21L, 23L);
        assertThat(triggers.page(new ScheduledTaskTriggerRecordPageQuery(1L, 2L, null, null, 1, 20)).items())
                .extracting(ScheduledTaskTriggerRecord::scheduleId).containsExactlyInAnyOrder(20L, 22L, 24L);
        ScheduledTaskScheduleService scheduleService = new ScheduledTaskScheduleService(schedules, repository, () -> 99L,
                Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(scheduleService.getVisible(1L, 1L, 21L).sourceAppId()).isNull();
        assertThatThrownBy(() -> scheduleService.getVisible(1L, 2L, 21L))
                .isInstanceOf(ScheduledTaskNotFoundException.class);
        assertThatThrownBy(() -> scheduleService.getVisible(2L, 1L, 21L))
                .isInstanceOf(ScheduledTaskNotFoundException.class);
        assertThat(repository.findByIdForPlatformExecution(12L)).isPresent();
        assertThat(repository.findVisibleById(1L, 12L)).isEmpty();
    }

    @Test
    void platformResultsHaveSeparateLookupAndDoNotPreventNarrowingMetadataVisibility() {
        repository.insert(ScheduledTaskDefinition.createGlobal(10L, descriptor("cleanup"), NOW));
        insertExecution(20L, 1L, null, 10L, ExecutionScope.PLATFORM);
        ScheduledTaskTriggerRecord record = triggers.findById(1L, 120L).orElseThrow();
        jdbc.update("""
                insert into async_job (job_id, tenant_id, execution_scope, source_app_id, requested_by_type,
                    requested_by_id, job_type, biz_type, biz_id, trigger_mode, status, max_attempts,
                    next_run_at, created_at, updated_at)
                values (88, 1, 'PLATFORM', null, 'SYSTEM', null, 'scheduled_task', 'scheduled_trigger',
                    '120', 'SCHEDULED', 'PENDING', 1, ?, ?, ?)
                """, NOW.atOffset(ZoneOffset.UTC), NOW.atOffset(ZoneOffset.UTC), NOW.atOffset(ZoneOffset.UTC));
        record.markAsyncJobSubmitted(88L, NOW);
        assertThat(triggers.updateIfVersionMatches(record, 0)).isTrue();

        assertThat(triggers.findRunningPlatformByAsyncJobId(1L, 88L)).hasSize(1);
        assertThat(triggers.findRunningByAsyncJobId(1L, 1L, 88L)).isEmpty();
        assertThat(triggers.findRunningByAsyncJobId(1L, 2L, 88L)).isEmpty();
        assertThatThrownBy(() -> triggers.findRunningByAsyncJobId(1L, null, 88L))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> triggers.findRunningPlatformByAsyncJobId(2L, 88L))
                .isInstanceOf(IllegalArgumentException.class);
        service.changeScope(context(2L), 10L, MetadataScope.APP, 0);
        assertThat(schedules.page(planQuery(1L, null)).items()).isEmpty();
        assertThat(schedules.page(planQuery(2L, "cleanup")).items()).extracting(ScheduledTaskSchedule::id)
                .containsExactly(20L);
        assertThat(triggers.page(new ScheduledTaskTriggerRecordPageQuery(1L, 1L, null, null, 1, 20)).items()).isEmpty();
        assertThat(triggers.findRunningPlatformByAsyncJobId(1L, 88L)).hasSize(1);
    }

    private void insertExecution(Long id, Long tenantId, Long appId, Long definitionId, ExecutionScope scope) {
        ScheduledTaskSchedule plan = ScheduledTaskSchedule.create(id, tenantId, appId, definitionId,
                "plan-" + id, "Plan", ScheduledTaskSchedulerType.SPRING, ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.FIXED_DELAY, null, Duration.ofSeconds(30), "UTC", Map.of(),
                ScheduledTaskClusterPolicy.SINGLETON, ScheduledTaskConcurrencyPolicy.ALLOW,
                ScheduledTaskMisfirePolicy.FIRE_ONCE, 1, Duration.ofMinutes(5), NOW, scope);
        schedules.insert(plan);
        triggers.insert(ScheduledTaskTriggerRecord.createRunning(id + 100,
                plan,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.FIXED_DELAY,
                NOW,
                NOW,
                "test-node",
                "SINGLETON",
                "platform-scope-test"));
    }

    private static ScheduledTaskSchedulePageQuery planQuery(Long appId, String code) {
        return new ScheduledTaskSchedulePageQuery(1L, appId, null, null, null, code, 1, 20);
    }

    private void insertPlan(Long id, Long tenantId, Long sourceAppId, Long definitionId) {
        jdbc.update("""
                insert into scheduled_task_schedule (id, tenant_id, source_app_id, execution_scope, definition_id, schedule_code,
                    schedule_name, scheduler_type, execution_mode, schedule_type, fixed_delay_seconds, timezone,
                    payload, cluster_policy, concurrency_policy, misfire_policy, max_attempts, status,
                    created_at, updated_at, version_no)
                values (?, ?, ?, 'APP', ?, ?, 'Plan', 'SPRING', 'DIRECT', 'FIXED_DELAY', 30, 'UTC', '{}',
                    'SINGLETON', 'SKIP_IF_RUNNING', 'FIRE_ONCE', 3, 'ENABLED', ?, ?, 0)
                """, id, tenantId, sourceAppId, definitionId, "plan-" + id, NOW.atOffset(ZoneOffset.UTC), NOW.atOffset(ZoneOffset.UTC));
    }

    private static SecurityContext context(Long appId) {
        return new SecurityContext(new TenantContext(1L, "platform", "PLATFORM", "Platform", 1),
                new AppContext(appId, "app-" + appId, "App " + appId, 1),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 42L, "Admin", "INTERNAL"), Set.of(), Set.of(), List.of(), "scope-test");
    }

    private static ScheduledTaskDefinitionDescriptor descriptor(String code) {
        return new ScheduledTaskDefinitionDescriptor(code, code, ScheduledTaskSource.CODE_REGISTERED, "cleanup-handler",
                ScheduledTaskExecutionMode.DIRECT, ScheduledTaskScheduleType.FIXED_DELAY, null, Duration.ofMinutes(5),
                "UTC", Map.of(), Map.of(), true);
    }

    private static final class Handler implements ScheduledTaskHandler {
        public String handlerKey() { return "cleanup-handler"; }
        public ScheduledTaskDefinitionDescriptor definition() { return descriptor("cleanup"); }
        public Set<ScheduledTaskExecutionMode> supportedExecutionModes() { return Set.of(ScheduledTaskExecutionMode.DIRECT); }
    }
}
