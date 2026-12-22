package io.saasforge.messaging.adapter.runtime;

import io.saasforge.messaging.core.MessageOutboxDispatcher;
import io.saasforge.messaging.port.MessageOutboxWakeup;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public final class SpringMessageOutboxWakeup implements MessageOutboxWakeup {

    private final MessageOutboxDispatcher dispatcher;
    private final TaskScheduler taskScheduler;
    private final Clock clock;

    public SpringMessageOutboxWakeup(
            MessageOutboxDispatcher dispatcher,
            TaskScheduler taskScheduler,
            Clock clock
    ) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        this.taskScheduler = Objects.requireNonNull(taskScheduler, "taskScheduler must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public void wake(Long outboxId) {
        Long effectiveOutboxId = Objects.requireNonNull(outboxId, "outboxId must not be null");
        taskScheduler.schedule(
                () -> dispatcher.dispatchById(effectiveOutboxId, clock.instant()),
                Instant.now(clock)
        );
    }
}
