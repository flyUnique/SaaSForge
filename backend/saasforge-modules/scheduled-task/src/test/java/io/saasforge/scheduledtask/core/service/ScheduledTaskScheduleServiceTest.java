package io.saasforge.scheduledtask.core.service;

import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.security.TenantIds;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScheduledTaskScheduleServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-22T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void createsScheduleWithRequestedSchedulerType() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        definitions.insert(definition());
        ScheduledTaskScheduleService service = service(schedules, definitions);

        ScheduledTaskSchedule schedule = service.createSchedule(new CreateScheduledTaskScheduleCommand(
                2L,
                1L,
                201L,
                "cleanup-elastic",
                "Cleanup Elastic",
                ScheduledTaskSchedulerType.ELASTIC_JOB,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_RATE,
                null,
                Duration.ofMinutes(30),
                "UTC",
                Map.of(),
                ScheduledTaskClusterPolicy.BROADCAST,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3,
                Duration.ofMinutes(10)
        , io.saasforge.security.ExecutionScope.APP));

        assertThat(schedule.schedulerType()).isEqualTo(ScheduledTaskSchedulerType.ELASTIC_JOB);
        assertThat(schedule.scheduleType()).isEqualTo(ScheduledTaskScheduleType.FIXED_RATE);
        assertThat(schedule.clusterPolicy()).isEqualTo(ScheduledTaskClusterPolicy.BROADCAST);
    }

    @Test
    void usesConfiguredDefaultSchedulerTypeWhenCommandOmitsSchedulerType() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        definitions.insert(definition());
        ScheduledTaskScheduleService service = service(
                schedules,
                definitions,
                new ScheduledTaskDefaults(ScheduledTaskSchedulerType.SPRING)
        );

        ScheduledTaskSchedule schedule = service.createSchedule(new CreateScheduledTaskScheduleCommand(
                2L,
                1L,
                201L,
                "cleanup-default",
                "Cleanup Default",
                null,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_RATE,
                null,
                Duration.ofMinutes(30),
                "UTC",
                Map.of(),
                ScheduledTaskClusterPolicy.BROADCAST,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3,
                Duration.ofMinutes(10)
        , io.saasforge.security.ExecutionScope.APP));

        assertThat(schedule.schedulerType()).isEqualTo(ScheduledTaskSchedulerType.SPRING);
    }

    @Test
    void preservesExistingSchedulerTypeWhenUpdateOmitsSchedulerType() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        definitions.insert(definition());
        ScheduledTaskScheduleService service = service(schedules, definitions);
        ScheduledTaskSchedule created = service.createSchedule(new CreateScheduledTaskScheduleCommand(
                2L,
                1L,
                201L,
                "cleanup-spring",
                "Cleanup Spring",
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_RATE,
                null,
                Duration.ofMinutes(30),
                "UTC",
                Map.of(),
                ScheduledTaskClusterPolicy.BROADCAST,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3,
                Duration.ofMinutes(10)
        , io.saasforge.security.ExecutionScope.APP));

        ScheduledTaskSchedule updated = service.updateSchedule(new UpdateScheduledTaskScheduleCommand(
                2L,
                created.id(),
                "Cleanup Spring Renamed",
                null,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_RATE,
                null,
                Duration.ofMinutes(45),
                "UTC",
                Map.of(),
                ScheduledTaskClusterPolicy.BROADCAST,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3,
                Duration.ofMinutes(10)
        ));

        assertThat(updated.schedulerType()).isEqualTo(ScheduledTaskSchedulerType.SPRING);
        assertThat(updated.fixedDelay()).isEqualTo(Duration.ofMinutes(45));
    }

    @Test
    void ensuresDefaultEnabledScheduleFromCodeRegisteredDefinition() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        ScheduledTaskDefinition definition = definition();
        definitions.insert(definition);
        ScheduledTaskScheduleService service = service(schedules, definitions);

        Optional<ScheduledTaskSchedule> created = service.ensureDefaultEnabledSchedule(2L, definition);

        assertThat(created).isPresent();
        ScheduledTaskSchedule schedule = created.orElseThrow();
        assertThat(schedule.scheduleCode()).isEqualTo("cleanup");
        assertThat(schedule.scheduleName()).isEqualTo("Cleanup");
        assertThat(schedule.schedulerType()).isEqualTo(ScheduledTaskSchedulerType.SPRING);
        assertThat(schedule.clusterPolicy()).isEqualTo(ScheduledTaskClusterPolicy.SINGLETON);
        assertThat(schedule.executionMode()).isEqualTo(ScheduledTaskExecutionMode.ASYNC_JOB);
        assertThat(schedule.status()).isEqualTo(ScheduledTaskScheduleStatus.ENABLED);
        assertThat(schedule.payload()).containsEntry("retentionDays", 30);
        assertThat(schedule.misfirePolicy()).isEqualTo(ScheduledTaskMisfirePolicy.FIRE_ONCE);
        assertThat(service.ensureDefaultEnabledSchedule(2L, definition)).isEmpty();
    }

    @Test
    void usesHandlerSpecificAttemptsTimeoutAndMisfirePolicyForDefaultSchedule() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        ScheduledTaskDefinition definition = definition();
        definitions.insert(definition);
        ScheduledTaskHandler handler = new ScheduledTaskHandler() {
            @Override
            public String handlerKey() {
                return "cleanup-handler";
            }

            @Override
            public ScheduledTaskDefinitionDescriptor definition() {
                return descriptor();
            }

            @Override
            public Set<ScheduledTaskExecutionMode> supportedExecutionModes() {
                return Set.of(ScheduledTaskExecutionMode.ASYNC_JOB);
            }

            @Override
            public int defaultMaxAttempts() {
                return 5;
            }

            @Override
            public Duration defaultTimeout() {
                return Duration.ofMinutes(30);
            }

            @Override
            public ScheduledTaskMisfirePolicy defaultMisfirePolicy() {
                return ScheduledTaskMisfirePolicy.SKIP;
            }
        };
        ScheduledTaskScheduleService service = new ScheduledTaskScheduleService(
                schedules,
                definitions,
                new AtomicLong(100)::incrementAndGet,
                CLOCK,
                new ScheduledTaskHandlerRegistry(List.of(handler))
        );

        ScheduledTaskSchedule schedule = service.ensureDefaultEnabledSchedule(2L, definition).orElseThrow();

        assertThat(schedule.maxAttempts()).isEqualTo(5);
        assertThat(schedule.timeout()).isEqualTo(Duration.ofMinutes(30));
        assertThat(schedule.misfirePolicy()).isEqualTo(ScheduledTaskMisfirePolicy.SKIP);

        service.updateSchedule(new UpdateScheduledTaskScheduleCommand(
                2L, schedule.id(), "Custom cleanup", ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB, ScheduledTaskScheduleType.FIXED_DELAY,
                null, Duration.ofMinutes(45), "UTC", Map.of(), ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING, ScheduledTaskMisfirePolicy.FIRE_ONCE,
                5, Duration.ofMinutes(30)));
        assertThat(service.ensureDefaultEnabledSchedule(2L, definition)).isEmpty();
        ScheduledTaskSchedule custom = schedules.findById(2L, schedule.id()).orElseThrow();
        assertThat(custom.misfirePolicy()).isEqualTo(ScheduledTaskMisfirePolicy.FIRE_ONCE);
        assertThat(custom.fixedDelay()).isEqualTo(Duration.ofMinutes(45));

        ScheduledTaskDefinition replacement = ScheduledTaskDefinition.create(202L, 1L, descriptor(), CLOCK.instant());
        definitions.insert(replacement);
        ScheduledTaskSchedule rebound = service.ensureDefaultEnabledSchedule(2L, replacement).orElseThrow();
        assertThat(rebound.misfirePolicy()).isEqualTo(ScheduledTaskMisfirePolicy.SKIP);
        assertThat(rebound.definitionId()).isEqualTo(replacement.id());
    }

    @Test
    void rejectsTenantScheduleForSystemOnlyDefinition() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        ScheduledTaskDefinition definition = ScheduledTaskDefinition.create(
                201L,
                1L,
                descriptor(false),
                CLOCK.instant()
        );
        definitions.insert(definition);
        ScheduledTaskScheduleService service = service(schedules, definitions);

        assertThatThrownBy(() -> service.createSchedule(new CreateScheduledTaskScheduleCommand(
                2L,
                1L,
                201L,
                "cleanup",
                "Cleanup",
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                Duration.ofMinutes(30),
                "UTC",
                Map.of(),
                ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3,
                Duration.ofMinutes(10)
        , io.saasforge.security.ExecutionScope.APP)))
                .isInstanceOf(ScheduledTaskConflictException.class)
                .satisfies(error -> assertThat(((ScheduledTaskConflictException) error).errorCode())
                        .isEqualTo("SCHEDULED_TASK_TENANT_SCHEDULE_NOT_ALLOWED"));
        assertThat(schedules.findByCode(2L, "cleanup")).isEmpty();
    }

    @Test
    void allowsDefaultPlatformScheduleForSystemOnlyDefinition() {
        InMemoryDefinitionRepository definitions = new InMemoryDefinitionRepository();
        InMemoryScheduleRepository schedules = new InMemoryScheduleRepository();
        ScheduledTaskDefinition definition = ScheduledTaskDefinition.create(
                201L,
                1L,
                descriptor(false),
                CLOCK.instant()
        );
        definitions.insert(definition);
        ScheduledTaskScheduleService service = service(schedules, definitions);

        Optional<ScheduledTaskSchedule> created = service.ensureDefaultEnabledSchedule(
                TenantIds.DEFAULT_PLATFORM_TENANT_ID,
                definition
        );

        assertThat(created).isPresent();
        assertThat(created.orElseThrow().tenantId()).isEqualTo(TenantIds.DEFAULT_PLATFORM_TENANT_ID);
    }

    private static ScheduledTaskScheduleService service(
            InMemoryScheduleRepository schedules,
            InMemoryDefinitionRepository definitions
    ) {
        return new ScheduledTaskScheduleService(schedules, definitions, new AtomicLong(100)::incrementAndGet, CLOCK);
    }

    private static ScheduledTaskScheduleService service(
            InMemoryScheduleRepository schedules,
            InMemoryDefinitionRepository definitions,
            ScheduledTaskDefaults defaults
    ) {
        return new ScheduledTaskScheduleService(
                schedules,
                definitions,
                new AtomicLong(100)::incrementAndGet,
                CLOCK,
                null,
                defaults);
    }

    private static ScheduledTaskDefinition definition() {
        return ScheduledTaskDefinition.create(201L, 1L, descriptor(), CLOCK.instant());
    }

    private static ScheduledTaskDefinitionDescriptor descriptor() {
        return descriptor(true);
    }

    private static ScheduledTaskDefinitionDescriptor descriptor(boolean allowTenantSchedule) {
        return new ScheduledTaskDefinitionDescriptor(
                "cleanup",
                "Cleanup",
                ScheduledTaskSource.CODE_REGISTERED,
                "cleanup-handler",
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                Duration.ofHours(1),
                "UTC",
                Map.of(),
                Map.of("retentionDays", 30),
                allowTenantSchedule
        );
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
            ScheduledTaskDefinition current = definitions.get(definition.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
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
            return new ScheduledTaskDefinitionPage(new ArrayList<>(definitions.values()), definitions.size(), 1, definitions.size());
        }
    }

    private static final class InMemoryScheduleRepository implements ScheduledTaskScheduleRepository {

        private final Map<Long, ScheduledTaskSchedule> schedules = new LinkedHashMap<>();

        @Override
        public void insert(ScheduledTaskSchedule schedule) {
            schedules.put(schedule.id(), copy(schedule));
        }

        @Override
        public boolean updateIfVersionMatches(ScheduledTaskSchedule schedule, long expectedVersionNo) {
            ScheduledTaskSchedule current = schedules.get(schedule.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                return false;
            }
            schedules.put(schedule.id(), copy(schedule));
            return true;
        }

        @Override
        public Optional<ScheduledTaskSchedule> findById(Long tenantId, Long scheduleId) {
            return Optional.ofNullable(schedules.get(scheduleId))
                    .filter(schedule -> schedule.tenantId().equals(tenantId))
                    .map(this::copy);
        }

        @Override
        public Optional<ScheduledTaskSchedule> findById(Long scheduleId) {
            return Optional.ofNullable(schedules.get(scheduleId)).map(this::copy);
        }

        @Override
        public Optional<ScheduledTaskSchedule> findByCode(Long tenantId, String scheduleCode) {
            return schedules.values().stream()
                    .filter(schedule -> schedule.tenantId().equals(tenantId))
                    .filter(schedule -> schedule.scheduleCode().equals(scheduleCode))
                    .findFirst()
                    .map(this::copy);
        }

        @Override
        public List<ScheduledTaskSchedule> findEnabled() {
            return schedules.values().stream()
                    .filter(ScheduledTaskSchedule::enabled)
                    .map(this::copy)
                    .toList();
        }

        @Override
        public boolean hasRunningTrigger(Long tenantId, Long scheduleId) {
            return false;
        }

        @Override
        public ScheduledTaskSchedulePage page(ScheduledTaskSchedulePageQuery query) {
            return new ScheduledTaskSchedulePage(new ArrayList<>(schedules.values()), schedules.size(), 1, schedules.size());
        }

        private ScheduledTaskSchedule copy(ScheduledTaskSchedule schedule) {
            return ScheduledTaskSchedule.rehydrate(
                    schedule.id(),
                    schedule.tenantId(),
                    schedule.sourceAppId(),
                    schedule.definitionId(),
                    schedule.scheduleCode(),
                    schedule.scheduleName(),
                    schedule.schedulerType(),
                    schedule.executionMode(),
                    schedule.scheduleType(),
                    schedule.cronExpression(),
                    schedule.fixedDelay(),
                    schedule.timezone(),
                    schedule.payload(),
                    schedule.clusterPolicy(),
                    schedule.concurrencyPolicy(),
                    schedule.misfirePolicy(),
                    schedule.maxAttempts(),
                    schedule.timeout(),
                    schedule.status(),
                    schedule.nextTriggerAt(),
                    schedule.lastTriggerAt(),
                    schedule.createdAt(),
                    schedule.updatedAt(),
                    schedule.versionNo(),
                    schedule.externalSchedulerJobId(),
                    schedule.externalSchedulerSyncStatus(),
                    schedule.externalSchedulerSyncedAt(),
                    schedule.externalSchedulerError()
            , io.saasforge.security.ExecutionScope.APP);
        }
    }
}
