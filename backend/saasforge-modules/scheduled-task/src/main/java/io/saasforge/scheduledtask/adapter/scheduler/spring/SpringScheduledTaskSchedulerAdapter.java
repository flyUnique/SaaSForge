package io.saasforge.scheduledtask.adapter.scheduler.spring;

import io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskConflictException;
import io.saasforge.scheduledtask.core.service.ScheduledTaskRequester;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.core.service.TriggerScheduledTaskCommand;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskSchedulerAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.scheduling.support.CronTrigger;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class SpringScheduledTaskSchedulerAdapter implements ScheduledTaskSchedulerAdapter {

    private static final Logger log = LoggerFactory.getLogger(SpringScheduledTaskSchedulerAdapter.class);

    private final TaskScheduler scheduler;
    private final ScheduledTaskTriggerOrchestrator orchestrator;
    private final ScheduledTaskScheduleRepository schedules;
    private final ScheduledTaskNodeIdentity nodeIdentity;
    private final Clock clock;
    private final ConcurrentMap<Long, Registration> registrations = new ConcurrentHashMap<>();

    public SpringScheduledTaskSchedulerAdapter(
            TaskScheduler scheduler,
            ScheduledTaskTriggerOrchestrator orchestrator,
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskNodeIdentity nodeIdentity,
            Clock clock
    ) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.orchestrator = Objects.requireNonNull(orchestrator, "orchestrator must not be null");
        this.schedules = Objects.requireNonNull(schedules, "schedules must not be null");
        this.nodeIdentity = Objects.requireNonNull(nodeIdentity, "nodeIdentity must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public ScheduledTaskSchedulerType schedulerType() {
        return ScheduledTaskSchedulerType.SPRING;
    }

    @Override
    public void register(ScheduledTaskSchedule schedule) {
        Objects.requireNonNull(schedule, "schedule must not be null");
        if (schedule.schedulerType() != ScheduledTaskSchedulerType.SPRING
                || schedule.status() != ScheduledTaskScheduleStatus.ENABLED) {
            return;
        }
        ScheduledFuture<?> future = switch (schedule.scheduleType()) {
            case CRON -> scheduler.schedule(
                    callback(schedule),
                    new CronTrigger(schedule.cronExpression(), ZoneId.of(schedule.timezone()))
            );
            case FIXED_RATE -> scheduler.scheduleAtFixedRate(callback(schedule), schedule.fixedDelay());
            case FIXED_DELAY -> scheduler.scheduleWithFixedDelay(callback(schedule), schedule.fixedDelay());
        };
        updateNextTrigger(schedule, nextTriggerAt(schedule, clock.instant()));
        registrations.put(schedule.id(), new Registration(future, ScheduleFingerprint.from(schedule)));
    }

    @Override
    public void unregister(Long scheduleId) {
        Registration registration = registrations.remove(Objects.requireNonNull(scheduleId, "scheduleId must not be null"));
        if (registration != null && registration.future() != null) {
            registration.future().cancel(false);
        }
    }

    @Override
    public void refresh(ScheduledTaskSchedule schedule) {
        unregister(schedule.id());
        if (schedule.status() == ScheduledTaskScheduleStatus.ENABLED) {
            register(schedule);
        }
    }

    public void reconcile(List<ScheduledTaskSchedule> enabledSchedules) {
        Map<Long, ScheduledTaskSchedule> springSchedules = Objects.requireNonNull(
                        enabledSchedules,
                        "enabledSchedules must not be null"
                )
                .stream()
                .filter(schedule -> schedule.schedulerType() == ScheduledTaskSchedulerType.SPRING)
                .filter(schedule -> schedule.status() == ScheduledTaskScheduleStatus.ENABLED)
                .collect(Collectors.toMap(ScheduledTaskSchedule::id, Function.identity()));
        for (Long registeredScheduleId : List.copyOf(registrations.keySet())) {
            if (!springSchedules.containsKey(registeredScheduleId)) {
                unregister(registeredScheduleId);
            }
        }
        for (ScheduledTaskSchedule schedule : springSchedules.values()) {
            Registration registration = registrations.get(schedule.id());
            if (registration == null || !registration.fingerprint().matches(schedule)) {
                refresh(schedule);
            }
        }
    }

    private Runnable callback(ScheduledTaskSchedule schedule) {
        return () -> {
            ScheduledTaskSchedule current = schedules.findById(schedule.tenantId(), schedule.id())
                    .filter(ScheduledTaskSchedule::enabled)
                    .filter(candidate -> candidate.schedulerType() == ScheduledTaskSchedulerType.SPRING)
                    .orElse(null);
            if (current == null) {
                unregister(schedule.id());
                return;
            }
            Instant fireAt = scheduledFireAt(current, clock.instant());
            String fireInstanceKey = current.clusterPolicy() == ScheduledTaskClusterPolicy.BROADCAST
                    ? nodeIdentity.nodeId()
                    : ScheduledTaskClusterPolicy.SINGLETON.name();
            try {
                orchestrator.trigger(new TriggerScheduledTaskCommand(current.tenantId(),
                current.sourceAppId(),
                current.id(),
                ScheduledTaskSchedulerType.SPRING,
                current.triggerType(),
                fireAt,
                nextTriggerAt(current, fireAt),
                nodeIdentity.nodeId(),
                fireInstanceKey,
                ScheduledTaskRequester.system(),
                current.executionScope()));
            } catch (ScheduledTaskConflictException ex) {
                log.info(
                        "springScheduledTaskSkipped tenantId={} sourceAppId={} scheduleId={} triggerType={} scheduledFireAt={} errorCode={}",
                        current.tenantId(),
                        current.sourceAppId(),
                        current.id(),
                        current.triggerType(),
                        fireAt,
                        ex.errorCode()
                );
            }
        };
    }

    private void updateNextTrigger(ScheduledTaskSchedule schedule, Instant nextTriggerAt) {
        long expectedVersionNo = schedule.versionNo();
        schedule.markNextTriggerAt(nextTriggerAt, clock.instant());
        schedules.updateIfVersionMatches(schedule, expectedVersionNo);
    }

    private static Instant scheduledFireAt(ScheduledTaskSchedule schedule, Instant now) {
        if (schedule.scheduleType() == ScheduledTaskScheduleType.CRON) {
            return now.truncatedTo(ChronoUnit.SECONDS);
        }
        Duration fixedDelay = schedule.fixedDelay();
        if (fixedDelay == null || fixedDelay.isZero() || fixedDelay.isNegative()) {
            return now;
        }
        long intervalSeconds = Math.max(1, fixedDelay.toSeconds());
        long elapsedSeconds = Math.max(0, Duration.between(schedule.createdAt(), now).toSeconds());
        long slotSeconds = elapsedSeconds / intervalSeconds * intervalSeconds;
        return schedule.createdAt().plusSeconds(slotSeconds);
    }

    private static Instant nextTriggerAt(ScheduledTaskSchedule schedule, Instant from) {
        if (schedule.scheduleType() == ScheduledTaskScheduleType.CRON) {
            ZonedDateTime next = CronExpression.parse(schedule.cronExpression())
                    .next(ZonedDateTime.ofInstant(from, ZoneId.of(schedule.timezone())));
            return next == null ? null : next.toInstant();
        }
        return from.plus(schedule.fixedDelay());
    }

    private record Registration(ScheduledFuture<?> future, ScheduleFingerprint fingerprint) {
    }

    private record ScheduleFingerprint(
            ScheduledTaskScheduleStatus status,
            ScheduledTaskScheduleType scheduleType,
            String cronExpression,
            Duration fixedDelay,
            String timezone,
            ScheduledTaskClusterPolicy clusterPolicy
    ) {

        private static ScheduleFingerprint from(ScheduledTaskSchedule schedule) {
            return new ScheduleFingerprint(
                    schedule.status(),
                    schedule.scheduleType(),
                    schedule.cronExpression(),
                    schedule.fixedDelay(),
                    schedule.timezone(),
                    schedule.clusterPolicy()
            );
        }

        private boolean matches(ScheduledTaskSchedule schedule) {
            return equals(from(schedule));
        }
    }
}
