package io.saasforge.cache.core;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CacheLoadCoordinatorTest {
    @Test void sameKeySharesOneSourceWhileOtherKeysAreBounded() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), joined = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        var secondThread = new java.util.concurrent.atomic.AtomicReference<Thread>();
        try (var c = new CacheLoadCoordinator(1, Duration.ofSeconds(5)); var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> c.load("same", active -> {
                calls.incrementAndGet(); entered.countDown();
                try { release.await(3, TimeUnit.SECONDS); } catch (InterruptedException ex) { throw new RuntimeException(ex); }
                return "value";
            }));
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            var second = threads.submit(() -> { secondThread.set(Thread.currentThread()); joined.countDown(); return c.load("same", active -> { calls.incrementAndGet(); return "wrong"; }); });
            assertThat(joined.await(3, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> c.load("other", active -> "wrong")).hasMessageContaining("concurrency limit");
            // The first future is deliberately blocked until the second caller is waiting.
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2)).until(() -> secondThread.get().getState() == Thread.State.TIMED_WAITING);
            release.countDown();
            assertThat(first.get(3, TimeUnit.SECONDS)).isEqualTo("value");
            assertThat(second.get(3, TimeUnit.SECONDS)).isEqualTo("value");
            assertThat(calls.get()).isEqualTo(1);
        }
    }
    @Test void lateSourceLosesAdmissionAndKeepsItsConcurrencyPermit() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), ended = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean admitted = new java.util.concurrent.atomic.AtomicBoolean(true);
        try (var c = new CacheLoadCoordinator(1, Duration.ofMillis(100))) {
            assertThatThrownBy(() -> c.load("slow", active -> {
                entered.countDown();
                try { release.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new RuntimeException(e); }
                admitted.set(active.getAsBoolean()); ended.countDown(); return "late";
            })).hasMessageContaining("timed out");
            assertThat(entered.getCount()).isZero();
            assertThatThrownBy(() -> c.load("other", active -> "wrong")).hasMessageContaining("concurrency limit");
            release.countDown(); assertThat(ended.await(2, TimeUnit.SECONDS)).isTrue(); assertThat(admitted.get()).isFalse();
        }
    }
}
