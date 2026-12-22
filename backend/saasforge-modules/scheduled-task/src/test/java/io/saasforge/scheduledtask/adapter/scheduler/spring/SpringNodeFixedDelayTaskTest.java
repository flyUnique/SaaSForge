package io.saasforge.scheduledtask.adapter.scheduler.spring;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.ScheduledFuture;

import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SpringNodeFixedDelayTaskTest {

    @Test
    void delayedTaskRegistersOnceAndCancelsOnce() {
        var scheduler = mock(TaskScheduler.class);
        var future = mock(ScheduledFuture.class);
        var action = mock(Runnable.class);
        var start = Instant.parse("2026-11-29T00:00:00Z");
        var interval = Duration.ofMillis(250);
        var initialDelay = Duration.ofSeconds(3);
        when(scheduler.getClock()).thenReturn(Clock.fixed(start, ZoneOffset.UTC));
        doReturn(future).when(scheduler).scheduleWithFixedDelay(action, start.plus(initialDelay), interval);
        var task = new SpringNodeFixedDelayTask(scheduler, action, interval, initialDelay);

        task.start();
        task.start();
        task.destroy();
        task.destroy();

        verify(scheduler).scheduleWithFixedDelay(action, start.plus(initialDelay), interval);
        verify(future).cancel(false);
    }
}
