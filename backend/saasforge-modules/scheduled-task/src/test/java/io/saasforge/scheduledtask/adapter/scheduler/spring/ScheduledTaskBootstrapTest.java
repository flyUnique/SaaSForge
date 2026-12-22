package io.saasforge.scheduledtask.adapter.scheduler.spring;

import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefaults;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskHandlerRegistry;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskSchedulerAdapter;
import io.saasforge.security.TenantIds;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.scheduledtask.adapter.asynctask.AsyncJobDueJobScheduledTaskHandler;
import io.saasforge.scheduledtask.autoconfigure.ScheduledTaskRuntimeProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ScheduledTaskBootstrapTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-09-01T02:00:00Z"), ZoneOffset.UTC);
    private static final Long SECONDARY_APP_ID = 2L;

    @Test
    void bootstrapsPlatformScannerWithoutAnApplicationSourceConfiguration() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        ScheduledTaskHandlerRegistry handlers = new ScheduledTaskHandlerRegistry(List.of(
                new AsyncJobDueJobScheduledTaskHandler(mock(AsyncJobScheduler.class), new ScheduledTaskRuntimeProperties())));
        AtomicLong ids = new AtomicLong(1000L);
        ScheduledTaskDefinitionService definitionService = new ScheduledTaskDefinitionService(definitions, handlers,
                ids::incrementAndGet, CLOCK);
        ScheduledTaskScheduleService scheduleService = new ScheduledTaskScheduleService(schedules, definitions,
                ids::incrementAndGet, CLOCK, handlers, new ScheduledTaskDefaults(ScheduledTaskSchedulerType.SPRING));
        RecordingSchedulerAdapter adapter = new RecordingSchedulerAdapter();

        new ScheduledTaskBootstrap(definitionService, scheduleService, schedules, List.of(adapter))
                .onApplicationEvent(null);

        assertThat(schedules.findByCode(TenantIds.DEFAULT_PLATFORM_TENANT_ID, AsyncJobDueJobScheduledTaskHandler.TASK_CODE))
                .hasValueSatisfying(plan -> {
                    assertThat(plan.sourceAppId()).isNull();
                    assertThat(plan.executionScope()).isEqualTo(io.saasforge.security.ExecutionScope.PLATFORM);
                });
        assertThat(adapter.refreshedSchedules).hasSize(1);
    }

    @Test
    void skipsDefinitionAndScheduleRegistrationWhenBootstrapIsDisabled() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        ScheduledTaskHandlerRegistry handlers = new ScheduledTaskHandlerRegistry(List.of(
                new TestHandler("platform-cleanup-handler", descriptor("platform-cleanup", "platform-cleanup-handler"),
                        Set.of(1L))
        ));
        AtomicLong ids = new AtomicLong(1000L);
        ScheduledTaskDefinitionService definitionService = new ScheduledTaskDefinitionService(
                definitions,
                handlers,
                ids::incrementAndGet,
                CLOCK
        );
        ScheduledTaskScheduleService scheduleService = new ScheduledTaskScheduleService(
                schedules,
                definitions,
                ids::incrementAndGet,
                CLOCK,
                handlers,
                new ScheduledTaskDefaults(ScheduledTaskSchedulerType.SPRING)
        );
        RecordingSchedulerAdapter adapter = new RecordingSchedulerAdapter();
        ScheduledTaskBootstrap bootstrap = new ScheduledTaskBootstrap(
                definitionService,
                scheduleService,
                schedules,
                List.of(adapter),
                false
        );

        bootstrap.onApplicationEvent(null);

        assertThat(definitions.findGlobalByCode("platform-cleanup")).isEmpty();
        assertThat(schedules.findEnabled()).isEmpty();
        assertThat(adapter.refreshedSchedules).isEmpty();
    }

    @Test
    void registersCodeDefinitionsAndDefaultSchedulesForHandlerDeclaredApps() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        ScheduledTaskHandlerRegistry handlers = new ScheduledTaskHandlerRegistry(List.of(
                new TestHandler("platform-cleanup-handler", descriptor("platform-cleanup", "platform-cleanup-handler"),
                        Set.of(1L)),
                new TestHandler("app-b-exchange-rate-handler",
                        descriptor("platform-exchange-rate-sync", "app-b-exchange-rate-handler"),
                        Set.of(SECONDARY_APP_ID))
        ));
        AtomicLong ids = new AtomicLong(1000L);
        ScheduledTaskDefinitionService definitionService = new ScheduledTaskDefinitionService(
                definitions,
                handlers,
                ids::incrementAndGet,
                CLOCK
        );
        ScheduledTaskScheduleService scheduleService = new ScheduledTaskScheduleService(
                schedules,
                definitions,
                ids::incrementAndGet,
                CLOCK,
                handlers,
                new ScheduledTaskDefaults(ScheduledTaskSchedulerType.SPRING)
        );
        RecordingSchedulerAdapter adapter = new RecordingSchedulerAdapter();
        ScheduledTaskBootstrap bootstrap = new ScheduledTaskBootstrap(
                definitionService,
                scheduleService,
                schedules,
                List.of(adapter)
        );

        bootstrap.onApplicationEvent(null);

        assertThat(definitions.findGlobalByCode("platform-cleanup")).isPresent();
        assertThat(definitions.findGlobalByCode("platform-exchange-rate-sync")).isPresent();
        assertThat(definitions.findByCode(1L, "platform-exchange-rate-sync")).isEmpty();
        assertThat(schedules.findByCode(TenantIds.DEFAULT_PLATFORM_TENANT_ID, "platform-cleanup")).isPresent();
        assertThat(schedules.findByCode(TenantIds.DEFAULT_PLATFORM_TENANT_ID, "platform-exchange-rate-sync"))
                .isPresent()
                .get()
                .extracting(ScheduledTaskSchedule::sourceAppId)
                .isEqualTo(SECONDARY_APP_ID);
        assertThat(adapter.refreshedSchedules).hasSize(2);
    }

    @Test
    void registersDefinitionWithoutCreatingDefaultScheduleWhenHandlerOptsOut() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        ScheduledTaskHandlerRegistry handlers = new ScheduledTaskHandlerRegistry(List.of(
                new DefinitionOnlyHandler("agent-schedule-handler", descriptor("agent-run", "agent-schedule-handler"))
        ));
        AtomicLong ids = new AtomicLong(1000L);
        ScheduledTaskDefinitionService definitionService = new ScheduledTaskDefinitionService(
                definitions,
                handlers,
                ids::incrementAndGet,
                CLOCK
        );
        ScheduledTaskScheduleService scheduleService = new ScheduledTaskScheduleService(
                schedules,
                definitions,
                ids::incrementAndGet,
                CLOCK,
                handlers,
                new ScheduledTaskDefaults(ScheduledTaskSchedulerType.SPRING)
        );
        ScheduledTaskBootstrap bootstrap = new ScheduledTaskBootstrap(
                definitionService,
                scheduleService,
                schedules,
                List.of(new RecordingSchedulerAdapter())
        );

        bootstrap.onApplicationEvent(null);

        assertThat(definitions.findGlobalByCode("agent-run")).isPresent();
        assertThat(schedules.findByCode(TenantIds.DEFAULT_PLATFORM_TENANT_ID, "agent-run")).isEmpty();
    }

    @Test
    void repairsMissingGlobalDefinitionBindingWhilePreservingExistingExecutionSource() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        schedules.insert(ScheduledTaskSchedule.rehydrate(
                901L,
                TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                1L,
                801L,
                "platform-exchange-rate-sync",
                "平台汇率同步",
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.CRON,
                "0 30 9 * * *",
                null,
                "Asia/Hong_Kong",
                Map.of(),
                ScheduledTaskClusterPolicy.SINGLETON,
                io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy.FIRE_ONCE,
                1,
                Duration.ofMinutes(10),
                ScheduledTaskScheduleStatus.ENABLED,
                null,
                null,
                CLOCK.instant(),
                CLOCK.instant(),
                0
        , null, io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus.NOT_SYNCED, null, null, io.saasforge.security.ExecutionScope.APP));
        ScheduledTaskHandlerRegistry handlers = new ScheduledTaskHandlerRegistry(List.of(
                new TestHandler("app-b-exchange-rate-handler",
                        descriptor("platform-exchange-rate-sync", "app-b-exchange-rate-handler"),
                        Set.of(SECONDARY_APP_ID))
        ));
        AtomicLong ids = new AtomicLong(1000L);
        ScheduledTaskDefinitionService definitionService = new ScheduledTaskDefinitionService(
                definitions,
                handlers,
                ids::incrementAndGet,
                CLOCK
        );
        ScheduledTaskScheduleService scheduleService = new ScheduledTaskScheduleService(
                schedules,
                definitions,
                ids::incrementAndGet,
                CLOCK,
                handlers,
                new ScheduledTaskDefaults(ScheduledTaskSchedulerType.SPRING)
        );
        RecordingSchedulerAdapter adapter = new RecordingSchedulerAdapter();
        ScheduledTaskBootstrap bootstrap = new ScheduledTaskBootstrap(
                definitionService,
                scheduleService,
                schedules,
                List.of(adapter)
        );

        bootstrap.onApplicationEvent(null);

        ScheduledTaskSchedule repaired = schedules.findByCode(
                TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                "platform-exchange-rate-sync"
        ).orElseThrow();
        assertThat(repaired.sourceAppId()).isEqualTo(1L);
        assertThat(repaired.definitionId()).isEqualTo(1001L);
        assertThat(schedules.page(new ScheduledTaskSchedulePageQuery(
                TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                1L,
                null,
                true,
                null,
                null,
                1,
                20
        )).items())
                .extracting(ScheduledTaskSchedule::scheduleCode)
                .containsExactly("platform-exchange-rate-sync");
        assertThat(adapter.refreshedSchedules)
                .extracting(ScheduledTaskSchedule::sourceAppId)
                .containsExactly(1L);
    }

    @Test
    void preservesPersistedAppDefinitionScopeWhenHandlerDefaultSourceDiffers() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        definitions.insert(ScheduledTaskDefinition.create(
                801L,
                1L,
                descriptor("platform-exchange-rate-sync", "app-b-exchange-rate-handler"),
                CLOCK.instant()
        ));
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        schedules.insert(ScheduledTaskSchedule.rehydrate(
                901L,
                TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                1L,
                801L,
                "platform-exchange-rate-sync",
                "平台汇率同步",
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.CRON,
                "0 30 9 * * *",
                null,
                "Asia/Hong_Kong",
                Map.of(),
                ScheduledTaskClusterPolicy.SINGLETON,
                io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy.FIRE_ONCE,
                1,
                Duration.ofMinutes(10),
                ScheduledTaskScheduleStatus.ENABLED,
                null,
                null,
                CLOCK.instant(),
                CLOCK.instant(),
                0
        , null, io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus.NOT_SYNCED, null, null, io.saasforge.security.ExecutionScope.APP));
        ScheduledTaskHandlerRegistry handlers = new ScheduledTaskHandlerRegistry(List.of(
                new TestHandler("platform-cleanup-handler", descriptor("platform-cleanup", "platform-cleanup-handler"),
                        Set.of(1L)),
                new TestHandler("app-b-exchange-rate-handler",
                        descriptor("platform-exchange-rate-sync", "app-b-exchange-rate-handler"),
                        Set.of(SECONDARY_APP_ID))
        ));
        AtomicLong ids = new AtomicLong(1000L);
        ScheduledTaskDefinitionService definitionService = new ScheduledTaskDefinitionService(
                definitions,
                handlers,
                ids::incrementAndGet,
                CLOCK
        );
        ScheduledTaskScheduleService scheduleService = new ScheduledTaskScheduleService(
                schedules,
                definitions,
                ids::incrementAndGet,
                CLOCK,
                handlers,
                new ScheduledTaskDefaults(ScheduledTaskSchedulerType.SPRING)
        );
        ScheduledTaskBootstrap bootstrap = new ScheduledTaskBootstrap(
                definitionService,
                scheduleService,
                schedules,
                List.of(new RecordingSchedulerAdapter())
        );

        bootstrap.onApplicationEvent(null);

        assertThat(schedules.page(new ScheduledTaskSchedulePageQuery(
                TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                SECONDARY_APP_ID,
                null,
                true,
                null,
                null,
                1,
                20
        )).items())
                .extracting(ScheduledTaskSchedule::scheduleCode)
                .isEmpty();
        assertThat(schedules.page(new ScheduledTaskSchedulePageQuery(
                TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                1L,
                null,
                true,
                null,
                null,
                1,
                20
        )).items())
                .extracting(ScheduledTaskSchedule::scheduleCode)
                .containsExactlyInAnyOrder("platform-cleanup", "platform-exchange-rate-sync");
    }

    private static ScheduledTaskDefinitionDescriptor descriptor(String taskCode, String handlerKey) {
        return new ScheduledTaskDefinitionDescriptor(
                taskCode,
                taskCode,
                ScheduledTaskSource.CODE_REGISTERED,
                handlerKey,
                ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.CRON,
                "0 0 1 * * *",
                null,
                "Asia/Hong_Kong",
                Map.of(),
                Map.of(),
                false
        );
    }

    private record TestHandler(
            String handlerKey,
            ScheduledTaskDefinitionDescriptor definition,
            Set<Long> defaultScheduleAppIds
    ) implements ScheduledTaskHandler {

        @Override
        public Set<ScheduledTaskExecutionMode> supportedExecutionModes() {
            return Set.of(ScheduledTaskExecutionMode.DIRECT);
        }
    }

    private record DefinitionOnlyHandler(
            String handlerKey,
            ScheduledTaskDefinitionDescriptor definition
    ) implements ScheduledTaskHandler {

        @Override
        public boolean autoCreateDefaultSchedule() {
            return false;
        }

        @Override
        public Set<ScheduledTaskExecutionMode> supportedExecutionModes() {
            return Set.of(ScheduledTaskExecutionMode.ASYNC_JOB);
        }
    }

    private static final class RecordingSchedulerAdapter implements ScheduledTaskSchedulerAdapter {

        private final List<ScheduledTaskSchedule> refreshedSchedules = new ArrayList<>();

        @Override
        public ScheduledTaskSchedulerType schedulerType() {
            return ScheduledTaskSchedulerType.SPRING;
        }

        @Override
        public void register(ScheduledTaskSchedule schedule) {
        }

        @Override
        public void unregister(Long scheduleId) {
        }

        @Override
        public void refresh(ScheduledTaskSchedule schedule) {
            refreshedSchedules.add(schedule);
        }
    }

    private static final class InMemoryDefinitionRepository implements ScheduledTaskDefinitionRepository {
        @Override
        public Optional<ScheduledTaskDefinition> findByIdForPlatformExecution(Long id) {
            return Optional.ofNullable(definitions.get(id));
        }

        @Override
        public Optional<ScheduledTaskDefinition> findGlobalById(Long id) {
            return Optional.ofNullable(definitions.get(id)).filter(d -> d.appId() == null);
        }

        @Override
        public Optional<ScheduledTaskDefinition> findGlobalByCode(String code) {
            return definitions.values().stream().filter(d -> d.appId() == null && d.taskCode().equals(code)).findFirst();
        }

        @Override
        public List<ScheduledTaskDefinition> findActiveGlobal() {
            return definitions.values().stream().filter(d -> d.appId() == null
                    && d.status() == io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionStatus.ACTIVE).toList();
        }

        @Override
        public List<ScheduledTaskDefinition> findAllByCodeForRegistration(String code) {
            return definitions.values().stream().filter(d -> d.taskCode().equals(code)).toList();
        }

        @Override
        public boolean hasSchedulesOutsideApp(Long id, Long appId) { return false; }

        @Override
        public ScheduledTaskDefinitionPage pageVisible(ScheduledTaskDefinitionPageQuery query) { return page(query); }


        private final Map<Long, ScheduledTaskDefinition> definitions = new LinkedHashMap<>();

        @Override
        public void save(ScheduledTaskDefinition definition) {
            definitions.put(definition.id(), definition);
        }

        @Override
        public void insert(ScheduledTaskDefinition definition) {
            save(definition);
        }

        @Override
        public boolean updateIfVersionMatches(ScheduledTaskDefinition definition, long expectedVersionNo) {
            ScheduledTaskDefinition existing = definitions.get(definition.id());
            if (existing == null || existing.versionNo() != expectedVersionNo) {
                return false;
            }
            save(definition);
            return true;
        }

        @Override
        public Optional<ScheduledTaskDefinition> findById(Long appId, Long definitionId) {
            return Optional.ofNullable(definitions.get(definitionId))
                    .filter(definition -> appId.equals(definition.appId()));
        }

        @Override
        public Optional<ScheduledTaskDefinition> findByCode(Long appId, String taskCode) {
            return definitions.values().stream()
                    .filter(definition -> appId.equals(definition.appId()))
                    .filter(definition -> definition.taskCode().equals(taskCode))
                    .findFirst();
        }

        @Override
        public List<ScheduledTaskDefinition> findActiveByAppId(Long appId) {
            return definitions.values().stream()
                    .filter(definition -> appId.equals(definition.appId()))
                    .sorted(Comparator.comparing(ScheduledTaskDefinition::id))
                    .toList();
        }

        @Override
        public ScheduledTaskDefinitionPage page(ScheduledTaskDefinitionPageQuery query) {
            List<ScheduledTaskDefinition> items = definitions.values().stream()
                    .filter(definition -> definition.appId().equals(query.appId()))
                    .sorted(Comparator.comparing(ScheduledTaskDefinition::id))
                    .toList();
            return new ScheduledTaskDefinitionPage(items, items.size(), query.pageNo(), query.pageSize());
        }
    }

    private static final class InMemoryScheduleRepository implements ScheduledTaskScheduleRepository {

        private final Map<Long, ScheduledTaskSchedule> schedules = new LinkedHashMap<>();

        @Override
        public void insert(ScheduledTaskSchedule schedule) {
            schedules.put(schedule.id(), schedule);
        }

        @Override
        public boolean updateIfVersionMatches(ScheduledTaskSchedule schedule, long expectedVersionNo) {
            if (!schedules.containsKey(schedule.id())) {
                return false;
            }
            schedules.put(schedule.id(), schedule);
            return true;
        }

        @Override
        public Optional<ScheduledTaskSchedule> findById(Long tenantId, Long scheduleId) {
            return Optional.ofNullable(schedules.get(scheduleId))
                    .filter(schedule -> schedule.tenantId().equals(tenantId));
        }

        @Override
        public Optional<ScheduledTaskSchedule> findById(Long scheduleId) {
            return Optional.ofNullable(schedules.get(scheduleId));
        }

        @Override
        public Optional<ScheduledTaskSchedule> findByCode(Long tenantId, String scheduleCode) {
            return schedules.values().stream()
                    .filter(schedule -> schedule.tenantId().equals(tenantId))
                    .filter(schedule -> schedule.scheduleCode().equals(scheduleCode))
                    .findFirst();
        }

        @Override
        public List<ScheduledTaskSchedule> findEnabled() {
            return new ArrayList<>(schedules.values());
        }

        @Override
        public boolean hasRunningTrigger(Long tenantId, Long scheduleId) {
            return false;
        }

        @Override
        public ScheduledTaskSchedulePage page(ScheduledTaskSchedulePageQuery query) {
            List<ScheduledTaskSchedule> items = schedules.values().stream()
                    .filter(schedule -> schedule.tenantId().equals(query.tenantId()))
                    .filter(schedule -> query.sourceAppId() == null || schedule.sourceAppId().equals(query.sourceAppId()))
                    .filter(schedule -> query.enabled() == null || schedule.enabled() == query.enabled())
                    .sorted(Comparator.comparing(ScheduledTaskSchedule::id))
                    .toList();
            return new ScheduledTaskSchedulePage(items, items.size(), query.pageNo(),
                    query.pageSize());
        }
    }
}
