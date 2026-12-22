package io.saasforge.expression.adapter.cache;

import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpressionPlanCacheKey;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.support.ExpressionTestFixtures;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CaffeineExpressionPlanCacheTest {

    @Test
    void singleFlightsPerCompleteKeyWithoutCrossingScopeAndNeverCachesFailures() throws Exception {
        CaffeineExpressionPlanCache cache = new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
        AtomicInteger loads = new AtomicInteger();
        ExpressionPlanCacheKey appA = ExpressionTestFixtures.cacheKey(ExpressionScopeKey.app(11L));
        ExpressionPlanCacheKey appB = ExpressionTestFixtures.cacheKey(ExpressionScopeKey.app(12L));

        List<CompiledExpression> values = runConcurrently(20, () -> cache.getOrLoad(appA, () -> {
            loads.incrementAndGet();
            return ExpressionTestFixtures.compiled("sha256:a");
        }));

        assertThat(loads).hasValue(1);
        assertThat(values).allMatch(value -> value == values.getFirst());
        assertThat(cache.get(appB)).isEmpty();
        assertThatThrownBy(() -> cache.getOrLoad(appB, () -> {
            throw new IllegalStateException("x");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(cache.get(appB)).isEmpty();
    }

    @Test
    void enforcesScopeProcessEntryAndWeightCaps() {
        CaffeineExpressionPlanCache perScope = new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
        ExpressionScopeKey scope = ExpressionScopeKey.app(11L);
        for (int index = 0; index < 501; index++) {
            perScope.put(key(scope, index), ExpressionTestFixtures.compiled("sha256:" + index));
        }
        perScope.cleanUpForTest();
        assertThat(perScope.scopeSize(scope)).isLessThanOrEqualTo(500);

        CaffeineExpressionPlanCache scopes = new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
        for (int index = 0; index < 257; index++) {
            ExpressionScopeKey current = ExpressionScopeKey.app(index + 1L);
            scopes.put(key(current, index), ExpressionTestFixtures.compiled("sha256:" + index));
        }
        scopes.cleanUpForTest();
        assertThat(scopes.activeScopes()).isLessThanOrEqualTo(256);

        CaffeineExpressionPlanCache process = new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
        for (int index = 0; index < 10_001; index++) {
            ExpressionScopeKey current = ExpressionScopeKey.app(index / 500L + 1L);
            process.put(key(current, index), ExpressionTestFixtures.compiled("sha256:" + index));
        }
        process.cleanUpForTest();
        assertThat(process.totalEntries()).isLessThanOrEqualTo(10_000);

        ExpressionCacheLimits limits = new ExpressionCacheLimits(
                256, 10_000, 500, 16 * 1024 * 1024L,
                256 * 1024, Duration.ofMinutes(30));
        CaffeineExpressionPlanCache weighted = new CaffeineExpressionPlanCache(limits);
        for (int index = 0; index < 100; index++) {
            weighted.put(key(scope, index), weightedPlan("sha256:" + index, 256 * 1024));
        }
        weighted.cleanUpForTest();
        assertThat(weighted.estimatedWeight(scope)).isLessThanOrEqualTo(16 * 1024 * 1024L);
    }

    @Test
    void isolatesGlobalAppAndTenantPlansEvenWhenSourceDigestMatches() {
        CaffeineExpressionPlanCache cache = new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
        List<ExpressionScopeKey> scopes = List.of(
                ExpressionScopeKey.global(), ExpressionScopeKey.app(11L),
                ExpressionScopeKey.tenant(11L, 101L), ExpressionScopeKey.tenant(11L, 102L));

        List<CompiledExpression> values = scopes.stream()
                .map(scope -> cache.getOrLoad(
                        ExpressionTestFixtures.cacheKey(scope),
                        () -> ExpressionTestFixtures.compiled("sha256:same")))
                .toList();

        assertThat(values).doesNotHaveDuplicates();
    }

    @Test
    void rejectsLimitsAboveHardCapsAndPlansAboveThePlanWeightCap() {
        assertThatThrownBy(() -> new ExpressionCacheLimits(
                257, 1, 1, 1, 1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionCacheLimits(
                1, 10_001, 1, 1, 1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionCacheLimits(
                1, 1, 501, 1, 1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionCacheLimits(
                1, 1, 1, 16 * 1024 * 1024L + 1, 1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionCacheLimits(
                1, 1, 1, 1, 256 * 1024 + 1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionCacheLimits(
                1, 1, 1, 1, 1, Duration.ofMinutes(31)))
                .isInstanceOf(IllegalArgumentException.class);

        CaffeineExpressionPlanCache cache = new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
        assertThatThrownBy(() -> cache.put(
                ExpressionTestFixtures.cacheKey(ExpressionScopeKey.app(11L)),
                weightedPlan("sha256:large", 256 * 1024 + 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void invalidatesOnlyMatchingIdentityOrExactProviderVersion() {
        CaffeineExpressionPlanCache cache = new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
        ExpressionPlanCacheKey key = ExpressionTestFixtures.cacheKey(ExpressionScopeKey.app(11L));
        ExpressionPlanCacheKey other = key(ExpressionScopeKey.app(11L), 2);
        cache.put(key, ExpressionTestFixtures.compiled(key.normalizedExpressionDigest()));
        cache.put(other, ExpressionTestFixtures.compiled(other.normalizedExpressionDigest()));

        cache.invalidateIdentity(key.identity());
        assertThat(cache.get(key)).isEmpty();
        assertThat(cache.get(other)).isPresent();

        cache.invalidateProvider(
                new io.saasforge.expression.model.ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1"),
                "AVIATOR_SAFE_V1", "5.4.4");
        assertThat(cache.get(other)).isEmpty();
    }

    @Test
    void identityInvalidationTombstonesBlockedLoadBeforeReturning() throws Exception {
        CaffeineExpressionPlanCache cache = new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
        ExpressionPlanCacheKey key = ExpressionTestFixtures.cacheKey(ExpressionScopeKey.app(11L));

        assertInvalidationTombstonesBlockedLoad(cache, key,
                () -> cache.invalidateIdentity(key.identity()));
    }

    @Test
    void exactProviderInvalidationTombstonesBlockedLoadBeforeReturning() throws Exception {
        CaffeineExpressionPlanCache cache = new CaffeineExpressionPlanCache(ExpressionCacheLimits.DEFAULTS);
        ExpressionPlanCacheKey key = ExpressionTestFixtures.cacheKey(ExpressionScopeKey.app(11L));

        assertInvalidationTombstonesBlockedLoad(cache, key, () -> cache.invalidateProvider(
                new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1"),
                "AVIATOR_SAFE_V1", "5.4.4"));
    }

    private static ExpressionPlanCacheKey key(ExpressionScopeKey scope, int index) {
        ExpressionPlanCacheKey base = ExpressionTestFixtures.cacheKey(scope);
        return new ExpressionPlanCacheKey(
                new ExpressionPlanIdentity(scope, "template", "t-" + index, 1L,
                        "component-a", "expression-a"),
                base.providerCode(), base.providerContractVersion(), base.dialectVersion(),
                base.securityProfileVersion(), base.engineArtifactVersion(),
                base.functionRegistryDigest(), base.contextSchemaDigest(), base.policyDigest(),
                "sha256:" + index);
    }

    private static CompiledExpression weightedPlan(String digest, int weight) {
        return new CompiledExpression() {
            @Override
            public io.saasforge.expression.model.ExpressionProviderCoordinates coordinates() {
                return new io.saasforge.expression.model.ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1");
            }

            @Override
            public String normalizedExpressionDigest() {
                return digest;
            }

            @Override
            public int estimatedWeightBytes() {
                return weight;
            }
        };
    }

    private static void assertInvalidationTombstonesBlockedLoad(
            CaffeineExpressionPlanCache cache,
            ExpressionPlanCacheKey key,
            Runnable invalidation) throws Exception {
        CountDownLatch staleLoaderEntered = new CountDownLatch(1);
        CountDownLatch releaseStaleLoader = new CountDownLatch(1);
        CountDownLatch replacementLoaderEntered = new CountDownLatch(1);
        CompiledExpression stale = ExpressionTestFixtures.compiled(key.normalizedExpressionDigest());
        CompiledExpression replacement = ExpressionTestFixtures.compiled(key.normalizedExpressionDigest());
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<CompiledExpression> staleLoad = workers.submit(() -> cache.getOrLoad(key, () -> {
                staleLoaderEntered.countDown();
                assertThat(await(releaseStaleLoader)).isTrue();
                return stale;
            }));
            assertThat(await(staleLoaderEntered)).isTrue();

            invalidation.run();
            assertThat(cache.get(key)).isEmpty();
            assertThat(cache.totalEntries()).isZero();

            Future<CompiledExpression> replacementLoad = workers.submit(() -> cache.getOrLoad(key, () -> {
                replacementLoaderEntered.countDown();
                return replacement;
            }));
            assertThat(await(replacementLoaderEntered)).isTrue();
            assertThat(replacementLoad.get(5, TimeUnit.SECONDS)).isSameAs(replacement);

            releaseStaleLoader.countDown();
            assertThat(staleLoad.get(5, TimeUnit.SECONDS)).isSameAs(stale);
            cache.cleanUpForTest();

            assertThat(cache.get(key)).containsSame(replacement);
            assertThat(cache.totalEntries()).isEqualTo(1);

            cache.invalidateIdentity(key.identity());
            AtomicInteger finalLoads = new AtomicInteger();
            CompiledExpression finalPlan = cache.getOrLoad(key, () -> {
                finalLoads.incrementAndGet();
                return ExpressionTestFixtures.compiled(key.normalizedExpressionDigest());
            });
            assertThat(finalPlan).isNotSameAs(stale).isNotSameAs(replacement);
            assertThat(finalLoads).hasValue(1);
            assertThat(cache.totalEntries()).isEqualTo(1);
        } finally {
            releaseStaleLoader.countDown();
            workers.shutdownNow();
        }
    }

    private static boolean await(CountDownLatch latch) {
        try {
            return latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted while awaiting test latch", exception);
        }
    }

    private static <T> List<T> runConcurrently(int count, Callable<T> action) throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = IntStream.range(0, count)
                    .mapToObj(ignored -> workers.submit(() -> {
                        ready.countDown();
                        start.await();
                        return action.call();
                    }))
                    .toList();
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<T> values = new ArrayList<>(count);
            for (Future<T> future : futures) {
                values.add(future.get(5, TimeUnit.SECONDS));
            }
            return List.copyOf(values);
        } finally {
            workers.shutdownNow();
        }
    }
}
