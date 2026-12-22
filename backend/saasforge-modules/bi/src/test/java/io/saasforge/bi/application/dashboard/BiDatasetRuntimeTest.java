package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.common.BiCacheException;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiCacheLookupResult;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetQueryRequest;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiQueryCache;
import io.saasforge.bi.application.port.BiQueryCacheKey;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static io.saasforge.bi.application.dashboard.BiDashboardRuntimeFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BiDatasetRuntimeTest {

    private static final String STAMP_A = "1".repeat(64);
    private static final String STAMP_B = "2".repeat(64);
    private static final String STAMP_C = "3".repeat(64);
    private static final String DIGEST_A = "a".repeat(64);
    private static final String DIGEST_B = "b".repeat(64);
    private static final String DIGEST_C = "c".repeat(64);

    private final BiDatasetQueryPort queryPort = mock(BiDatasetQueryPort.class);
    private final BiQueryCache cache = mock(BiQueryCache.class);
    private final BiMetrics metrics = mock(BiMetrics.class);
    private final BiDatasetRuntime runtime = new BiDatasetRuntime(queryPort, cache, metrics);

    @Test
    void smallerBudgetExecutesLiveWithoutReadingOrPopulatingCompleteDatasetCache() {
        BiDatasetPlan complete = plan(Map.of());
        BiDatasetPlan bounded = new BiDatasetPlan(complete.planKey(), complete.datasetVersion(),
                complete.parameters(), complete.widgetKeys(), complete.chartVersions(),
                complete.chartDependencies(), 2);
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);
        when(queryPort.resolveExecutionStamp(context(), 1200L)).thenReturn(stamp);
        when(queryPort.execute(eq(context()), any(), eq(stamp))).thenAnswer(invocation -> {
            BiDatasetQueryRequest request = invocation.getArgument(1);
            assertThat(request.maxRows()).isEqualTo(2);
            return result("HK", "7");
        });

        assertThat(runtime.load(context(), bounded, false).result().rows()).hasSize(1);
        assertThat(runtime.load(context(), bounded, true).cacheHit()).isFalse();
        verifyNoInteractions(cache);
        verify(metrics, times(2)).recordCache(BiMetrics.CacheOutcome.SKIP);
    }

    @Test
    void boundedOverflowFailsAndDoesNotPoisonTheNormalCache() {
        BiDatasetPlan complete = plan(Map.of());
        BiDatasetPlan bounded = new BiDatasetPlan(complete.planKey(), complete.datasetVersion(),
                complete.parameters(), complete.widgetKeys(), complete.chartVersions(),
                complete.chartDependencies(), 1);
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);
        when(queryPort.resolveExecutionStamp(context(), 1200L)).thenReturn(stamp);
        when(queryPort.execute(eq(context()), any(), eq(stamp))).thenAnswer(invocation -> {
            BiDatasetQueryRequest request = invocation.getArgument(1);
            if (request.maxRows() == 1) {
                throw new BiRuntimeException("BI_RESULT_TOO_LARGE", "overflow probe found a second row");
            }
            assertThat(request.maxRows()).isEqualTo(1000);
            return result("HK", "7");
        });
        Map<BiQueryCacheKey, BiDatasetQueryResult> stored = new java.util.HashMap<>();
        when(cache.getOrLoad(any(), eq(false), any())).thenAnswer(invocation -> {
            BiQueryCacheKey key = invocation.getArgument(0);
            Supplier<BiDatasetQueryResult> loader = invocation.getArgument(2);
            boolean hit = stored.containsKey(key);
            return BiCacheLookupResult.of(stored.computeIfAbsent(key, ignored -> loader.get()), hit);
        });

        assertThat(runtime.load(context(), complete, false).cacheHit()).isFalse();
        assertThatThrownBy(() -> runtime.load(context(), bounded, false))
                .isInstanceOf(BiRuntimeException.class).extracting("code").isEqualTo("BI_RESULT_TOO_LARGE");
        assertThat(runtime.load(context(), complete, false).cacheHit()).isTrue();
        assertThat(stored).hasSize(1);
        verify(queryPort, times(2)).execute(any(), any(), any());
    }

    @Test
    void largerCallerBudgetKeepsApprovedDatasetBoundsAndNormalCache() {
        BiDatasetPlan complete = plan(Map.of());
        BiDatasetPlan bounded = new BiDatasetPlan(complete.planKey(), complete.datasetVersion(),
                complete.parameters(), complete.widgetKeys(), complete.chartVersions(),
                complete.chartDependencies(), 2000);
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);
        when(queryPort.resolveExecutionStamp(context(), 1200L)).thenReturn(stamp);
        when(queryPort.execute(eq(context()), any(), eq(stamp))).thenAnswer(invocation -> {
            assertThat(((BiDatasetQueryRequest) invocation.getArgument(1)).maxRows()).isEqualTo(1000);
            return result("HK", "7");
        });
        when(cache.getOrLoad(any(), eq(false), any())).thenAnswer(invocation -> {
            Supplier<BiDatasetQueryResult> loader = invocation.getArgument(2);
            return BiCacheLookupResult.of(loader.get(), false);
        });

        assertThat(runtime.load(context(), bounded, false).result().rows()).hasSize(1);
        verify(cache).getOrLoad(any(), eq(false), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void cachedValueIsNotReadAfterGrantRevocation() {
        SecurityContext context = context();
        BiDatasetPlan plan = plan(Map.of("region",
                new BiScalar(BiScalarType.STRING, "HK")));
        when(queryPort.resolveExecutionStamp(context, 1200L))
                .thenReturn(new BiDatasetExecutionStamp(STAMP_A))
                .thenThrow(new BiRuntimeException(
                        "BI_DATA_SCOPE_DENIED", "scope revoked"));
        when(queryPort.execute(eq(context), any(), any())).thenReturn(result("HK", "7"));
        when(cache.getOrLoad(any(), eq(false), any())).thenAnswer(invocation -> {
            Supplier<BiDatasetQueryResult> loader = invocation.getArgument(2);
            return BiCacheLookupResult.of(loader.get(), false);
        });

        runtime.load(context, plan, false);
        assertThatThrownBy(() -> runtime.load(context, plan, false))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code").isEqualTo("BI_DATA_SCOPE_DENIED");

        verify(cache, times(1)).getOrLoad(any(), eq(false), any());
        verify(queryPort, times(1)).execute(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "BI_DEPENDENCY_UNAVAILABLE",
            "BI_DEPENDENCY_CHANGED",
            "BI_DATA_SCOPE_DENIED",
            "BI_SECURITY_REVOKED"
    })
    void stampResolutionFailuresNeverReadCache(String code) {
        SecurityContext context = context();
        BiDatasetPlan plan = plan(Map.of("region",
                new BiScalar(BiScalarType.STRING, "HK")));
        when(queryPort.resolveExecutionStamp(context, 1200L))
                .thenThrow(new BiRuntimeException(code, code));

        assertThatThrownBy(() -> runtime.load(context, plan, false))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code").isEqualTo(code);

        verifyNoInteractions(cache);
        verify(queryPort, never()).execute(any(), any(), any());
    }

    @Test
    void cacheInfrastructureFailureFallsBackToTheSameStampedLiveExecution() {
        SecurityContext context = context();
        BiDatasetPlan plan = plan(Map.of());
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);
        when(queryPort.resolveExecutionStamp(context, 1200L)).thenReturn(stamp);
        when(cache.getOrLoad(any(), eq(false), any()))
                .thenThrow(new BiCacheException("cache unavailable"));
        when(queryPort.execute(eq(context), any(), eq(stamp)))
                .thenReturn(result("HK", "7"));

        BiDatasetLoadResult loaded = runtime.load(context, plan, false);

        assertThat(loaded.cacheHit()).isFalse();
        assertThat(loaded.result().rows()).hasSize(1);
        verify(queryPort).execute(eq(context), any(), eq(stamp));
        verify(metrics).recordCacheDegraded();
        verify(metrics, never()).recordCache(BiMetrics.CacheOutcome.DEGRADED);
        verify(metrics).recordDatasetQuery(
                eq(BiMetrics.QueryOutcome.SUCCESS),
                any(java.time.Duration.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void forceRefreshIsPassedToCacheAndLoaderUsesPinnedDatasetBounds() {
        SecurityContext context = context();
        BiDatasetPlan plan = plan(Map.of("region",
                new BiScalar(BiScalarType.STRING, "HK")));
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);
        when(queryPort.resolveExecutionStamp(context, 1200L)).thenReturn(stamp);
        when(queryPort.execute(eq(context), any(), eq(stamp))).thenReturn(result("HK", "7"));
        when(cache.getOrLoad(any(), eq(true), any())).thenAnswer(invocation -> {
            Supplier<BiDatasetQueryResult> loader = invocation.getArgument(2);
            return BiCacheLookupResult.of(loader.get(), false);
        });

        runtime.load(context, plan, true);

        ArgumentCaptor<BiDatasetQueryRequest> request =
                ArgumentCaptor.forClass(BiDatasetQueryRequest.class);
        verify(queryPort).execute(eq(context), request.capture(), eq(stamp));
        assertThat(request.getValue().datasetVersionId()).isEqualTo(200L);
        assertThat(request.getValue().queryVersionId()).isEqualTo(1200L);
        assertThat(request.getValue().parameters()).containsEntry(
                "region", new BiScalar(BiScalarType.STRING, "HK"));
        assertThat(request.getValue().maxRows()).isEqualTo(1000);
        assertThat(request.getValue().queryTimeoutSeconds()).isEqualTo(30);
        verify(cache).getOrLoad(any(), eq(true), any());
        verify(metrics).recordCache(BiMetrics.CacheOutcome.MISS);
        verify(metrics).recordDatasetQuery(
                eq(BiMetrics.QueryOutcome.SUCCESS),
                any(java.time.Duration.class));
    }

    @Test
    void oversizedCacheAdmissionIsRecordedAsSkipNotMiss() {
        SecurityContext context = context();
        BiDatasetPlan plan = plan(Map.of());
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);
        when(queryPort.resolveExecutionStamp(context, 1200L)).thenReturn(stamp);
        when(cache.getOrLoad(any(), eq(false), any()))
                .thenReturn(BiCacheLookupResult.skipped(result("HK", "7")));

        BiDatasetLoadResult loaded = runtime.load(context, plan, false);

        assertThat(loaded.cacheHit()).isFalse();
        verify(metrics).recordCache(BiMetrics.CacheOutcome.SKIP);
        verify(metrics, never()).recordCache(BiMetrics.CacheOutcome.MISS);
        verify(metrics).recordDatasetQuery(
                eq(BiMetrics.QueryOutcome.SUCCESS),
                any(java.time.Duration.class));
    }

    @Test
    void loaderBusinessFailureIsNotCountedAsCacheDegradation() {
        SecurityContext context = context();
        BiDatasetPlan plan = plan(Map.of());
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);
        BiRuntimeException timeout = new BiRuntimeException(
                "BI_QUERY_TIMEOUT", "query timed out");
        when(queryPort.resolveExecutionStamp(context, 1200L)).thenReturn(stamp);
        when(cache.getOrLoad(any(), eq(false), any())).thenAnswer(invocation -> {
            Supplier<BiDatasetQueryResult> loader = invocation.getArgument(2);
            return BiCacheLookupResult.of(loader.get(), false);
        });
        when(queryPort.execute(eq(context), any(), eq(stamp))).thenThrow(timeout);

        assertThatThrownBy(() -> runtime.load(context, plan, false)).isSameAs(timeout);

        verify(metrics, never()).recordCacheDegraded();
        verify(metrics).recordCache(BiMetrics.CacheOutcome.MISS);
        verify(metrics).recordDatasetQuery(
                eq(BiMetrics.QueryOutcome.ERROR),
                any(java.time.Duration.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void metricsDurationUsesInjectedClock() {
        MutableClock clock = new MutableClock(NOW);
        BiDatasetRuntime clockedRuntime = new BiDatasetRuntime(queryPort, cache, metrics, clock);
        SecurityContext context = context();
        BiDatasetPlan plan = plan(Map.of());
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);
        when(queryPort.resolveExecutionStamp(context, 1200L)).thenReturn(stamp);
        when(queryPort.execute(eq(context), any(), eq(stamp))).thenReturn(result("HK", "7"));
        when(cache.getOrLoad(any(), eq(false), any())).thenAnswer(invocation -> {
            Supplier<BiDatasetQueryResult> loader = invocation.getArgument(2);
            clock.advance(Duration.ofMillis(42));
            return BiCacheLookupResult.of(loader.get(), false);
        });

        clockedRuntime.load(context, plan, false);

        verify(metrics).recordDatasetQuery(
                eq(BiMetrics.QueryOutcome.SUCCESS),
                eq(Duration.ofMillis(42)));
    }

    @Test
    void keySeparatesAppTenantPrincipalStampDatasetQuerySourceSchemaAndParameters() {
        SecurityContext base = context();
        BiDatasetPlan basePlan = plan(Map.of("region",
                new BiScalar(BiScalarType.STRING, "HK")));

        BiQueryCacheKey baseKey = BiQueryCacheKey.of(
                base, basePlan, new BiDatasetExecutionStamp(STAMP_A));

        assertThat(BiQueryCacheKey.of(context(2L, 9L, 701L), basePlan,
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(baseKey);
        assertThat(BiQueryCacheKey.of(context(1L, 10L, 701L), basePlan,
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(baseKey);
        assertThat(BiQueryCacheKey.of(context(1L, 9L, 702L), basePlan,
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(baseKey);
        assertThat(BiQueryCacheKey.of(base, basePlan,
                new BiDatasetExecutionStamp(STAMP_B))).isNotEqualTo(baseKey);
        assertThat(BiQueryCacheKey.of(base, planWithDigests(
                DIGEST_B, DIGEST_B, DIGEST_C, Map.of("region",
                        new BiScalar(BiScalarType.STRING, "HK"))),
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(baseKey);
        assertThat(BiQueryCacheKey.of(base, planWithDigests(
                DIGEST_A, DIGEST_A, DIGEST_B, Map.of("region",
                        new BiScalar(BiScalarType.STRING, "HK"))),
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(baseKey);
        assertThat(BiQueryCacheKey.of(base, planWithOutputSchema(
                "[{\"name\":\"region\",\"type\":\"string\"}]",
                Map.of("region", new BiScalar(BiScalarType.STRING, "HK"))),
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(baseKey);
        assertThat(BiQueryCacheKey.of(base, plan(Map.of("region",
                new BiScalar(BiScalarType.STRING, "SG"))),
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(baseKey);
    }

    @Test
    void releaseExecutionPreservesBindingAndValidationAdmission() {
        SecurityContext context = context();
        BiDatasetPlan base = plan(Map.of());
        BiDatasetPlan release = new BiDatasetPlan(
                base.planKey(), base.datasetVersion(), base.parameters(), base.widgetKeys(),
                base.chartVersions(), base.chartDependencies(), base.maximumRows(),
                801L, DIGEST_A, true);
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);
        when(queryPort.resolveReleaseExecutionStamp(
                context, 801L, 1200L, true)).thenReturn(stamp);
        when(queryPort.execute(eq(context), any(), eq(stamp))).thenReturn(result("HK", "7"));
        when(cache.getOrLoad(any(), eq(false), any())).thenAnswer(invocation -> {
            Supplier<BiDatasetQueryResult> loader = invocation.getArgument(2);
            return BiCacheLookupResult.of(loader.get(), false);
        });

        runtime.load(context, release, false);

        ArgumentCaptor<BiDatasetQueryRequest> request =
                ArgumentCaptor.forClass(BiDatasetQueryRequest.class);
        verify(queryPort).execute(eq(context), request.capture(), eq(stamp));
        assertThat(request.getValue().bindingId()).isEqualTo(801L);
        assertThat(request.getValue().validationOnly()).isTrue();
        verify(queryPort, never()).resolveExecutionStamp(any(), any());
    }

    @Test
    void releaseCacheKeySeparatesBindingInstalledDigestBudgetAndValidationMode() {
        SecurityContext context = context();
        BiDatasetPlan base = plan(Map.of());
        BiDatasetPlan release = releasePlan(base, 801L, DIGEST_A, 1000, false);
        BiQueryCacheKey releaseKey = BiQueryCacheKey.of(
                context, release, new BiDatasetExecutionStamp(STAMP_A));

        assertThat(BiQueryCacheKey.of(context,
                releasePlan(base, 802L, DIGEST_A, 1000, false),
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(releaseKey);
        assertThat(BiQueryCacheKey.of(context,
                releasePlan(base, 801L, DIGEST_B, 1000, false),
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(releaseKey);
        assertThat(BiQueryCacheKey.of(context,
                releasePlan(base, 801L, DIGEST_A, 999, false),
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(releaseKey);
        assertThat(BiQueryCacheKey.of(context,
                releasePlan(base, 801L, DIGEST_A, 1000, true),
                new BiDatasetExecutionStamp(STAMP_A))).isNotEqualTo(releaseKey);
    }

    @Test
    void keyIncludesCanonicalDataScopeButExcludesWidgetOutputFilters() {
        SecurityContext base = context(List.of(
                new SecurityDataScope("orders", DataScopeType.ASSIGNED, "7")));
        SecurityContext otherScope = context(List.of(
                new SecurityDataScope("orders", DataScopeType.ASSIGNED, "8")));
        BiDatasetPlan oneWidget = new BiDatasetPlan(
                "plan:a", datasetVersion(
                        DIGEST_A, DIGEST_B, DIGEST_C,
                        "[{\"name\":\"region\",\"type\":\"string\"},"
                                + "{\"name\":\"amount\",\"type\":\"decimal\"}]"),
                Map.of("region", new BiScalar(BiScalarType.STRING, "HK")),
                List.of("sales-a"), Map.of("sales-a",
                        BiDashboardRuntimeFixtures.chartVersion(50L, 500L, 200L)),
                Map.of());
        BiDatasetPlan sameRawDifferentWidgetFilters = new BiDatasetPlan(
                "plan:b", oneWidget.datasetVersion(), oneWidget.parameters(),
                List.of("sales-b"), Map.of("sales-b",
                        BiDashboardRuntimeFixtures.chartVersion(51L, 501L, 200L)),
                Map.of());

        BiQueryCacheKey baseKey = BiQueryCacheKey.of(
                base, oneWidget, new BiDatasetExecutionStamp(STAMP_A));

        assertThat(BiQueryCacheKey.of(
                otherScope, oneWidget, new BiDatasetExecutionStamp(STAMP_A)))
                .isNotEqualTo(baseKey);
        assertThat(BiQueryCacheKey.of(
                base, sameRawDifferentWidgetFilters, new BiDatasetExecutionStamp(STAMP_A)))
                .isEqualTo(baseKey);
    }


    @Test
    void keyCanonicalizesDuplicateAllDominatedAndUnrelatedRawScopes() {
        BiDatasetPlan plan = plan(Map.of());
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);
        SecurityContext noisy = context(List.of(
                new SecurityDataScope("customers", DataScopeType.ASSIGNED, "9"),
                new SecurityDataScope("orders", DataScopeType.DEPARTMENT, "7"),
                new SecurityDataScope("orders", DataScopeType.ALL, null),
                new SecurityDataScope("orders", DataScopeType.DEPARTMENT, "7")));
        SecurityContext canonical = context(List.of(
                new SecurityDataScope("orders", DataScopeType.ALL, null)));

        assertThat(BiQueryCacheKey.of(noisy, plan, stamp))
                .isEqualTo(BiQueryCacheKey.of(canonical, plan, stamp));
    }

    @Test
    void keyKeepsDistinctRelevantRawScopeSetsSeparate() {
        BiDatasetPlan plan = plan(Map.of());
        BiDatasetExecutionStamp stamp = new BiDatasetExecutionStamp(STAMP_A);

        assertThat(BiQueryCacheKey.of(context(List.of(
                new SecurityDataScope("orders", DataScopeType.ASSIGNED, "7"))),
                plan, stamp))
                .isNotEqualTo(BiQueryCacheKey.of(context(List.of(
                        new SecurityDataScope("orders", DataScopeType.ASSIGNED, "8"))),
                        plan, stamp));
    }

    @Test
    void numericParameterKeyNormalizesEquivalentDecimalCarriers() {
        SecurityContext context = context();
        BiDatasetPlan fromInteger = plan(Map.of(
                "ratio", new BiScalar(BiScalarType.DECIMAL, new BigDecimal("1.0"))));
        BiDatasetPlan fromAlsoInteger = plan(Map.of(
                "ratio", new BiScalar(BiScalarType.DECIMAL, new BigDecimal("1.00"))));

        assertThat(BiQueryCacheKey.of(context, fromInteger,
                new BiDatasetExecutionStamp(STAMP_A)))
                .isEqualTo(BiQueryCacheKey.of(context, fromAlsoInteger,
                        new BiDatasetExecutionStamp(STAMP_A)));
    }

    private static SecurityContext context() {
        return context(1L, 9L, 701L);
    }

    private static SecurityContext context(Long appId, Long tenantId, Long principalId) {
        return context(appId, tenantId, principalId, List.of());
    }

    private static SecurityContext context(List<SecurityDataScope> dataScopes) {
        return context(1L, 9L, 701L, dataScopes);
    }

    private static SecurityContext context(
            Long appId,
            Long tenantId,
            Long principalId,
            List<SecurityDataScope> dataScopes
    ) {
        return new SecurityContext(
                new io.saasforge.security.TenantContext(
                        tenantId, "tenant-" + tenantId, "BUSINESS", "Tenant", 0L),
                new io.saasforge.security.AppContext(
                        appId, "app-" + appId, "App", 0L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, principalId, "Viewer", "INTERNAL"),
                java.util.Set.of("BI_VIEWER"),
                java.util.Set.of("bi:dashboard:view"),
                dataScopes,
                "trace-runtime");
    }

    private static BiDatasetPlan plan(Map<String, BiScalar> parameters) {
        return planWithDigests(DIGEST_A, DIGEST_B, DIGEST_C, parameters);
    }

    private static BiDatasetPlan planWithDigests(
            String queryDigest,
            String sourceDigest,
            String scopeDigest,
            Map<String, BiScalar> parameters
    ) {
        return new BiDatasetPlan(
                "plan",
                datasetVersion(
                        queryDigest, sourceDigest, scopeDigest,
                        "[{\"name\":\"region\",\"type\":\"string\"},"
                                + "{\"name\":\"amount\",\"type\":\"decimal\"}]"),
                parameters, List.of("sales"), Map.of(), Map.of());
    }

    private static BiDatasetPlan planWithOutputSchema(
            String outputSchema,
            Map<String, BiScalar> parameters
    ) {
        return new BiDatasetPlan(
                "plan", datasetVersion(DIGEST_A, DIGEST_B, DIGEST_C, outputSchema),
                parameters, List.of("sales"), Map.of(), Map.of());
    }

    private static BiDatasetPlan releasePlan(
            BiDatasetPlan base,
            Long bindingId,
            String installedDigest,
            int maximumRows,
            boolean validationOnly
    ) {
        return new BiDatasetPlan(
                base.planKey(), base.datasetVersion(), base.parameters(), base.widgetKeys(),
                base.chartVersions(), base.chartDependencies(), maximumRows,
                bindingId, installedDigest, validationOnly);
    }

    private static BiDatasetVersion datasetVersion(
            String queryDigest,
            String sourceDigest,
            String scopeDigest,
            String outputSchema
    ) {
        BiPublishedQuery query = new BiPublishedQuery(1100L, "test_query", 1200L, 1, queryDigest, 1300L, 1400L, sourceDigest, "{\"properties\":{\"region\":{\"type\":\"string\"}},"
                        + "\"required\":[\"region\"],\"type\":\"object\"}", outputSchema, 1000, 30, "orders", BiDataScopeEnforcement.DATABASE_POLICY, scopeDigest);
        BiDatasetVersion draft = BiDatasetVersion.draft(
                200L, 1L, 20L, 1, query,
                List.of(DatasetParameterBinding.viewerFilter(
                        "region", "region", true, null)),
                1000, 30, 180, 701L, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(701L, NOW);
    }

    private static BiDatasetQueryResult result(String region, String amount) {
        return new BiDatasetQueryResult(
                List.of("region", "amount"),
                List.of(new BiDatasetRow(Map.of(
                        "region", new BiScalar(BiScalarType.STRING, region),
                        "amount", new BiScalar(
                        BiScalarType.DECIMAL, new BigDecimal(amount))))),
                NOW);
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }
    }
}
