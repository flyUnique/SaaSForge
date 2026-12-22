package io.saasforge.scheduledtask.adapter.scheduler.xxl;

import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskConflictException;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XxlJobScheduleSynchronizerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-22T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void addsAndStartsEnabledXxlJobScheduleWithoutExternalJobId() {
        FakeAdminClient admin = new FakeAdminClient();
        admin.addResult = XxlJobAdminResult.success("901");
        admin.startResult = XxlJobAdminResult.succeeded();
        InMemoryScheduleRepository repository = new InMemoryScheduleRepository();
        ScheduledTaskSchedule schedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);
        repository.insert(schedule);

        ScheduledTaskSchedule synced = synchronizer(admin, repository).sync(schedule);

        assertThat(admin.added).hasSize(1);
        assertThat(admin.started).containsExactly("901");
        assertThat(admin.added.get(0).scheduleType()).isEqualTo("CRON");
        assertThat(admin.added.get(0).executorParam()).isEqualTo("{\"scheduleId\":\"101\"}");
        assertThat(synced.externalSchedulerJobId()).isEqualTo("901");
        assertThat(synced.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.SYNCED);
    }

    @Test
    void updatesAndStartsEnabledScheduleWithExistingExternalJobId() {
        FakeAdminClient admin = new FakeAdminClient();
        admin.updateResult = XxlJobAdminResult.succeeded();
        admin.startResult = XxlJobAdminResult.succeeded();
        ScheduledTaskSchedule schedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);
        schedule.markExternalSchedulerSynced("902", CLOCK.instant());

        ScheduledTaskSchedule synced = synchronizer(admin, new InMemoryScheduleRepository()).sync(schedule);

        assertThat(admin.updated).containsExactly("902");
        assertThat(admin.started).containsExactly("902");
        assertThat(synced.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.SYNCED);
    }

    @Test
    void marksFailedWhenAdminStartFailsAfterAdd() {
        FakeAdminClient admin = new FakeAdminClient();
        admin.addResult = XxlJobAdminResult.success("903");
        admin.startResult = XxlJobAdminResult.failure("start failed password=hidden");
        ScheduledTaskSchedule schedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);

        ScheduledTaskSchedule synced = synchronizer(admin, new InMemoryScheduleRepository()).sync(schedule);

        assertThat(synced.externalSchedulerJobId()).isEqualTo("903");
        assertThat(synced.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.FAILED);
        assertThat(synced.externalSchedulerError()).doesNotContain("hidden");
    }

    @Test
    void stopsScheduleWithExternalJobIdWhenAdminStopSucceeds() {
        FakeAdminClient admin = new FakeAdminClient();
        ScheduledTaskSchedule schedule = xxlSchedule(ScheduledTaskScheduleStatus.DISABLED);
        schedule.markExternalSchedulerSynced("904", CLOCK.instant());

        ScheduledTaskSchedule stopped = synchronizer(admin, new InMemoryScheduleRepository()).stop(schedule);

        assertThat(admin.stopped).containsExactly("904");
        assertThat(stopped.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.DISABLED);
        assertThat(stopped.externalSchedulerError()).isNull();
    }

    @Test
    void marksFailedWhenAdminStopFails() {
        FakeAdminClient admin = new FakeAdminClient();
        admin.stopResult = XxlJobAdminResult.failure("stop failed password=hidden");
        ScheduledTaskSchedule schedule = xxlSchedule(ScheduledTaskScheduleStatus.DISABLED);
        schedule.markExternalSchedulerSynced("905", CLOCK.instant());

        ScheduledTaskSchedule stopped = synchronizer(admin, new InMemoryScheduleRepository()).stop(schedule);

        assertThat(admin.stopped).containsExactly("905");
        assertThat(stopped.externalSchedulerJobId()).isEqualTo("905");
        assertThat(stopped.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.FAILED);
        assertThat(stopped.externalSchedulerError()).doesNotContain("hidden");
    }

    @Test
    void disablesScheduleWithoutExternalJobIdWithoutCallingAdmin() {
        FakeAdminClient admin = new FakeAdminClient();
        InMemoryScheduleRepository repository = new InMemoryScheduleRepository();
        ScheduledTaskSchedule schedule = xxlSchedule(ScheduledTaskScheduleStatus.DISABLED);

        ScheduledTaskSchedule stopped = synchronizer(admin, repository).stop(schedule);

        assertThat(admin.stopped).isEmpty();
        assertThat(stopped.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.DISABLED);
        assertThat(repository.updateAttempts).isEqualTo(1);
    }

    @Test
    void ignoresNonXxlJobSchedule() {
        FakeAdminClient admin = new FakeAdminClient();
        InMemoryScheduleRepository repository = new InMemoryScheduleRepository();
        ScheduledTaskSchedule schedule = schedule(ScheduledTaskSchedulerType.SPRING, ScheduledTaskScheduleStatus.ENABLED);

        ScheduledTaskSchedule synced = synchronizer(admin, repository).sync(schedule);

        assertThat(synced).isSameAs(schedule);
        assertThat(admin.added).isEmpty();
        assertThat(admin.updated).isEmpty();
        assertThat(admin.started).isEmpty();
        assertThat(admin.stopped).isEmpty();
        assertThat(repository.updateAttempts).isZero();
    }

    @Test
    void refreshStopsExistingExternalJobWhenScheduleMovesAwayFromXxlJob() {
        FakeAdminClient admin = new FakeAdminClient();
        InMemoryScheduleRepository repository = new InMemoryScheduleRepository();
        ScheduledTaskSchedule schedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);
        schedule.markExternalSchedulerSynced("913", CLOCK.instant());
        schedule.updateDetails(
                schedule.scheduleName(),
                ScheduledTaskSchedulerType.SPRING,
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
                CLOCK.instant()
        );
        repository.insert(schedule);
        XxlJobScheduledTaskSchedulerAdapter adapter = new XxlJobScheduledTaskSchedulerAdapter(
                synchronizer(admin, repository)
        );

        adapter.refresh(schedule);

        assertThat(admin.stopped).containsExactly("913");
        assertThat(schedule.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.DISABLED);
        assertThat(repository.updateAttempts).isEqualTo(1);
    }

    @Test
    void stopsStaleAddedJobWhenCurrentScheduleIsDisabledAfterPersistConflict() {
        FakeAdminClient admin = new FakeAdminClient();
        admin.addResult = XxlJobAdminResult.success("906");
        InMemoryScheduleRepository repository = new InMemoryScheduleRepository();
        ScheduledTaskSchedule staleSchedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);
        ScheduledTaskSchedule newerSchedule = xxlSchedule(ScheduledTaskScheduleStatus.DISABLED);
        newerSchedule.markExternalSchedulerSynced("907", CLOCK.instant());
        repository.insert(newerSchedule);

        assertThatThrownBy(() -> synchronizer(admin, repository).sync(staleSchedule))
                .isInstanceOf(ScheduledTaskConflictException.class)
                .satisfies(ex -> assertThat(((ScheduledTaskConflictException) ex).errorCode())
                        .isEqualTo("SCHEDULED_TASK_SCHEDULE_CONFLICT"));

        assertThat(admin.started).containsExactly("906");
        assertThat(admin.stopped).containsExactly("906");
        assertThat(repository.findById(101L)).containsSame(newerSchedule);
        assertThat(newerSchedule.externalSchedulerJobId()).isEqualTo("907");
    }

    @Test
    void stopsStaleExistingJobWhenCurrentScheduleIsDisabledAfterPersistConflict() {
        FakeAdminClient admin = new FakeAdminClient();
        InMemoryScheduleRepository repository = new InMemoryScheduleRepository();
        ScheduledTaskSchedule staleSchedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);
        staleSchedule.markExternalSchedulerSynced("908", CLOCK.instant());
        ScheduledTaskSchedule newerSchedule = xxlSchedule(ScheduledTaskScheduleStatus.DISABLED);
        newerSchedule.markExternalSchedulerSynced("908", CLOCK.instant());
        newerSchedule.disable(CLOCK.instant());
        repository.insert(newerSchedule);

        assertThatThrownBy(() -> synchronizer(admin, repository).sync(staleSchedule))
                .isInstanceOf(ScheduledTaskConflictException.class);

        assertThat(admin.updated).containsExactly("908");
        assertThat(admin.started).containsExactly("908");
        assertThat(admin.stopped).containsExactly("908");
    }

    @Test
    void stopsStaleJobAndSynchronizesCurrentScheduleAfterPersistConflict() {
        FakeAdminClient admin = new FakeAdminClient();
        InMemoryScheduleRepository repository = new InMemoryScheduleRepository();
        ScheduledTaskSchedule staleSchedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);
        staleSchedule.markExternalSchedulerSynced("909", CLOCK.instant());
        ScheduledTaskSchedule newerSchedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);
        newerSchedule.markExternalSchedulerSynced("910", CLOCK.instant());
        newerSchedule.touch(CLOCK.instant());
        repository.insert(newerSchedule);

        assertThatThrownBy(() -> synchronizer(admin, repository).sync(staleSchedule))
                .isInstanceOf(ScheduledTaskConflictException.class);

        assertThat(admin.updated).containsExactly("909", "910");
        assertThat(admin.started).containsExactly("909", "910");
        assertThat(admin.stopped).containsExactly("909");
    }

    @Test
    void recordsCleanupFailureOnCurrentScheduleWhenStaleJobStopFailsAfterPersistConflict() {
        FakeAdminClient admin = new FakeAdminClient();
        admin.stopResult = XxlJobAdminResult.failure("stop failed password=hidden");
        InMemoryScheduleRepository repository = new InMemoryScheduleRepository();
        ScheduledTaskSchedule staleSchedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);
        staleSchedule.markExternalSchedulerSynced("911", CLOCK.instant());
        ScheduledTaskSchedule newerSchedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);
        newerSchedule.markExternalSchedulerSynced("912", CLOCK.instant());
        newerSchedule.touch(CLOCK.instant());
        repository.insert(newerSchedule);

        assertThatThrownBy(() -> synchronizer(admin, repository).sync(staleSchedule))
                .isInstanceOf(ScheduledTaskConflictException.class)
                .satisfies(ex -> assertThat(((ScheduledTaskConflictException) ex).errorCode())
                        .isEqualTo("SCHEDULED_TASK_SCHEDULE_CONFLICT"));

        assertThat(admin.stopped).containsExactly("911");
        assertThat(admin.updated).containsExactly("911");
        assertThat(admin.started).containsExactly("911");
        assertThat(newerSchedule.externalSchedulerJobId()).isEqualTo("912");
        assertThat(newerSchedule.externalSchedulerSyncStatus()).isEqualTo(ScheduledTaskExternalSyncStatus.FAILED);
        assertThat(newerSchedule.externalSchedulerError()).isEqualTo("external scheduler sync failed");
    }

    @Test
    void unregisterStopsKnownXxlJobSchedule() {
        FakeAdminClient admin = new FakeAdminClient();
        ScheduledTaskSchedule schedule = xxlSchedule(ScheduledTaskScheduleStatus.ENABLED);
        schedule.markExternalSchedulerSynced("908", CLOCK.instant());
        XxlJobScheduledTaskSchedulerAdapter adapter = new XxlJobScheduledTaskSchedulerAdapter(
                synchronizer(admin, new InMemoryScheduleRepository())
        );

        adapter.register(schedule);
        adapter.unregister(schedule.id());

        assertThat(adapter.schedulerType()).isEqualTo(ScheduledTaskSchedulerType.XXL_JOB);
        assertThat(admin.stopped).containsExactly("908");
    }

    private static XxlJobScheduleSynchronizer synchronizer(
            XxlJobAdminClient admin,
            ScheduledTaskScheduleRepository repository
    ) {
        ScheduledTaskXxlJobProperties properties = new ScheduledTaskXxlJobProperties();
        properties.getAdmin().setJobGroupId(7);
        return new XxlJobScheduleSynchronizer(admin, repository, properties, CLOCK);
    }

    private static ScheduledTaskSchedule xxlSchedule(ScheduledTaskScheduleStatus status) {
        return schedule(ScheduledTaskSchedulerType.XXL_JOB, status);
    }

    private static ScheduledTaskSchedule schedule(
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskScheduleStatus status
    ) {
        Instant now = CLOCK.instant();
        return ScheduledTaskSchedule.rehydrate(
                101L,
                2L,
                1L,
                201L,
                "daily-cleanup",
                "Daily cleanup",
                schedulerType,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.CRON,
                "0 0 * * * ?",
                null,
                "UTC",
                Map.of(),
                ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.ALLOW,
                ScheduledTaskMisfirePolicy.SKIP,
                3,
                Duration.ofMinutes(1),
                status,
                null,
                null,
                now,
                now,
                0
        , null, io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus.NOT_SYNCED, null, null, io.saasforge.security.ExecutionScope.APP);
    }

    private static final class FakeAdminClient implements XxlJobAdminClient {

        private final List<XxlJobAdminJob> added = new ArrayList<>();
        private final List<String> updated = new ArrayList<>();
        private final List<String> started = new ArrayList<>();
        private final List<String> stopped = new ArrayList<>();
        private XxlJobAdminResult addResult = XxlJobAdminResult.succeeded();
        private XxlJobAdminResult updateResult = XxlJobAdminResult.succeeded();
        private XxlJobAdminResult startResult = XxlJobAdminResult.succeeded();
        private XxlJobAdminResult stopResult = XxlJobAdminResult.succeeded();

        @Override
        public XxlJobAdminResult add(XxlJobAdminJob job) {
            added.add(job);
            return addResult;
        }

        @Override
        public XxlJobAdminResult update(String jobId, XxlJobAdminJob job) {
            updated.add(jobId);
            return updateResult;
        }

        @Override
        public XxlJobAdminResult start(String jobId) {
            started.add(jobId);
            return startResult;
        }

        @Override
        public XxlJobAdminResult stop(String jobId) {
            stopped.add(jobId);
            return stopResult;
        }

        @Override
        public XxlJobAdminResult remove(String jobId) {
            return XxlJobAdminResult.succeeded();
        }
    }

    private static final class InMemoryScheduleRepository implements ScheduledTaskScheduleRepository {

        private final Map<Long, ScheduledTaskSchedule> schedules = new LinkedHashMap<>();
        private final Map<Long, Long> versionNumbers = new LinkedHashMap<>();
        private int updateAttempts;

        @Override
        public void insert(ScheduledTaskSchedule schedule) {
            schedules.put(schedule.id(), schedule);
            versionNumbers.put(schedule.id(), schedule.versionNo());
        }

        @Override
        public boolean updateIfVersionMatches(ScheduledTaskSchedule schedule, long expectedVersionNo) {
            updateAttempts++;
            Long currentVersionNo = versionNumbers.get(schedule.id());
            if (currentVersionNo != null && currentVersionNo != expectedVersionNo) {
                return false;
            }
            schedules.put(schedule.id(), schedule);
            versionNumbers.put(schedule.id(), schedule.versionNo());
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
            return schedules.values().stream().filter(ScheduledTaskSchedule::enabled).toList();
        }

        @Override
        public boolean hasRunningTrigger(Long tenantId, Long scheduleId) {
            return false;
        }

        @Override
        public ScheduledTaskSchedulePage page(ScheduledTaskSchedulePageQuery query) {
            return new ScheduledTaskSchedulePage(new ArrayList<>(schedules.values()), schedules.size(), 1, schedules.size());
        }
    }
}
