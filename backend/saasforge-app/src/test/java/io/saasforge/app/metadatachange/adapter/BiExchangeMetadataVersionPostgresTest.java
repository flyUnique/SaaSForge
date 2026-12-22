package io.saasforge.app.metadatachange.adapter;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatachange.config.BiMetadataVersionConfiguration;
import io.saasforge.app.metadatachange.config.ExchangeMetadataVersionConfiguration;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.autoconfigure.BiPersistenceAutoConfiguration;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.autoconfigure.DataExchangePersistenceAutoConfiguration;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class BiExchangeMetadataVersionPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static PooledDataSource dataSource;
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    static final String HASH = "a".repeat(64);

    @BeforeAll static void setup() throws Exception {
        dataSource = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(dataSource);
        for (long app : List.of(2L, 3L)) for (long tenant : List.of(9L, 10L)) {
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(dataSource, app, tenant);
        }
        jdbc = new JdbcTemplate(dataSource);
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }
    ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MybatisPlusAutoConfiguration.class,
                BiPersistenceAutoConfiguration.class, DataExchangePersistenceAutoConfiguration.class,
                MetadataChangePersistenceAutoConfiguration.class, MetadataChangeRuntimeAutoConfiguration.class,
                BiMetadataVersionConfiguration.class, ExchangeMetadataVersionConfiguration.class))
                .withBean(DataSource.class, () -> dataSource)
                .withBean(ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .withBean(Clock.class, Clock::systemUTC);
    }
    static SecurityContext caller(long app, long tenant, boolean superAdmin, Set<String> permissions) {
        return new SecurityContext(new TenantContext(tenant, "t", "ADMIN", "Tenant", 1), new AppContext(app, "app", "App", 1),
                Set.of(tenant), new SecurityActor(PrincipalType.SYS_USER, 1L, "Editor", "INTERNAL"),
                superAdmin ? Set.of("SUPER_ADMIN") : Set.of(), permissions, List.of(), null,
                Set.of(), Set.of(), "test", AuthenticationMethod.BEARER, 55L);
    }
    static MetadataIdentity identity(long app, Long tenant, String type, long parent) {
        return new MetadataIdentity(tenant == null ? MetadataScope.APP : MetadataScope.TENANT, app, tenant, type, Long.toString(parent));
    }
    static void history(MetadataRevisionReader reader, SecurityContext context, MetadataIdentity identity, long firstVersion) {
        var first = reader.list(context, identity, 1, 2);
        assertThat(first.total()).isEqualTo(3);
        assertThat(first.items()).extracting(MetadataRevision::id).containsExactly(firstVersion + 2, firstVersion + 1);
        assertThat(first.currentRevisionId()).isEqualTo(firstVersion + 2);
        var second = reader.list(context, identity, 2, 2);
        assertThat(second.items()).extracting(MetadataRevision::id).containsExactly(firstVersion);
        assertThat(second.total()).isEqualTo(3);
        assertThat(second.currentRevisionId()).isEqualTo(firstVersion + 2);
        assertThat(reader.getDetail(context, identity, firstVersion).revision().id()).isEqualTo(firstVersion);
        assertThat(reader.compare(context, identity, firstVersion, firstVersion + 2)).isNotNull();
        assertThatThrownBy(() -> reader.get(context, identity, firstVersion + 1000000)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> reader.compare(context, identity, firstVersion, firstVersion + 1000000)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> reader.list(caller(context.appId(), context.tenantId(), false, Set.of()), identity, 1, 2))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> reader.list(caller(context.appId() == 2L ? 3L : 2L, context.tenantId(), true, Set.of()), identity, 1, 2))
                .isInstanceOf(RuntimeException.class);
    }

    @Test void biHistoryPagesAllFiveNativeSourcesAndRejectsOtherAppsParentsAndPermissions() {
        runner().run(c -> {
            assertThat(c).hasNotFailed();
            var datasets = c.getBean(BiDatasetRepository.class);
            var semantics = c.getBean(BiSemanticRepository.class);
            var charts = c.getBean(BiChartRepository.class);
            var dashboards = c.getBean(BiDashboardRepository.class);
            var reader = c.getBean(MetadataRevisionReader.class);
            for (long app : List.of(2L, 3L)) {
                long base = app * 100000;
                tx.executeWithoutResult(status -> {
                    datasets.insert(BiDataset.create(base, app, "HISTORY", "History", null, 1L, NOW));
                    semantics.insertDimension(BiDimension.create(base + 10, app, base, "HISTORY", "History", null, 1L, NOW));
                    semantics.insertMetric(BiMetric.create(base + 20, app, base, "HISTORY", "History", null, 1L, NOW));
                    charts.insert(BiChart.create(base + 30, app, "HISTORY", "History", null, 1L, NOW));
                    dashboards.insert(BiDashboard.create(base + 40, app, "HISTORY", "History", null, 1L, NOW));
                    for (int n = 1; n <= 3; n++) {
                        var query = new BiPublishedQuery(101L, "query", 102L, 1, HASH, 103L, 104L, HASH, "{}", "[{\"name\":\"amount\",\"type\":\"number\"}]", 100, 10,
                                "bi:dataset", BiDataScopeEnforcement.SQL_GUARD, HASH);
                        var dataset = BiDatasetVersion.draft(base + 100 + n, app, base, n, query, List.of(), 100, 10, 60, 1L, NOW);
                        dataset = dataset.withValidation(new BiValidationResult(true, dataset.contentDigest(), List.of(), NOW), 7L, NOW);
                        datasets.insertDraftAggregate(dataset);
                        var dimension = BiDimensionVersion.draft(base + 200 + n, app, base + 10, n, base, base + 101,
                                "category", DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(), null,
                                TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ), null, null, null, 1L, NOW);
                        dimension = dimension.withValidation(new BiValidationResult(true, dimension.contentDigest(), List.of(), NOW), 7L, NOW);
                        semantics.insertDimensionDraft(dimension);
                        var metric = BiMetricVersion.draft(base + 300 + n, app, base + 20, n, base, base + 101, "amount",
                                MetricAggregation.SUM, DimensionValueType.DECIMAL, null, null, MetricEmptyValuePolicy.ZERO, 1L, NOW);
                        metric = metric.withValidation(new BiValidationResult(true, metric.contentDigest(), List.of(), NOW), 7L, NOW);
                        semantics.insertMetricDraft(metric);
                        var chart = BiChartVersion.draft(base + 400 + n, app, base + 30, n, base + 101, BiChartType.KPI,
                                List.of(), List.of(), null, null, new BiChartStyle(false, false, false, List.of(), null), 1L, NOW);
                        chart = chart.withValidation(new BiValidationResult(true, chart.contentDigest(), List.of(), NOW), 7L, NOW);
                        charts.insertDraftAggregate(chart);
                        var dashboard = BiDashboardVersion.draft(base + 500 + n, app, base + 40, n, "Version " + n, null, null, null,
                                DashboardLayout.standard(), List.of(), List.of(), List.of(), 1L, NOW);
                        dashboard = dashboard.withValidation(new BiValidationResult(true, dashboard.contentDigest(), List.of(), NOW), 7L, NOW);
                        dashboards.insertDraftAggregate(dashboard);
                        if (n < 3) {
                            assertThat(datasets.publish(app, base, dataset.publish(1L, NOW), n == 1 ? null : base + 100 + n - 1, n - 1)).isTrue();
                            assertThat(semantics.publishDimension(app, base + 10, dimension.publish(1L, NOW), n == 1 ? null : base + 200 + n - 1, n - 1)).isTrue();
                            assertThat(semantics.publishMetric(app, base + 20, metric.publish(1L, NOW), n == 1 ? null : base + 300 + n - 1, n - 1)).isTrue();
                            assertThat(charts.publish(app, base + 30, chart.publish(1L, NOW), n == 1 ? null : base + 400 + n - 1, n - 1)).isTrue();
                            assertThat(dashboards.publish(app, base + 40, dashboard.publish(1L, NOW), n == 1 ? null : base + 500 + n - 1, n - 1)).isTrue();
                        }
                    }
                });
                int index = 0;
                for (String type : List.of("BI_DATASET", "BI_DIMENSION", "BI_METRIC", "BI_CHART", "BI_DASHBOARD")) {
                    var id = identity(app, null, type, base + index * 10);
                    history(reader, caller(app, 9, true, Set.of()), id, base + (index + 1) * 100 + 1);
                    var revision = reader.get(caller(app, 9, true, Set.of()), id,
                            base + (index + 1) * 100 + 1);
                    assertThat(revision.changedBy()).isEqualTo(1L);
                    assertThat(revision.changedAt()).isEqualTo(NOW);
                    long other = (app == 2 ? 3 : 2) * 100000 + (index + 1) * 100 + 1;
                    assertThatThrownBy(() -> reader.get(caller(app, 9, true, Set.of()), id, other)).isInstanceOf(RuntimeException.class);
                    index++;
                }
            }
        });
    }

    @Test void exchangeHistoryUsesExactOwnerInsteadOfRuntimeVisibilityAndHidesCredentials() {
        runner().run(c -> {
            assertThat(c).hasNotFailed();
            var sources = c.getBean(ExchangeDataSourceRepository.class);
            var queries = c.getBean(ExchangeQueryRepository.class);
            var templates = c.getBean(ExchangeTemplateRepository.class);
            var reader = c.getBean(MetadataRevisionReader.class);
            for (long app : List.of(2L, 3L)) for (long owner : List.of(0L, 9L, 10L)) {
                Long tenant = owner == 0 ? null : owner;
                var scope = tenant == null ? MetadataScope.APP : MetadataScope.TENANT;
                long base = app * 1000000 + owner * 1000;
                tx.executeWithoutResult(status -> {
                    sources.saveDataSource(app, ExchangeDataSource.create(base, app, "history", scope, tenant, NOW));
                    queries.saveQuery(app, ExchangeQuery.create(base + 10, app, "history", scope, tenant, NOW));
                    templates.saveTemplate(app, ExchangeTemplate.create(base + 20, app, "history", ExchangeDirection.EXPORT, scope, tenant, NOW));
                    for (int n = 1; n <= 3; n++) {
                        var source = ExchangeDataSourceVersion.draft(base + 100 + n, base, n, ExchangeConfigSource.ONLINE,
                                "POSTGRESQL", CredentialMode.ENCRYPTED_DB, null, new io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope("secret-ciphertext", "secret-nonce", "test-key"), "{\"host\":\"localhost\"}", "{}",
                                TenantIsolationMode.SQL_GUARD, 1L, NOW);
                        sources.createVersion(app, source);
                        var query = ExchangeQueryVersion.draft(base + 200 + n, base + 10, n, ExchangeConfigSource.ONLINE,
                                "select " + n, QueryDataScope.TENANT, base, base + 100 + n, source.contentDigest(), new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("bi:dataset", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, Set.of(io.saasforge.security.DataScopeType.ALL), List.of("public.history"), HASH, Set.of(), "first-phase-v1"), "{}", "[]", 100, 10, 1L, NOW);
                        queries.createVersion(app, query);
                        var template = ExchangeTemplateVersion.draft(base + 300 + n, base + 20, n, ExchangeConfigSource.ONLINE,
                                ExchangeProcessingMode.DIRECT_WRITE, null, base + 200 + n, null, null, null, "{}", 100, 10, 1L, NOW);
                        templates.createVersion(app, template);
                    }
                });
                long currentTenant = owner == 0 ? 9 : owner;
                int index = 0;
                for (String type : List.of("EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY", "EXCHANGE_TEMPLATE")) {
                    var id = identity(app, tenant, type, base + index * 10);
                    history(reader, caller(app, currentTenant, true, Set.of()), id, base + (index + 1) * 100 + 1);
                    var revision = reader.get(caller(app, currentTenant, true, Set.of()), id, base + (index + 1) * 100 + 1);
                    String permission = "data-exchange:" + (index == 0 ? "data-source" : index == 1 ? "query" : "template") + ":read";
                    long nativeId = base + (index + 1) * 100 + 1;
                    for (var dataScope : java.util.Arrays.asList(null, io.saasforge.security.DataScopeType.SELF)) {
                        var denied = NativeOwnedHistoryPostgresTest.restricted(app, currentTenant, permission, dataScope);
                        assertThatThrownBy(() -> reader.list(denied, id, 1, 2)).isInstanceOf(RuntimeException.class);
                        assertThatThrownBy(() -> reader.get(denied, id, nativeId)).isInstanceOf(RuntimeException.class);
                        assertThatThrownBy(() -> reader.compare(denied, id, nativeId, nativeId + 1)).isInstanceOf(RuntimeException.class);
                    }
                    if (owner != 0) assertThat(reader.get(NativeOwnedHistoryPostgresTest.restricted(app, currentTenant, permission, io.saasforge.security.DataScopeType.ALL), id, nativeId)).isNotNull();
                    assertThat(revision.snapshot().canonicalJson()).doesNotContain("credentialEnvelope", "secret", "nonce");
                    assertThat(revision.changedAt()).isNull();
                    assertThat(revision.changedBy()).isEqualTo(1L);
                    var wrongOwner = identity(app, owner == 0 ? 9L : null, type, base + index * 10);
                    assertThatThrownBy(() -> reader.list(caller(app, currentTenant, true, Set.of()), wrongOwner, 1, 2)).isInstanceOf(RuntimeException.class);
                    index++;
                }
                assertThat(sources.countExactVersions(app, tenant, base)).isEqualTo(3);
                assertThat(sources.countExactVersions(app == 2 ? 3L : 2L, tenant, base)).isZero();
                assertThat(sources.countExactVersions(app, owner == 0 ? 9L : null, base)).isZero();
                assertThat(sources.findExactVersion(app, tenant, base + 10, base + 101)).isEmpty();
            }
        });
    }
}
