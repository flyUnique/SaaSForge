package io.saasforge.bi.adapter.cache.caffeine;

import com.github.benmanes.caffeine.cache.Ticker;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiCacheLookupResult;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiQueryCacheKey;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CaffeineBiQueryCacheTest {

    private static final Instant NOW = Instant.parse("2026-08-13T00:00:00Z");
    private static final BiQueryCacheKey KEY = key(100L, "a", 60);
    private static final BiQueryCacheKey OTHER_KEY = key(101L, "b", 60);

    @Test
    void concurrentSameKeyLoadsOnceAndSharesTheResult() throws Exception {
        CaffeineBiQueryCache cache = new CaffeineBiQueryCache(
                1024 * 1024, 1024 * 1024, 50_000, new MutableTicker());
        AtomicInteger loadCount = new AtomicInteger();
        CountDownLatch enteredLoader = new CountDownLatch(1);
        CountDownLatch releaseLoader = new CountDownLatch(1);
        Supplier<BiDatasetQueryResult> loader = () -> {
            loadCount.incrementAndGet();
            enteredLoader.countDown();
            await(releaseLoader);
            return result("HK");
        };

        List<Future<BiCacheLookupResult>> futures = invokeConcurrently(
                20, () -> cache.getOrLoad(KEY, false, loader));
        assertThat(enteredLoader.await(5, TimeUnit.SECONDS)).isTrue();
        releaseLoader.countDown();
        List<BiCacheLookupResult> results = collect(futures);

        assertThat(results).hasSize(20);
        assertThat(results).allSatisfy(value -> {
            assertThat(value.result().rows()).hasSize(1);
            assertThat(value.result().rows().getFirst().values()
                    .get("region").value()).isEqualTo("HK");
        });
        assertThat(loadCount).hasValue(1);
        assertThat(cache.get(KEY)).containsSame(results.getFirst().result());
    }

    @Test
    void forceRefreshReplacesStoredValueButStillSingleFlightsReplacement() throws Exception {
        CaffeineBiQueryCache cache = new CaffeineBiQueryCache(
                1024 * 1024, 1024 * 1024, 50_000, new MutableTicker());
        AtomicInteger loadCount = new AtomicInteger();
        assertThat(cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return result("HK");
        }).result().rows().getFirst().values().get("region").value()).isEqualTo("HK");

        CountDownLatch enteredLoader = new CountDownLatch(1);
        CountDownLatch releaseLoader = new CountDownLatch(1);
        Supplier<BiDatasetQueryResult> refreshLoader = () -> {
            loadCount.incrementAndGet();
            enteredLoader.countDown();
            await(releaseLoader);
            return result("SG");
        };
        ExecutorService executor = Executors.newFixedThreadPool(2);
        AtomicReference<Thread> followerThread = new AtomicReference<>();
        Future<BiCacheLookupResult> leader = executor.submit(() ->
                cache.getOrLoad(KEY, true, refreshLoader));
        assertThat(enteredLoader.await(5, TimeUnit.SECONDS)).isTrue();
        Future<BiCacheLookupResult> follower = executor.submit(() -> {
            followerThread.set(Thread.currentThread());
            return cache.getOrLoad(KEY, true, refreshLoader);
        });
        awaitStackFrame(followerThread, CaffeineBiQueryCache.class.getName(), "join");

        releaseLoader.countDown();
        List<BiCacheLookupResult> results = List.of(
                leader.get(5, TimeUnit.SECONDS),
                follower.get(5, TimeUnit.SECONDS));
        executor.shutdown();

        assertThat(results).allSatisfy(value -> assertThat(value.result().rows().getFirst()
                .values().get("region").value()).isEqualTo("SG"));
        assertThat(loadCount).hasValue(2);
        assertThat(cache.get(KEY).orElseThrow().rows().getFirst().values()
                .get("region").value()).isEqualTo("SG");
    }

    @Test
    void oversizedEntrySkipsAdmissionButReturnsLiveResult() {
        CaffeineBiQueryCache cache = new CaffeineBiQueryCache(
                1024 * 1024, 11, 1, new MutableTicker());
        AtomicInteger loadCount = new AtomicInteger();

        BiCacheLookupResult first = cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return result("香港");
        });
        BiCacheLookupResult second = cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return result("香港");
        });

        assertThat(first.cacheHit()).isFalse();
        assertThat(first.cacheSkipped()).isTrue();
        assertThat(second.cacheHit()).isFalse();
        assertThat(second.cacheSkipped()).isTrue();
        assertThat(loadCount).hasValue(2);
        assertThat(cache.get(KEY)).isEmpty();
    }

    @Test
    void entryWithFiftyThousandOneCellsSkipsAdmission() {
        CaffeineBiQueryCache cache = new CaffeineBiQueryCache(
                64L * 1024 * 1024, 4L * 1024 * 1024, 50_000, new MutableTicker());
        AtomicInteger loadCount = new AtomicInteger();

        BiCacheLookupResult first = cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return manyRows(50_001, "x");
        });
        BiCacheLookupResult second = cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return manyRows(50_001, "x");
        });

        assertThat(first.cacheSkipped()).isTrue();
        assertThat(second.cacheSkipped()).isTrue();
        assertThat(loadCount).hasValue(2);
        assertThat(cache.get(KEY)).isEmpty();
    }

    @Test
    void entryAboveFourMiBBytesSkipsAdmission() {
        CaffeineBiQueryCache cache = new CaffeineBiQueryCache(
                64L * 1024 * 1024, 4L * 1024 * 1024, 50_000, new MutableTicker());
        AtomicInteger loadCount = new AtomicInteger();
        String value = "x".repeat(4096);

        BiCacheLookupResult first = cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return manyRows(1025, value);
        });
        BiCacheLookupResult second = cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return manyRows(1025, value);
        });

        assertThat(first.cacheSkipped()).isTrue();
        assertThat(second.cacheSkipped()).isTrue();
        assertThat(loadCount).hasValue(2);
        assertThat(cache.get(KEY)).isEmpty();
    }

    @Test
    void expiresEachEntryUsingTheKeyTtl() {
        MutableTicker ticker = new MutableTicker();
        CaffeineBiQueryCache cache = new CaffeineBiQueryCache(
                1024 * 1024, 1024 * 1024, 50_000, ticker);
        AtomicInteger loadCount = new AtomicInteger();

        cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return result("HK");
        });
        ticker.advance(Duration.ofSeconds(59));
        assertThat(cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return result("SG");
        }).cacheHit()).isTrue();
        ticker.advance(Duration.ofSeconds(2));
        assertThat(cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return result("SG");
        }).cacheHit()).isFalse();

        assertThat(loadCount).hasValue(2);
    }

    @Test
    void supportsSixtyOneHundredEightyAndThreeHundredSecondTtls() {
        MutableTicker ticker = new MutableTicker();
        CaffeineBiQueryCache cache = new CaffeineBiQueryCache(
                1024 * 1024, 1024 * 1024, 50_000, ticker);
        AtomicInteger loadCount = new AtomicInteger();
        BiQueryCacheKey sixty = key(100L, "a", 60);
        BiQueryCacheKey oneEighty = key(101L, "b", 180);
        BiQueryCacheKey threeHundred = key(102L, "c", 300);

        cache.getOrLoad(sixty, false, () -> load(loadCount, "60"));
        cache.getOrLoad(oneEighty, false, () -> load(loadCount, "180"));
        cache.getOrLoad(threeHundred, false, () -> load(loadCount, "300"));
        ticker.advance(Duration.ofSeconds(179));

        assertThat(cache.getOrLoad(sixty, false, () -> load(loadCount, "60b")).cacheHit())
                .isFalse();
        assertThat(cache.getOrLoad(oneEighty, false, () -> load(loadCount, "180b")).cacheHit())
                .isTrue();
        assertThat(cache.getOrLoad(threeHundred, false, () -> load(loadCount, "300b")).cacheHit())
                .isTrue();

        ticker.advance(Duration.ofSeconds(2));
        assertThat(cache.getOrLoad(oneEighty, false, () -> load(loadCount, "180c")).cacheHit())
                .isFalse();
        assertThat(cache.getOrLoad(threeHundred, false, () -> load(loadCount, "300c")).cacheHit())
                .isTrue();

        ticker.advance(Duration.ofSeconds(120));
        assertThat(cache.getOrLoad(threeHundred, false, () -> load(loadCount, "300d")).cacheHit())
                .isFalse();
    }

    @Test
    void loaderFailureIsNotCachedOrWrapped() {
        CaffeineBiQueryCache cache = new CaffeineBiQueryCache(
                1024 * 1024, 1024 * 1024, 50_000, new MutableTicker());
        AtomicInteger loadCount = new AtomicInteger();
        BiRuntimeException failure = new BiRuntimeException(
                "BI_QUERY_TIMEOUT", "timeout");

        assertThatThrownBy(() -> cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            throw failure;
        })).isSameAs(failure);
        assertThat(cache.getOrLoad(KEY, false, () -> {
            loadCount.incrementAndGet();
            return result("HK");
        }).cacheHit()).isFalse();

        assertThat(loadCount).hasValue(2);
    }

    @Test
    void totalWeightedEvictionUsesMaximumWeight() {
        CaffeineBiQueryCache cache = new CaffeineBiQueryCache(
                12, 1024, 50_000, new MutableTicker());
        AtomicInteger totalLoads = new AtomicInteger();
        cache.getOrLoad(KEY, false, () -> {
            totalLoads.incrementAndGet();
            return result("HK");
        });
        cache.getOrLoad(OTHER_KEY, false, () -> {
            totalLoads.incrementAndGet();
            return result("SG");
        });

        cache.cleanUp();

        cache.getOrLoad(KEY, false, () -> {
            totalLoads.incrementAndGet();
            return result("HK");
        });
        cache.getOrLoad(OTHER_KEY, false, () -> {
            totalLoads.incrementAndGet();
            return result("SG");
        });
        assertThat(totalLoads.get()).isGreaterThan(2);
    }

    private static BiQueryCacheKey key(Long versionId, String digestChar, int ttlSeconds) {
        return new BiQueryCacheKey(versionId, digestChar.repeat(64), ttlSeconds);
    }

    private static BiDatasetQueryResult result(String region) {
        return new BiDatasetQueryResult(
                List.of("region"),
                List.of(new BiDatasetRow(Map.of(
                        "region", new BiScalar(BiScalarType.STRING, region)))),
                NOW);
    }

    private static BiDatasetQueryResult manyRows(int count, String value) {
        return new BiDatasetQueryResult(
                List.of("region"),
                java.util.stream.IntStream.range(0, count)
                        .mapToObj(index -> new BiDatasetRow(Map.of(
                                "region", new BiScalar(BiScalarType.STRING, value))))
                        .toList(),
                NOW);
    }

    private static BiDatasetQueryResult load(AtomicInteger loadCount, String region) {
        loadCount.incrementAndGet();
        return result(region);
    }

    private static List<Future<BiCacheLookupResult>> invokeConcurrently(
            int count,
            Callable<BiCacheLookupResult> callable
    ) throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        ArrayList<Future<BiCacheLookupResult>> futures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            futures.add(executor.submit(() -> {
                start.await();
                return callable.call();
            }));
        }
        start.countDown();
        executor.shutdown();
        return futures;
    }

    private static List<BiCacheLookupResult> collect(
            List<Future<BiCacheLookupResult>> futures
    ) throws Exception {
        ArrayList<BiCacheLookupResult> results = new ArrayList<>();
        for (Future<BiCacheLookupResult> future : futures) {
            results.add(future.get(5, TimeUnit.SECONDS));
        }
        return results;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("timed out waiting for latch");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted", exception);
        }
    }

    private static void awaitStackFrame(
            AtomicReference<Thread> threadRef,
            String className,
            String methodName
    ) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            Thread thread = threadRef.get();
            if (thread != null) {
                for (StackTraceElement frame : thread.getStackTrace()) {
                    if (className.equals(frame.getClassName())
                            && methodName.equals(frame.getMethodName())) {
                        return;
                    }
                }
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError("interrupted", exception);
            }
        }
        throw new AssertionError("timed out waiting for stack frame");
    }

    private static final class MutableTicker implements Ticker {

        private final AtomicLong nanos = new AtomicLong();

        @Override
        public long read() {
            return nanos.get();
        }

        private void advance(Duration duration) {
            nanos.addAndGet(duration.toNanos());
        }
    }
}
