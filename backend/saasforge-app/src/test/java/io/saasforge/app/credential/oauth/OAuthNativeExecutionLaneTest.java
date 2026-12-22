package io.saasforge.app.credential.oauth;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;

class OAuthNativeExecutionLaneTest {
    @Test void unifiedRouterAdvancesNativeWorkWhileTheEntireDefaultPoolIsSaturated() throws Exception {
        var release = new CountDownLatch(1);
        var blocked = new CountDownLatch(1);
        var nativeCompleted = new CountDownLatch(1);
        var pool = new java.util.concurrent.ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,
                new java.util.concurrent.ArrayBlockingQueue<>(1),new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
        try (var lane = new OAuthNativeExecutionLane(1,1)) {
            pool.execute(() -> {
                blocked.countDown();
                try { release.await(); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            });
            assertThat(blocked.await(2,TimeUnit.SECONDS)).isTrue();
            pool.execute(() -> {});
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> pool.execute(() -> {}))
                    .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
            var router = new io.saasforge.asynctask.adapter.trigger.AsyncJobExecutionRouter(pool,() -> java.util.List.of(lane));
            assertThat(router.tryExecute(job(4L),nativeCompleted::countDown)).isTrue();
            assertThat(nativeCompleted.await(2,TimeUnit.SECONDS)).isTrue();
            assertThat(release.getCount()).isEqualTo(1);
        } finally { release.countDown(); pool.shutdownNow(); }
    }

    @Test void queuedWorkAdvancesWithoutScanningAndRejectedOrDuplicateWorkDoesNotExecute() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var completed = new CountDownLatch(1);
        try (var lane = new OAuthNativeExecutionLane(1, 1)) {
            assertThat(lane.tryExecute(job(1L), () -> {
                started.countDown();
                try { release.await(); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            })).isTrue();
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(lane.tryExecute(job(1L), () -> { throw new AssertionError("duplicate"); })).isFalse();
            assertThat(lane.tryExecute(job(2L), completed::countDown)).isTrue();
            assertThat(lane.tryExecute(job(3L), () -> { throw new AssertionError("rejected"); })).isFalse();
            assertThat(completed.getCount()).isEqualTo(1);
            release.countDown();
            assertThat(completed.await(2, TimeUnit.SECONDS)).isTrue();
        } finally { release.countDown(); }
    }
    private AsyncJob job(Long id) {
        return AsyncJob.create(new SubmitAsyncJobCommand(20L,10L,OAuthNativeJobScheduler.JOB_TYPE,OAuthNativeJobScheduler.BIZ_TYPE,
                id.toString(),Map.of("operationId",id.toString()),1,"native:"+id,AsyncJobTriggerMode.THREAD,0,null),
                id,AsyncJobRequester.system(),"trace",Instant.parse("2026-11-07T00:00:00Z"));
    }
}
