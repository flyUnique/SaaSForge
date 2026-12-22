package io.saasforge.app.db;

import io.saasforge.bi.adapter.cache.caffeine.CaffeineBiQueryCache;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDatasetLoadResult;
import io.saasforge.bi.application.dashboard.BiDatasetPlan;
import io.saasforge.bi.application.dashboard.BiDatasetRuntime;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetQueryRequest;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.port.NoopBiMetrics;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiRuntimeIsolationIntegrationTest {

    private static final Long APP_ID = 1L;
    private static final Long PRINCIPAL_ID = 2401L;
    private static final Long QUERY_VERSION_ID = 24001L;
    private static final Instant NOW = Instant.parse("2026-08-18T08:00:00Z");

    @Test
    void cacheNeverCrossesTenantOrCanonicalScopeAndRevocationBeatsExistingEntry() {
        NeutralQueryPort queryPort = new NeutralQueryPort();
        BiDatasetRuntime runtime = runtime(queryPort);
        BiDatasetPlan plan = plan(QUERY_VERSION_ID);
        SecurityContext tenantADeptOne = viewer(
                101L, scopes(new SecurityDataScope("orders", DataScopeType.DEPARTMENT, "dept-1")));
        SecurityContext tenantBDeptOne = viewer(
                202L, scopes(new SecurityDataScope("orders", DataScopeType.DEPARTMENT, "dept-1")));
        SecurityContext tenantADeptTwo = viewer(
                101L, scopes(new SecurityDataScope("orders", DataScopeType.DEPARTMENT, "dept-2")));

        assertMarker(runtime.load(tenantADeptOne, plan, false), "tenant=101;scope=DEPARTMENT:dept-1");
        assertMarker(runtime.load(tenantBDeptOne, plan, false), "tenant=202;scope=DEPARTMENT:dept-1");
        assertMarker(runtime.load(tenantADeptTwo, plan, false), "tenant=101;scope=DEPARTMENT:dept-2");
        assertThat(queryPort.executeCount()).isEqualTo(3);

        queryPort.revokeTenant(101L);

        assertThatThrownBy(() -> runtime.load(tenantADeptOne, plan, false))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_DATA_SCOPE_DENIED");
        assertMarker(runtime.load(tenantBDeptOne, plan, false), "tenant=202;scope=DEPARTMENT:dept-1");
        assertThat(queryPort.executeCount()).isEqualTo(3);
    }

    @Test
    void multipleGrantsForTheSameResourceAreOrderIndependentAndAllStillRetainsTenantIsolation() {
        NeutralQueryPort queryPort = new NeutralQueryPort();
        BiDatasetRuntime runtime = runtime(queryPort);
        BiDatasetPlan plan = plan(QUERY_VERSION_ID + 1);
        SecurityContext ordered = viewer(303L, scopes(
                new SecurityDataScope("orders", DataScopeType.ASSIGNED, "subject-7"),
                new SecurityDataScope("orders", DataScopeType.DEPARTMENT, "dept-3")));
        SecurityContext reversed = viewer(303L, scopes(
                new SecurityDataScope("orders", DataScopeType.DEPARTMENT, "dept-3"),
                new SecurityDataScope("orders", DataScopeType.ASSIGNED, "subject-7")));
        SecurityContext tenantAAll = viewer(
                404L, scopes(new SecurityDataScope("orders", DataScopeType.ALL, null)));
        SecurityContext tenantBAll = viewer(
                505L, scopes(new SecurityDataScope("orders", DataScopeType.ALL, null)));

        assertMarker(runtime.load(ordered, plan, false),
                "tenant=303;scope=ASSIGNED:subject-7|DEPARTMENT:dept-3");
        BiDatasetLoadResult reversedLoad = runtime.load(reversed, plan, false);
        assertThat(reversedLoad.cacheHit()).isTrue();
        assertMarker(reversedLoad, "tenant=303;scope=ASSIGNED:subject-7|DEPARTMENT:dept-3");
        assertThat(queryPort.executeCount()).isEqualTo(1);

        assertMarker(runtime.load(tenantAAll, plan, false), "tenant=404;scope=ALL");
        assertMarker(runtime.load(tenantBAll, plan, false), "tenant=505;scope=ALL");
        assertThat(queryPort.executeCount()).isEqualTo(3);
    }

    @Test
    void cachedResultsCannotBypassDependencyDisableGrantDeletionOrSecurityRevocation() {
        NeutralQueryPort queryPort = new NeutralQueryPort();
        BiDatasetRuntime runtime = runtime(queryPort);
        BiDatasetPlan plan = plan(QUERY_VERSION_ID + 2);
        SecurityContext context = viewer(
                606L, scopes(new SecurityDataScope("orders", DataScopeType.ALL, null)));

        assertMarker(runtime.load(context, plan, false), "tenant=606;scope=ALL");
        assertThat(queryPort.executeCount()).isEqualTo(1);

        queryPort.markDependencyUnavailable(QUERY_VERSION_ID + 2);

        assertThatThrownBy(() -> runtime.load(context, plan, false))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_DEPENDENCY_UNAVAILABLE");
        assertThat(queryPort.executeCount()).isEqualTo(1);

        queryPort.clearDependencyUnavailable(QUERY_VERSION_ID + 2);
        queryPort.markSecurityRevoked(QUERY_VERSION_ID + 2);

        assertThatThrownBy(() -> runtime.load(context, plan, false))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code")
                .isEqualTo("BI_SECURITY_REVOKED");
        assertThat(queryPort.executeCount()).isEqualTo(1);
    }

    @Test
    void ordinaryArchivedPinnedDatasetVersionStillExecutesWhenTheExecutionStampIsValid() {
        NeutralQueryPort queryPort = new NeutralQueryPort();
        BiDatasetRuntime runtime = runtime(queryPort);
        SecurityContext context = viewer(
                707L, scopes(new SecurityDataScope("orders", DataScopeType.ALL, null)));
        BiDatasetPlan archivedPlan = new BiDatasetPlan(
                "archived",
                datasetVersion(QUERY_VERSION_ID + 3).archive(7L, NOW.plusSeconds(20)),
                Map.of(),
                List.of("history"),
                Map.of(),
                Map.of());

        assertMarker(runtime.load(context, archivedPlan, false), "tenant=707;scope=ALL");
        assertThat(queryPort.executeCount()).isEqualTo(1);
    }

    private static BiDatasetRuntime runtime(NeutralQueryPort queryPort) {
        return new BiDatasetRuntime(
                queryPort,
                new CaffeineBiQueryCache(1024L * 1024L, 1024L * 512L, 10_000),
                NoopBiMetrics.INSTANCE,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static BiDatasetPlan plan(Long queryVersionId) {
        return new BiDatasetPlan(
                "plan-" + queryVersionId,
                datasetVersion(queryVersionId),
                Map.of(),
                List.of("w1"),
                Map.of(),
                Map.of());
    }

    private static BiDatasetVersion datasetVersion(Long queryVersionId) {
        BiDatasetVersion draft = BiDatasetVersion.draft(
                240000L + queryVersionId, APP_ID, 240L, 1,
                query(queryVersionId), List.of(), 100, 30, 180,
                PRINCIPAL_ID, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(),
                        NOW.plusSeconds(1)), 7L, NOW.plusSeconds(1)).publish(PRINCIPAL_ID, NOW.plusSeconds(2));
    }

    private static BiPublishedQuery query(Long queryVersionId) {
        return new BiPublishedQuery(
                230000L + queryVersionId,
                "task24_query_" + queryVersionId,
                queryVersionId,
                    1,
                digest("query", queryVersionId),
                250000L + queryVersionId,
                260000L + queryVersionId,
                digest("data-source", queryVersionId),
                "{\"properties\":{},\"type\":\"object\"}",
                "[{\"name\":\"marker\",\"type\":\"string\"},{\"name\":\"amount\",\"type\":\"decimal\"}]",
                100, 30, "orders", BiDataScopeEnforcement.DATABASE_POLICY,
                digest("scope", queryVersionId));
    }

    private static SecurityContext viewer(Long tenantId, List<SecurityDataScope> scopes) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "ADMIN", "Tenant " + tenantId, 0L),
                new AppContext(APP_ID, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, PRINCIPAL_ID, "BI Viewer", "INTERNAL"),
                Set.of("BI_VIEWER"),
                Set.of("bi:dashboard:view"),
                scopes,
                "trace-task24-" + tenantId);
    }

    private static List<SecurityDataScope> scopes(SecurityDataScope... values) {
        return List.of(values);
    }

    private static void assertMarker(BiDatasetLoadResult result, String expected) {
        assertThat(result.result().rows()).singleElement().satisfies(row ->
                assertThat(row.values().get("marker"))
                        .isEqualTo(new BiScalar(BiScalarType.STRING, expected)));
    }

    private static String digest(Object... values) {
        return BiContentDigest.sha256(values);
    }

    private static final class NeutralQueryPort implements BiDatasetQueryPort {
        @Override
        public void lockPublishedQuery(SecurityContext context, BiPublishedQuery expected) {
            // This fixture has no mutable Query repository; verify its immutable catalog contract.
            if (!listCatalog(context).contains(expected)) throw new IllegalStateException("fixture Query changed");
        }


        @Override
        public void lockSelectedQuery(SecurityContext context, BiPublishedQuery expected,
                io.saasforge.bi.application.common.BiDependencySelection selection) {
            if (selection != io.saasforge.bi.application.common.BiDependencySelection.CURRENT) {
                throw new AssertionError("Native pinned publication is outside this runtime fixture");
            }
            lockPublishedQuery(context, expected);
        }

        @Override
        public BiPublishedQuery resolveSelectedQuery(SecurityContext context, Long versionId,
                io.saasforge.bi.application.common.BiDependencySelection selection) {
            if (selection != io.saasforge.bi.application.common.BiDependencySelection.CURRENT) {
                throw new AssertionError("Native pinned publication is outside this runtime fixture");
            }
            return resolvePublishedQuery(context, versionId);
        }

        @Override
        public BiPublishedQuery resolvePublishedQuery(SecurityContext context, Long versionId) {
            return listCatalog(context).stream()
                    .filter(query -> query.queryVersionId().equals(versionId))
                    .findFirst()
                    .orElseThrow(() -> new BiRuntimeException(
                            "BI_DEPENDENCY_UNAVAILABLE", "Query fixture is missing"));
        }

        @Override
        public BiDatasetExecutionStamp resolveReleaseExecutionStamp(
                SecurityContext context, Long bindingId, Long queryVersionId, boolean validationOnly
        ) {
            throw new AssertionError("Release bindings are outside this fixture");
        }

        @Override
        public BiPublishedQuery resolveInstalledQuery(
                SecurityContext context, io.saasforge.metadata.installation.NativeInstallationReference installation, Long queryVersionId, io.saasforge.metadata.installation.NativeExecutionFence fence
        ) {
            throw new AssertionError("Installed queries are outside this fixture");
        }

        private final Set<Long> revokedTenants = ConcurrentHashMap.newKeySet();
        private final Set<Long> dependencyUnavailable = ConcurrentHashMap.newKeySet();
        private final Set<Long> securityRevoked = ConcurrentHashMap.newKeySet();
        private final AtomicInteger executeCount = new AtomicInteger();

        @Override
        public List<BiPublishedQuery> listCatalog(SecurityContext context) {
            return List.of(query(QUERY_VERSION_ID), query(QUERY_VERSION_ID + 1),
                    query(QUERY_VERSION_ID + 2), query(QUERY_VERSION_ID + 3));
        }

        @Override
        public BiDatasetExecutionStamp resolveExecutionStamp(
                SecurityContext context,
                Long queryVersionId
        ) {
            if (revokedTenants.contains(context.tenantId())) {
                throw new BiRuntimeException("BI_DATA_SCOPE_DENIED", "Data scope denied");
            }
            if (securityRevoked.contains(queryVersionId)) {
                throw new BiRuntimeException("BI_SECURITY_REVOKED", "Security revoked");
            }
            if (dependencyUnavailable.contains(queryVersionId)) {
                throw new BiRuntimeException(
                        "BI_DEPENDENCY_UNAVAILABLE", "Dependency unavailable");
            }
            return new BiDatasetExecutionStamp(digest(
                    "stamp", queryVersionId, context.tenantId(), canonicalScopes(context)));
        }

        @Override
        public BiDatasetQueryResult execute(
                SecurityContext context,
                BiDatasetQueryRequest request,
                BiDatasetExecutionStamp expectedStamp
        ) {
            executeCount.incrementAndGet();
            String marker = "tenant=" + context.tenantId() + ";scope=" + canonicalScopes(context);
            LinkedHashMap<String, BiScalar> values = new LinkedHashMap<>();
            values.put("marker", new BiScalar(BiScalarType.STRING, marker));
            values.put("amount", new BiScalar(BiScalarType.DECIMAL, BigDecimal.ONE));
            return new BiDatasetQueryResult(
                    List.of("marker", "amount"),
                    List.of(new BiDatasetRow(values)),
                    NOW);
        }

        private void revokeTenant(Long tenantId) {
            revokedTenants.add(tenantId);
        }

        private void markDependencyUnavailable(Long queryVersionId) {
            dependencyUnavailable.add(queryVersionId);
        }

        private void clearDependencyUnavailable(Long queryVersionId) {
            dependencyUnavailable.remove(queryVersionId);
        }

        private void markSecurityRevoked(Long queryVersionId) {
            securityRevoked.add(queryVersionId);
        }

        private int executeCount() {
            return executeCount.get();
        }

        private static String canonicalScopes(SecurityContext context) {
            List<SecurityDataScope> relevant = context.dataScopes().stream()
                    .filter(scope -> "orders".equals(scope.resourceCode()))
                    .toList();
            if (relevant.stream().anyMatch(scope -> scope.scopeType() == DataScopeType.ALL)) {
                return "ALL";
            }
            List<String> labels = new ArrayList<>();
            relevant.stream()
                    .sorted(Comparator
                            .comparing(SecurityDataScope::resourceCode)
                            .thenComparing(scope -> scope.scopeType().name())
                            .thenComparing(scope -> scope.bindingId() == null
                                    ? "" : scope.bindingId()))
                    .forEach(scope -> labels.add(scope.scopeType().name() + ":"
                            + scope.bindingId()));
            return String.join("|", new LinkedHashSet<>(labels));
        }
    }
}
