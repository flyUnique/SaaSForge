package io.saasforge.cache.core;

import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class CacheInvalidationRetryTest {
    @Test void transientFailureRetriesAndExhaustionIsBounded() {
        var calls = new AtomicInteger();
        try (var retry = new CacheInvalidationRetry(2, 3, Duration.ofMillis(10))) {
            retry.execute(() -> { if (calls.incrementAndGet() < 2) throw new IllegalStateException("offline"); });
            await().atMost(Duration.ofSeconds(2)).until(() -> retry.pending() == 0);
            assertThat(calls).hasValue(2);
            calls.set(0);
            retry.execute(() -> { calls.incrementAndGet(); throw new IllegalStateException("offline"); });
            await().atMost(Duration.ofSeconds(2)).until(() -> retry.pending() == 0);
            assertThat(calls).hasValue(3);
            assertThat(retry.exhausted()).isEqualTo(1);
        }
    }
}
