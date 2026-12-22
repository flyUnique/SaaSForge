package io.saasforge.file.adapter.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

class BoundedStorageDnsTest {
    @Test
    void cancelledQueuedLookupsReleaseTheirSlotsWithoutRunningTheDelegate() throws Exception {
        var release = new CountDownLatch(1);
        var delegates = new AtomicInteger();
        try (var executor = Executors.newSingleThreadExecutor();
             var dns = new BoundedStorageDns(host -> {
                 delegates.incrementAndGet();
                 return List.of(InetAddress.getLoopbackAddress());
             }, Duration.ofMillis(100), executor)) {
            try {
                var blocker = executor.submit(() -> { release.await(); return null; });
                for (int i = 0; i < 8; i++) {
                    assertThatThrownBy(() -> dns.lookup("queued.invalid")).isInstanceOf(UnknownHostException.class);
                }
                assertThat(delegates).hasValue(0);
                release.countDown();
                blocker.get(1, TimeUnit.SECONDS);
                assertThat(dns.lookup("available.invalid")).containsExactly(InetAddress.getLoopbackAddress());
                assertThat(delegates).hasValue(1);
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void cancelledRunningResolversKeepTheirSlotsUntilTheDelegateReturns() throws Exception {
        var release = new CountDownLatch(1);
        var delegates = new CountDownLatch(8);
        var starts = new AtomicInteger();
        try (var dns = new BoundedStorageDns(host -> {
            starts.incrementAndGet();
            delegates.countDown();
            while (release.getCount() > 0) {
                try { release.await(); }
                catch (InterruptedException ignored) { /* DNS may ignore cancellation. */ }
            }
            return List.of(InetAddress.getLoopbackAddress());
        }, Duration.ofMillis(100))) {
            try {
                for (int i = 0; i < 8; i++) {
                    assertThatThrownBy(() -> dns.lookup("running.invalid")).isInstanceOf(UnknownHostException.class);
                }
                assertThat(delegates.await(1, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> dns.lookup("ninth.invalid")).isInstanceOf(UnknownHostException.class);
                assertThat(starts).hasValue(8);
                release.countDown();
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2)).untilAsserted(
                        () -> assertThat(dns.lookup("available.invalid")).containsExactly(InetAddress.getLoopbackAddress()));
                assertThat(starts).hasValue(9);
            } finally { release.countDown(); }
        }
    }

    @Test
    void returnsPromptlyWhenResolverIgnoresInterruptionAndRejectsAfterClose() throws Exception {
        var release = new CountDownLatch(1);
        var dns =
                new BoundedStorageDns(
                        host -> {
                            while (release.getCount() > 0) {
                                try {
                                    release.await();
                                } catch (InterruptedException ignored) {
                                }
                            }
                            return List.of(java.net.InetAddress.getLoopbackAddress());
                        },
                        Duration.ofMillis(50));
        try {
            long start = System.nanoTime();
            assertThatThrownBy(() -> dns.lookup("fixture.invalid"))
                    .isInstanceOf(UnknownHostException.class)
                    .hasMessage("storage DNS unavailable")
                    .hasNoCause();
            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isLessThan(Duration.ofSeconds(1));
            dns.close();
            assertThatThrownBy(() -> dns.lookup("fixture.invalid"))
                    .isInstanceOf(UnknownHostException.class);
        } finally {
            release.countDown();
            dns.close();
        }
    }
}
