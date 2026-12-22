package io.saasforge.reporting.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartDimensionBindingEntity;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMetricBindingEntity;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterBindingEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardWidgetEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetEntityConverter;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiDimensionVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiSemanticEntityConverter;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartSort;
import io.saasforge.bi.domain.chart.BiChartSortTarget;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.chart.BiNullOrder;
import io.saasforge.bi.domain.chart.BiSortDirection;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.dataset.DatasetParameterBindingType;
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
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.MybatisBiDatasetRepository;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiSemanticMapper;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.MybatisBiSemanticRepository;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricMapper;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiDimensionVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiDimensionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricEntity;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartDimensionBindingMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartEntity;
import io.saasforge.bi.adapter.persistence.mybatis.chart.MybatisBiChartRepository;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMetricBindingMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterBindingMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.MybatisBiDashboardRepository;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardEntity;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardWidgetMapper;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionMapper;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import java.time.ZoneId;
import java.util.Locale;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceVersionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateVersionMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceTenantGrantMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateMapper;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeQueryRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeDataSourceRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.MybatisExchangeTemplateRepository;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryEntityConverter;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceEntityConverter;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateEntityConverter;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryEntity;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceEntity;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateEntity;
import io.saasforge.dataexchange.adapter.persistence.mybatis.QueryVersionEntity;
import io.saasforge.dataexchange.adapter.persistence.mybatis.DataSourceVersionEntity;
import io.saasforge.dataexchange.adapter.persistence.mybatis.TemplateVersionEntity;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.RowBounds;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportPlanLayer;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.sql.Connection;
import java.sql.Statement;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@Testcontainers(disabledWithoutDocker = true)
class DataMetadataNativeCachePostgresTest {
    private final Clock clock = Clock.systemUTC();
    private final CacheLoadCoordinator loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2));
    private CacheMode mode = CacheMode.LOCAL;
    private final CaffeineCacheLayer local = new CaffeineCacheLayer(clock, 1048576);
    private final NativeMetadataContentCache cache = new NativeMetadataContentCache(new DefaultCacheGateway("test",
            (scene, scope) -> new ResolvedCachePolicy(mode == CacheMode.OFF ? CachePolicy.off()
                    : new CachePolicy(mode, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO,
                            100, 1048576, 262144, true), mode.name()),
            local, null, loads, new SpringCacheReadGuard(), clock));

    @Container private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static SqlSessionFactory factory;
    private static final BodySqlCounter SQL = new BodySqlCounter();
    private static final Instant CREATED_AT = Instant.parse("2026-08-11T00:00:00Z");
    private static final Instant PUBLISHED_AT = CREATED_AT.plusSeconds(60);
    private static final Instant VALIDATED_AT = CREATED_AT.plusSeconds(30);
    private static final String DIGEST = "a".repeat(64);
    private static final String SHA256 = DIGEST;
    private static final Long OPERATOR_ID = 7L;
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private SqlSession session;

    @BeforeAll static void schema() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), source));
        config.addInterceptor(SQL);
        Class<?>[] entities = {ReportVersionEntity.class, BiDatasetVersionEntity.class, BiDimensionVersionEntity.class,
                BiMetricVersionEntity.class, BiChartVersionEntity.class, BiChartDimensionBindingEntity.class,
                BiChartMetricBindingEntity.class, BiDashboardVersionEntity.class, BiDashboardWidgetEntity.class,
                BiDashboardFilterEntity.class, BiDashboardFilterBindingEntity.class, QueryVersionEntity.class,
                DataSourceVersionEntity.class, TemplateVersionEntity.class, QueryEntity.class, DataSourceEntity.class, TemplateEntity.class, BiDatasetEntity.class, BiDimensionEntity.class, BiMetricEntity.class, BiChartEntity.class, BiDashboardEntity.class};
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            for (Class<?> entity : entities) createTable(statement, entity);
            statement.execute("create table bi_dimension_version_seal (app_id bigint, installation_id bigint, dimension_id bigint, dimension_version_id bigint, plan_revision bigint, material_digest text, portable_content jsonb)");
            statement.execute("create table report_version_seal (app_id bigint, installation_id bigint, report_definition_id bigint, report_version_id bigint, plan_revision bigint, material_digest text, parent_content jsonb, installed_digest text, sealed_by bigint, sealed_at timestamptz)");
            statement.execute("create table exchange_data_source_tenant_grant (id bigint primary key, data_source_id bigint, tenant_id bigint)");
        }
        Class<?>[] mappers = {ReportVersionMapper.class, BiDatasetVersionMapper.class, BiDimensionVersionMapper.class,
                BiMetricVersionMapper.class, BiChartVersionMapper.class, BiChartDimensionBindingMapper.class,
                BiChartMetricBindingMapper.class, BiDashboardVersionMapper.class, BiDashboardWidgetMapper.class,
                BiDashboardFilterMapper.class, BiDashboardFilterBindingMapper.class, QueryVersionMapper.class,
                DataSourceVersionMapper.class, TemplateVersionMapper.class, QueryMapper.class, DataSourceMapper.class, TemplateMapper.class, BiDatasetMapper.class, BiSemanticMapper.class, BiMetricMapper.class, BiChartMapper.class, BiDashboardMapper.class};
        for (Class<?> mapper : mappers) config.addMapper(mapper);
        factory = new MybatisSqlSessionFactoryBuilder().build(config);
    }

    private static void createTable(Statement statement, Class<?> entity) throws Exception {
        TableName annotation = entity.getAnnotation(TableName.class);
        String table = annotation == null ? "report_version" : annotation.value();
        var columns = new ArrayList<String>();
        for (Class<?> type = entity; type != null && type != Object.class; type = type.getSuperclass()) {
            for (var field : type.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
                TableField mapping = field.getAnnotation(TableField.class);
                if (mapping != null && !mapping.exist()) continue;
                String column = mapping != null && !mapping.value().isBlank() ? mapping.value()
                        : field.getName().replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
                boolean json = mapping != null && mapping.typeHandler() == io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler.class
                        || column.endsWith("_json");
                Class<?> javaType = field.getType();
                String sqlType = json ? "jsonb" : javaType == Long.class || javaType == long.class ? "bigint"
                        : javaType == int.class || javaType == Integer.class ? "integer"
                        : javaType == boolean.class ? "boolean" : javaType == Instant.class ? "timestamptz" : "text";
                columns.add(column + " " + sqlType + (column.equals("id") ? " primary key" : ""));
            }
        }
        statement.execute("create table " + table + " (" + String.join(",", columns) + ")");
    }

    @BeforeEach void open() throws Exception {
        try (var connection = factory.getConfiguration().getEnvironment().getDataSource().getConnection(); var statement=connection.createStatement()) {
            var tables = List.of("bi_dataset", "bi_dimension", "bi_metric", "bi_chart", "bi_dashboard", "bi_dimension_version_seal", "report_version_seal", "report_version", "bi_dataset_version", "bi_dimension_version", "bi_metric_version", "bi_chart_version",
                    "bi_chart_dimension_binding", "bi_chart_metric_binding", "bi_dashboard_version", "bi_dashboard_widget", "bi_dashboard_filter",
                    "bi_dashboard_filter_binding", "exchange_query_version", "exchange_data_source_version", "exchange_template_version", "exchange_query", "exchange_data_source", "exchange_template", "exchange_data_source_tenant_grant");
            statement.execute("truncate " + String.join(",",tables));
        }
        SQL.counts.clear(); SQL.lockStatements = 0; SQL.afterDimensionRead = null; SQL.expectedThread = null; SQL.expectedConnection = null; session = factory.openSession(true);
    }
    @AfterEach void close() { if(session!=null) session.close(); loads.close(); SQL.afterDimensionRead = null; SQL.expectedThread = null; SQL.expectedConnection = null; TransactionSynchronizationManager.clear(); }

    @Test void reportingNativeSqlActuallySkipsDefinitionOnSecondRead() {
        var converter = new ReportDefinitionPersistenceMapper(new ReportCanonicalJson());
        var mapper = session.getMapper(ReportVersionMapper.class);
        var payload = new ReportDefinitionPayload(1,"Sales",List.of(),List.of(),new ReportWorkbook(List.of()),List.of(),
                new ReportPresentation(ReportViewType.WORKBOOK,null),ZoneId.of("UTC"),Locale.ROOT);
        mapper.insert(converter.toEntity(ReportVersion.draft(200L,1L,100L,1,payload,DIGEST,7L,CREATED_AT)));
        var repository = new MybatisReportVersionRepository(mapper,converter,cache);
        try { SQL.expectedConnection = session.getConnection(); } catch(Exception error) { throw new AssertionError(error); }
        SQL.expectedThread = Thread.currentThread();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        assertThat(repository.findById(1L,200L).orElseThrow().payload()).isEqualTo(payload);
        SQL.expectedThread = null; SQL.expectedConnection = null; TransactionSynchronizationManager.clear();
        assertThat(repository.findById(1L,200L).orElseThrow().payload()).isEqualTo(payload);
        assertThat(SQL.count("findExactBodies")).isEqualTo(1);
        assertThat(SQL.count("findByIdDescriptor")).isEqualTo(2);
        mode=CacheMode.OFF; repository.findById(1L,200L); assertThat(SQL.count("findById")).isEqualTo(1);
        mode=CacheMode.LOCAL;
        try {
            session.getConnection().setAutoCommit(false);
            try(var statement=session.getConnection().createStatement()) {
                statement.execute("update report_version set definition_json=jsonb_set(definition_json,'{title}','\"Rollback\"'), version_no=version_no+1 where id=200");
            }
            TransactionSynchronizationManager.setActualTransactionActive(true);
            assertThat(repository.findById(1L,200L).orElseThrow().payload().title()).isEqualTo("Rollback");
            session.getConnection().rollback();
            TransactionSynchronizationManager.clear(); session.getConnection().setAutoCommit(true);
            assertThat(repository.findById(1L,200L).orElseThrow().payload()).isEqualTo(payload);
            assertThat(SQL.count("findExactBodies")).isEqualTo(1);
        } catch(Exception error) { throw new AssertionError(error); }

    }

    enum ReportReadPath { BY_REVISION, CURRENT_DRAFT, INSTALLED }

    static Stream<Arguments> reportSessionIsolationCases() {
        return java.util.Arrays.stream(ReportReadPath.values()).flatMap(path -> Stream.of(
                Arguments.of(path, TransactionDefinition.ISOLATION_READ_COMMITTED, CacheMode.LOCAL),
                Arguments.of(path, TransactionDefinition.ISOLATION_REPEATABLE_READ, CacheMode.LOCAL),
                Arguments.of(path, TransactionDefinition.ISOLATION_READ_COMMITTED, CacheMode.OFF),
                Arguments.of(path, TransactionDefinition.ISOLATION_REPEATABLE_READ, CacheMode.OFF)));
    }

    @ParameterizedTest
    @MethodSource("reportSessionIsolationCases")
    void reportWarmDescriptorHonorsCommittedChangesAndDatabaseSnapshot(
            ReportReadPath path, int isolation, CacheMode selectedMode
    ) throws Exception {
        mode = selectedMode;
        assertThat(factory.getConfiguration().getLocalCacheScope())
                .isEqualTo(org.apache.ibatis.session.LocalCacheScope.SESSION);
        var canonical = new ReportCanonicalJson();
        var converter = new ReportDefinitionPersistenceMapper(canonical);
        var payload = new ReportDefinitionPayload(1, "Original", List.of(), List.of(),
                new ReportWorkbook(List.of()), List.of(), new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"), Locale.ROOT);
        ReportVersion version;
        if (path == ReportReadPath.INSTALLED) {
            var plan = new CompiledReportPlan("report-compiler-v1", 1, canonical.tree(payload), Map.of(),
                    List.of(new ReportPlanLayer(List.of())), List.of(), DIGEST, "b".repeat(64));
            version = ReportVersion.sealed(200L, 1L, 100L, 1, payload, DIGEST,
                    new ReportCompilationResult(plan, DIGEST, "b".repeat(64), List.of(), List.of()),
                    "c".repeat(64), 7L, CREATED_AT);
        } else {
            version = ReportVersion.draft(200L, 1L, 100L, 1, payload, DIGEST, 7L, CREATED_AT);
        }
        session.getMapper(ReportVersionMapper.class).insert(converter.toEntity(version));
        var source = factory.getConfiguration().getEnvironment().getDataSource();
        if (path == ReportReadPath.INSTALLED) {
            try (var writer = source.getConnection(); var statement = writer.createStatement()) {
                statement.execute("insert into report_version_seal(app_id,installation_id,report_definition_id,report_version_id,plan_revision,material_digest,parent_content) values(1,300,100,200,1,'material','{}'::jsonb)");
            }
        }
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.setReadOnly(true);
        transaction.setIsolationLevel(isolation);
        transaction.executeWithoutResult(status -> {
            try (var reader = factory.openSession()) {
                Connection connection = reader.getConnection();
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
                assertThat(connection.getAutoCommit()).isFalse();
                assertThat(connection.isReadOnly()).isTrue();
                assertThat(connection.getTransactionIsolation()).isEqualTo(isolation);
                SQL.expectedThread = Thread.currentThread(); SQL.expectedConnection = connection;
                var repository = new MybatisReportVersionRepository(reader.getMapper(ReportVersionMapper.class), converter, cache);
                Supplier<Optional<ReportVersion>> read = switch (path) {
                    case BY_REVISION -> () -> repository.findByRevision(1L, 100L, 1);
                    case CURRENT_DRAFT -> () -> repository.findCurrentDraft(1L, 100L);
                    case INSTALLED -> () -> repository.findInstalled(1L, 300L, 200L);
                };
                assertThat(read.get().orElseThrow().payload().title()).isEqualTo("Original");
                assertThat(read.get().orElseThrow().payload().title()).isEqualTo("Original");
                assertThat(SQL.count("findExactBodies")).isEqualTo(mode == CacheMode.OFF ? 0 : 1);
                try (var writer = source.getConnection(); var statement = writer.createStatement()) {
                    assertThat(writer).isNotSameAs(connection);
                    assertThat(writer.getAutoCommit()).isTrue();
                    if (path == ReportReadPath.INSTALLED) {
                        statement.execute("delete from report_version_seal where app_id=1 and report_version_id=200");
                    } else {
                        statement.execute("update report_version set definition_json=jsonb_set(definition_json,'{title}','\"Committed\"'),version_no=version_no+1,updated_by=8 where app_id=1 and id=200");
                    }
                }
                Optional<ReportVersion> third = read.get();
                if (isolation == TransactionDefinition.ISOLATION_REPEATABLE_READ) {
                    assertThat(third.orElseThrow().payload().title()).isEqualTo("Original");
                    assertThat(third.orElseThrow().audit().updatedBy()).isEqualTo(7L);
                    assertThat(SQL.count("findExactBodies")).isEqualTo(mode == CacheMode.OFF ? 0 : 1);
                } else if (path == ReportReadPath.INSTALLED) {
                    assertThat(third).isEmpty();
                    assertThat(SQL.count("findExactBodies")).isEqualTo(mode == CacheMode.OFF ? 0 : 1);
                } else {
                    assertThat(third.orElseThrow().payload().title()).isEqualTo("Committed");
                    assertThat(third.orElseThrow().audit().updatedBy()).isEqualTo(8L);
                    assertThat(third.orElseThrow().versionNo()).isEqualTo(1);
                    assertThat(SQL.count("findExactBodies")).isEqualTo(mode == CacheMode.OFF ? 0 : 2);
                }
            } catch (Exception error) {
                throw new AssertionError(error);
            } finally {
                SQL.expectedThread = null; SQL.expectedConnection = null;
            }
        });
    }

    static Stream<Integer> nativeIsolationCases() {
        return Stream.of(TransactionDefinition.ISOLATION_READ_COMMITTED,
                TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    static Stream<org.junit.jupiter.params.provider.Arguments> nativeHelperIsolationCases() {
        return nativeIsolationCases().flatMap(isolation -> Stream.of(true, false)
                .map(helper -> org.junit.jupiter.params.provider.Arguments.of(isolation, helper)));
    }

    @FunctionalInterface
    interface SessionRead { void run(SqlSession reader) throws Exception; }

    private void readTransaction(int isolation, SessionRead action) {
        var source = factory.getConfiguration().getEnvironment().getDataSource();
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.setReadOnly(true); transaction.setIsolationLevel(isolation);
        transaction.executeWithoutResult(status -> {
            try (var reader = factory.openSession()) {
                assertThat(factory.getConfiguration().getLocalCacheScope()).isEqualTo(org.apache.ibatis.session.LocalCacheScope.SESSION);
                assertThat(reader.getConnection().isReadOnly()).isTrue();
                assertThat(reader.getConnection().getAutoCommit()).isFalse();
                assertThat(reader.getConnection().getTransactionIsolation()).isEqualTo(isolation);
                SQL.expectedThread = Thread.currentThread(); SQL.expectedConnection = reader.getConnection();
                action.run(reader);
            } catch (Exception error) { throw new AssertionError(error); }
            finally { SQL.expectedThread = null; SQL.expectedConnection = null; }
        });
    }

    private void committedWriter(String sql, Object... parameters) throws Exception {
        var source = factory.getConfiguration().getEnvironment().getDataSource();
        try (var writer = source.getConnection(); var statement = writer.prepareStatement(sql)) {
            assertThat(writer).isNotSameAs(SQL.expectedConnection);
            assertThat(writer.getAutoCommit()).isTrue();
            for (int index = 0; index < parameters.length; index++) statement.setObject(index + 1, parameters[index]);
            statement.executeUpdate();
        }
    }

    private BiChartVersion seedChart() {
        var chart = BiChartVersion.draft(611L, 1L, 601L, 1, 111L, BiChartType.LINE,
                List.of(new BiChartDimensionBinding(411L, BiChartDimensionRole.CATEGORY, 0, TimeGranularity.DAY)),
                List.of(new BiChartMetricBinding(511L, BiChartMetricRole.VALUE, 0)), null, null,
                BiChartStyle.defaults(), 7L, CREATED_AT);
        var converter = new BiChartEntityConverter(json);
        session.getMapper(BiChartVersionMapper.class).insert(converter.toEntity(chart));
        converter.toDimensionEntities(chart).forEach(session.getMapper(BiChartDimensionBindingMapper.class)::insert);
        converter.toMetricEntities(chart).forEach(session.getMapper(BiChartMetricBindingMapper.class)::insert);
        return chart;
    }

    private MybatisBiChartRepository chartRepository(SqlSession reader) { return chartRepository(reader, true); }

    private MybatisBiChartRepository chartRepository(SqlSession reader, boolean helper) {
        return new MybatisBiChartRepository(reader.getMapper(BiChartMapper.class), reader.getMapper(BiChartVersionMapper.class),
                reader.getMapper(BiChartDimensionBindingMapper.class), reader.getMapper(BiChartMetricBindingMapper.class),
                new BiChartEntityConverter(json), factory.getConfiguration().getEnvironment().getDataSource(), helper ? cache : null);
    }

    @ParameterizedTest @MethodSource("nativeHelperIsolationCases")
    void offChartFullSourceAndChildrenHonorSessionDatabaseIsolation(int isolation, boolean helper) {
        mode = CacheMode.OFF; seedChart();
        readTransaction(isolation, reader -> {
            var repository = chartRepository(reader, helper);
            assertThat(repository.findPinnedAggregate(1L, 611L).orElseThrow().dimensionBindings().getFirst().timeGranularity()).isEqualTo(TimeGranularity.DAY);
            assertThat(repository.findPinnedAggregate(1L, 611L).orElseThrow().dimensionBindings().getFirst().timeGranularity()).isEqualTo(TimeGranularity.DAY);
            committedWriter("update bi_chart_dimension_binding set time_granularity='MONTH' where chart_version_id=611");
            committedWriter("update bi_chart_version set version_no=version_no+1,updated_by=8 where id=611");
            var third = repository.findPinnedAggregate(1L, 611L).orElseThrow();
            boolean latest = isolation == TransactionDefinition.ISOLATION_READ_COMMITTED;
            assertThat(third.dimensionBindings().getFirst().timeGranularity()).isEqualTo(latest ? TimeGranularity.MONTH : TimeGranularity.DAY);
            assertThat(third.versionNo()).isEqualTo(latest ? 1 : 0);
            assertThat(third.audit().updatedBy()).isEqualTo(latest ? 8L : 7L);
        });
    }

    @ParameterizedTest @MethodSource("nativeHelperIsolationCases")
    void offBiMissingParentThenDisabledThenCurrentHeadIsNeverSessionNegativeCached(int isolation, boolean helper) {
        mode = CacheMode.OFF;
        var chart = seedChart();
        var published = chart.withValidation(new BiValidationResult(true, chart.contentDigest(), List.of(), CREATED_AT), 7L, CREATED_AT).publish(7L, CREATED_AT);
        session.getMapper(BiChartVersionMapper.class).updateById(new BiChartEntityConverter(json).toEntity(published));
        readTransaction(isolation, reader -> {
            var repository = chartRepository(reader, helper);
            assertThat(repository.findCurrentPublishedAggregate(1L, 601L)).isEmpty();
            committedWriter("insert into bi_chart(id,app_id,chart_code,chart_name,enabled,created_by,updated_by,created_at,updated_at,version_no) values(601,1,'NATIVE_CHART','Native chart',false,7,7,'2026-08-11T00:00:00Z','2026-08-11T00:00:00Z',0)");
            assertThat(repository.findCurrentPublishedAggregate(1L, 601L)).isEmpty();
            committedWriter("update bi_chart set enabled=true,current_published_version_id=611,version_no=1 where id=601");
            if (isolation == TransactionDefinition.ISOLATION_READ_COMMITTED) {
                assertThat(repository.findCurrentPublishedAggregate(1L, 601L)).isPresent();
                assertThat(repository.find(1L, 601L).orElseThrow().enabled()).isTrue();
            } else assertThat(repository.findCurrentPublishedAggregate(1L, 601L)).isEmpty();
        });
    }

    @ParameterizedTest @MethodSource("nativeIsolationCases")
    void offBiInstalledSealWithdrawalHonorsSourceAndSnapshot(int isolation) throws Exception {
        mode = CacheMode.OFF;
        var dimension = BiDimensionVersion.draft(411L, 1L, 401L, 1, 101L, 111L, "created_at", DimensionValueType.DATETIME,
                DimensionSemanticType.TIME, List.of(TimeGranularity.DAY), "UTC", TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ), null, "yyyy-MM-dd", "ASC", 7L, CREATED_AT);
        dimension = dimension.seal(new BiValidationResult(true, dimension.contentDigest(), List.of(), CREATED_AT), 7L, CREATED_AT);
        session.getMapper(BiDimensionVersionMapper.class).insert(new BiSemanticEntityConverter(json).toEntity(dimension));
        committedWriter("insert into bi_dimension_version_seal(app_id,installation_id,dimension_id,dimension_version_id) values(1,300,401,411)");
        readTransaction(isolation, reader -> {
            var repository = new MybatisBiSemanticRepository(reader.getMapper(BiSemanticMapper.class), reader.getMapper(BiDimensionVersionMapper.class),
                    reader.getMapper(BiMetricMapper.class), reader.getMapper(BiMetricVersionMapper.class), new BiSemanticEntityConverter(json),
                    factory.getConfiguration().getEnvironment().getDataSource(), cache);
            assertThat(repository.findInstalledDimension(1L, 300L, 411L)).isPresent();
            assertThat(repository.findInstalledDimension(1L, 300L, 411L)).isPresent();
            committedWriter("delete from bi_dimension_version_seal where dimension_version_id=411");
            assertThat(repository.findInstalledDimension(1L, 300L, 411L).isPresent())
                    .isEqualTo(isolation == TransactionDefinition.ISOLATION_REPEATABLE_READ);
        });
    }

    @ParameterizedTest @MethodSource("nativeIsolationCases")
    void offExchangeNativeFullSourceReloadsCommittedSqlAndKeepsRepeatableSnapshot(int isolation) throws Exception {
        mode = CacheMode.OFF;
        var original = queryVersion(); var converter = new QueryEntityConverter();
        session.getMapper(QueryVersionMapper.class).insert(converter.toEntity(original));
        committedWriter("insert into exchange_query(id,app_id,metadata_scope,tenant_id) values(2001,1,'TENANT',10)");
        var edited = original.editSql("select record_no from record_v2 where tenant_id=:tenantId", 8L, CREATED_AT.plusSeconds(1));
        readTransaction(isolation, reader -> {
            var repository = new MybatisExchangeQueryRepository(reader.getMapper(QueryMapper.class), reader.getMapper(QueryVersionMapper.class), cache);
            assertThat(repository.findVersion(1L, 10L, 2101L).orElseThrow()).isEqualTo(original);
            assertThat(repository.findVersion(1L, 10L, 2101L).orElseThrow()).isEqualTo(original);
            committedWriter("update exchange_query_version set query_sql=?,content_digest=?,last_edited_by=8 where id=2101", edited.sql(), edited.contentDigest());
            assertThat(repository.findVersion(1L, 10L, 2101L).orElseThrow()).isEqualTo(
                    isolation == TransactionDefinition.ISOLATION_READ_COMMITTED ? edited : original);
        });
    }

    @ParameterizedTest @MethodSource("nativeIsolationCases")
    void offExchangeMissingDisabledParentThenActiveCurrentPointerIsLive(int isolation) {
        mode = CacheMode.OFF;
        readTransaction(isolation, reader -> {
            var repository = new MybatisExchangeQueryRepository(reader.getMapper(QueryMapper.class), reader.getMapper(QueryVersionMapper.class), cache);
            assertThat(repository.findVisibleByCode(1L, 10L, "native_query")).isEmpty();
            committedWriter("insert into exchange_query(id,app_id,metadata_scope,tenant_id,query_code,enabled,created_at,updated_at,state_version) values(2001,1,'TENANT',10,'native_query',false,'2026-08-11T00:00:00Z','2026-08-11T00:00:00Z',0)");
            var disabled = repository.findVisibleByCode(1L, 10L, "native_query");
            if (isolation == TransactionDefinition.ISOLATION_READ_COMMITTED) assertThat(disabled.orElseThrow().enabled()).isFalse();
            else assertThat(disabled).isEmpty();
            committedWriter("update exchange_query set enabled=true,current_published_version_id=2101,state_version=1 where id=2001");
            var active = repository.findVisibleByCode(1L, 10L, "native_query");
            if (isolation == TransactionDefinition.ISOLATION_READ_COMMITTED) {
                assertThat(active.orElseThrow().enabled()).isTrue();
                assertThat(active.orElseThrow().currentPublishedVersionId()).isEqualTo(2101L);
            } else assertThat(active).isEmpty();
        });
    }

    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void repeatedBiLockAlwaysPreparesActualJdbcForUpdate(boolean helper) throws Exception {
        mode = CacheMode.OFF; seedChart();
        committedWriter("insert into bi_chart(id,app_id,chart_code,chart_name,enabled,created_by,updated_by,created_at,updated_at,version_no) values(601,1,'NATIVE_CHART','Native chart',false,7,7,'2026-08-11T00:00:00Z','2026-08-11T00:00:00Z',0)");
        var source = factory.getConfiguration().getEnvironment().getDataSource();
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(status -> {
            try (var reader = factory.openSession()) {
                var repository = chartRepository(reader, helper);
                assertThat(repository.lock(1L, 601L)).isPresent();
                assertThat(repository.lock(1L, 601L)).isPresent();
                assertThat(SQL.lockStatements).isEqualTo(2);
            }
        });
    }

    @Test void allFiveBiNativeSqlReadBodiesOnceAndWarmChildrenNeverRun() {
        var dc=new BiDatasetEntityConverter(json); var sc=new BiSemanticEntityConverter(json);
        var cc=new BiChartEntityConverter(json); var dbc=new BiDashboardEntityConverter(json);
        var dvm=session.getMapper(BiDatasetVersionMapper.class);
        var dimvm=session.getMapper(BiDimensionVersionMapper.class);var mvm=session.getMapper(BiMetricVersionMapper.class);
        var cvm=session.getMapper(BiChartVersionMapper.class);var dbvm=session.getMapper(BiDashboardVersionMapper.class);
        var dims=session.getMapper(BiChartDimensionBindingMapper.class);var mets=session.getMapper(BiChartMetricBindingMapper.class);
        var widgets=session.getMapper(BiDashboardWidgetMapper.class);var filters=session.getMapper(BiDashboardFilterMapper.class);
        var binds=session.getMapper(BiDashboardFilterBindingMapper.class);
        var dataset=draftDataset(null);dvm.insert(dc.toEntity(dataset));
        var dim=BiDimensionVersion.draft(411L,1L,401L,1,101L,111L,"created_at",DimensionValueType.DATETIME,DimensionSemanticType.TIME,
                List.of(TimeGranularity.DAY),"Asia/Hong_Kong",TemporalSemantics.ISO_V1,List.of(DimensionFilterOperator.EQ),null,"yyyy-MM-dd","ASC",7L,CREATED_AT);
        dimvm.insert(sc.toEntity(dim));
        var metric=BiMetricVersion.draft(511L,1L,501L,1,101L,111L,"amount",MetricAggregation.SUM,DimensionValueType.DECIMAL,"#,##0.00","HKD",MetricEmptyValuePolicy.ZERO,7L,CREATED_AT);
        mvm.insert(sc.toEntity(metric));
        var chart=BiChartVersion.draft(611L,1L,601L,1,111L,BiChartType.LINE,List.of(new BiChartDimensionBinding(411L,BiChartDimensionRole.CATEGORY,0,TimeGranularity.DAY)),
                List.of(new BiChartMetricBinding(511L,BiChartMetricRole.VALUE,0)),null,null,BiChartStyle.defaults(),7L,CREATED_AT);
        cvm.insert(cc.toEntity(chart));cc.toDimensionEntities(chart).forEach(dims::insert);cc.toMetricEntities(chart).forEach(mets::insert);
        var dashboard=dashboardVersion();dbvm.insert(dbc.toEntity(dashboard));var ws=dbc.toWidgetEntities(dashboard);var fs=dbc.toFilterEntities(dashboard);
        ws.forEach(widgets::insert);fs.forEach(filters::insert);dbc.toBindingEntities(dashboard,ws,fs,id->111L).forEach(binds::insert);
        var source=factory.getConfiguration().getEnvironment().getDataSource();
        var dr=new MybatisBiDatasetRepository(mock(BiDatasetMapper.class),dvm,dc,source,cache);
        var sr=new MybatisBiSemanticRepository(mock(BiSemanticMapper.class),dimvm,mock(BiMetricMapper.class),mvm,sc,source,cache);
        var cr=new MybatisBiChartRepository(mock(BiChartMapper.class),cvm,dims,mets,cc,source,cache);
        var dbr=new MybatisBiDashboardRepository(mock(BiDashboardMapper.class),dbvm,widgets,filters,binds,cvm,dbc,source,cache);
        for(int index=0;index<2;index++) {
            assertThat(dr.findPinnedAggregate(1L,111L).orElseThrow()).isEqualTo(dataset);
            assertThat(sr.findPinnedDimension(1L,411L).orElseThrow()).isEqualTo(dim);
            assertThat(sr.findPinnedMetric(1L,511L).orElseThrow()).isEqualTo(metric);
            assertThat(cr.findPinnedAggregate(1L,611L).orElseThrow()).isEqualTo(chart);
            assertThat(dbr.findPinnedAggregate(1L,711L).orElseThrow()).isEqualTo(dashboard);
        }
        assertThat(SQL.count("selectExactBodies")).isEqualTo(5);
        assertThat(SQL.count("selectExactDescriptors")).isEqualTo(2);
        assertThat(SQL.count("selectList")).isEqualTo(5);
        var nextDataset=dc.toEntity(dataset); nextDataset.setId(112L); dvm.insert(nextDataset);
        var nextDim=sc.toEntity(dim); nextDim.setId(412L); dimvm.insert(nextDim);
        var nextMetric=sc.toEntity(metric); nextMetric.setId(512L); mvm.insert(nextMetric);
        var nextChart=cc.toEntity(chart); nextChart.setId(612L); cvm.insert(nextChart);
        cc.toDimensionEntities(chart).forEach(child -> { child.setChartVersionId(612L); dims.insert(child); });
        cc.toMetricEntities(chart).forEach(child -> { child.setChartVersionId(612L); mets.insert(child); });
        var nextDashboard=dbc.toEntity(dashboard); nextDashboard.setId(712L); dbvm.insert(nextDashboard);
        var nextWidgets=dbc.toWidgetEntities(dashboard); nextWidgets.forEach(child -> { child.setDashboardVersionId(712L); widgets.insert(child); });
        var nextFilters=dbc.toFilterEntities(dashboard); nextFilters.forEach(child -> { child.setDashboardVersionId(712L); filters.insert(child); });
        dbc.toBindingEntities(dashboard,nextWidgets,nextFilters,id->111L).forEach(child -> { child.setDashboardVersionId(712L); binds.insert(child); });
        local.clear(); SQL.counts.clear();
        for(int index=0;index<2;index++) {
            assertThat(dr.findPinnedAggregates(1L,List.of(111L,112L))).hasSize(2);
            assertThat(sr.findPinnedDimensions(1L,List.of(411L,412L))).hasSize(2);
            assertThat(sr.findPinnedMetrics(1L,List.of(511L,512L))).hasSize(2);
            assertThat(cr.findPinnedAggregates(1L,List.of(611L,612L))).hasSize(2);
            assertThat(dbr.findPinnedAggregates(1L,List.of(711L,712L))).hasSize(2);
        }
        assertThat(SQL.count("selectDescriptors")).isEqualTo(10);
        assertThat(SQL.count("selectExactBodies")).isEqualTo(5);
        assertThat(SQL.count("selectList")).isEqualTo(5);
        local.clear(); SQL.counts.clear();
        SQL.afterDimensionRead = () -> {
            try(var connection=source.getConnection(); var statement=connection.createStatement()) {
                statement.execute("update bi_chart_dimension_binding set time_granularity='MONTH' where chart_version_id=611");
                statement.execute("update bi_chart_version set version_no=version_no+1 where id=611");
            } catch(Exception error) { throw new AssertionError(error); }
        };
        var raced=cr.findPinnedAggregate(1L,611L).orElseThrow();
        assertThat(raced.versionNo()).isEqualTo(1);
        assertThat(raced.dimensionBindings().getFirst().timeGranularity()).isEqualTo(TimeGranularity.MONTH);
        assertThat(SQL.count("selectExactBodies")).isEqualTo(2);
        assertThat(cr.findPinnedAggregate(1L,611L).orElseThrow()).isEqualTo(raced);
        assertThat(SQL.count("selectExactBodies")).isEqualTo(2);
        var definition=io.saasforge.bi.adapter.persistence.mybatis.BiNativeMetadataDefinitions.BI_CHART;
        var oldReference=definition.reference().apply(cc.toEntity(chart));
        var address=io.saasforge.cache.core.CacheAddress.of("test",definition.scene(),io.saasforge.cache.core.CacheDataScope.app(1L),oldReference,"LOCAL");
        var policy=new CachePolicy(CacheMode.LOCAL,Duration.ofSeconds(10),Duration.ofSeconds(30),Duration.ZERO,100,1048576,262144,true);
        assertThat(local.read(address,policy,Duration.ofSeconds(30)).entry()).isNull();

    }

    @Test void exchangeNativeDescriptorsPreserveActualOwnerAndExcludeSecretsFromCache() throws Exception {
        var qvm=session.getMapper(QueryVersionMapper.class);var dvm=session.getMapper(DataSourceVersionMapper.class);var tvm=session.getMapper(TemplateVersionMapper.class);
        var qc=new QueryEntityConverter();var dc=new DataSourceEntityConverter();var tc=new TemplateEntityConverter();
        try (var statement=session.getConnection().createStatement()) {
            statement.execute("insert into exchange_query(id,app_id,metadata_scope,tenant_id) values(2001,1,'TENANT',10)");
            statement.execute("insert into exchange_data_source(id,app_id,metadata_scope,tenant_id) values(3001,1,'TENANT',10)");
            statement.execute("insert into exchange_template(id,app_id,metadata_scope,tenant_id) values(4001,1,'TENANT',10)");
        }
        var query=queryVersion();var ds=dataSourceVersion();var template=templateVersion();
        qvm.insert(qc.toEntity(query));dvm.insert(dc.toEntity(ds));tvm.insert(tc.toEntity(template));
        var qr=new MybatisExchangeQueryRepository(mock(QueryMapper.class),qvm,cache);
        var dr=new MybatisExchangeDataSourceRepository(mock(DataSourceMapper.class),dvm,mock(DataSourceTenantGrantMapper.class),cache);
        var tr=new MybatisExchangeTemplateRepository(mock(TemplateMapper.class),tvm,cache);
        for(int i=0;i<2;i++) {
            assertThat(qr.findVersion(1L,10L,2101L).orElseThrow()).isEqualTo(query);
            assertThat(dr.findVersion(1L,10L,3101L).orElseThrow()).isEqualTo(ds);
            assertThat(tr.findVersion(1L,10L,4101L).orElseThrow()).isEqualTo(template);
        }
        assertThat(SQL.count("selectExactBodies")).isEqualTo(3);
        assertThat(SQL.count("selectVisibleVersionDescriptor")).isEqualTo(6);
        assertThat(qr.findVersion(2L,10L,2101L)).isEmpty();
        try(var statement=session.getConnection().createStatement()) { statement.execute("update exchange_query set tenant_id=11 where id=2001"); }
        assertThat(qr.findVersion(1L,10L,2101L)).isEmpty();
        assertThat(qr.findVersion(1L,11L,2101L).orElseThrow()).isEqualTo(query);
        assertThat(SQL.count("selectExactBodies")).isEqualTo(4);
    }

    @Intercepts({@Signature(type=Executor.class, method="query", args={MappedStatement.class,Object.class,RowBounds.class,ResultHandler.class}),
            @Signature(type=org.apache.ibatis.executor.statement.StatementHandler.class, method="prepare", args={Connection.class,Integer.class})})
    public static final class BodySqlCounter implements Interceptor {
        final Map<String,Integer> counts=new HashMap<>();
        int lockStatements;
        Runnable afterDimensionRead;
        Thread expectedThread;
        Connection expectedConnection;
        public Object intercept(Invocation invocation) throws Throwable {
            if (invocation.getTarget() instanceof org.apache.ibatis.executor.statement.StatementHandler handler) {
                if (handler.getBoundSql().getSql().toLowerCase(Locale.ROOT).stripTrailing().endsWith("for update")) lockStatements++;
                return invocation.proceed();
            }
            var statement=(MappedStatement)invocation.getArgs()[0];
            String method=statement.getId().substring(statement.getId().lastIndexOf('.')+1);
            counts.merge(method.equals("selectLiveList") ? "selectList" : method,1,Integer::sum);
            if (expectedThread != null) {
                assertThat(Thread.currentThread()).isSameAs(expectedThread);
                assertThat(((Executor) invocation.getTarget()).getTransaction().getConnection()).isSameAs(expectedConnection);
            }
            Object result = invocation.proceed();
            if (afterDimensionRead != null && (statement.getId().contains("BiChartDimensionBindingMapper.selectList") || statement.getId().contains("BiChartDimensionBindingMapper.selectLiveList"))) {
                Runnable action = afterDimensionRead; afterDimensionRead = null; action.run();
            }
            return result;
        }
        int count(String method) { return counts.getOrDefault(method,0); }
    }
    private static BiDatasetVersion draftDataset(BiValidationResult validation) {
        return new BiDatasetVersion(
                111L, 1L, 101L, 1, BiVersionStatus.DRAFT,
                201L, 202L, DIGEST, 301L, 302L, DIGEST,
                "{}", "[{\"name\":\"value\",\"type\":\"integer\"}]", List.of(),
                "order", BiDataScopeEnforcement.SQL_GUARD,
                DIGEST, 100, 10, 180, DIGEST, validation, draftAudit(), 0L);
    }

    private static BiDashboardVersion dashboardVersion() {
        return dashboardVersion(BiDashboardRendererSpec.grid());
    }

    private static BiDashboardVersion dashboardVersion(BiDashboardRendererSpec rendererSpec) {
        return BiDashboardVersion.draft(
                711L, 1L, 701L, 1,
                "Operations overview", "Daily status", "Approved summary",
                "test:dashboard:view", rendererSpec, new DashboardLayout(12, 36, 8),
                List.of(
                        new BiDashboardWidget(
                                "sales", 611L, 0, 0, 6, 4, 3, 2, "Sales", true, 180),
                        new BiDashboardWidget(
                                "trend", 612L, 6, 0, 6, 4, 3, 2, null, true, null)),
                List.of(
                        new BiDashboardFilter(
                                "region", "Region", DimensionValueType.STRING,
                                DimensionFilterOperator.EQ, false,
                                new BiScalar(BiScalarType.STRING, "HK")),
                        new BiDashboardFilter(
                                "from", "From", DimensionValueType.DATE,
                                DimensionFilterOperator.GTE, true, null)),
                List.of(
                        new BiDashboardFilterBinding(
                                "region", "sales", 611L, 411L, null),
                        new BiDashboardFilterBinding(
                                "from", "sales", 611L, null, "from")),
                7L, CREATED_AT);
    }

    private static BiVersionAudit draftAudit() {
        return new BiVersionAudit(7L, null, CREATED_AT, CREATED_AT, null, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 7L);
    }

    private static BiVersionAudit publishedAudit() {
        return new BiVersionAudit(7L, 8L, CREATED_AT, PUBLISHED_AT, PUBLISHED_AT, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, 8L);
    }

    private static BiValidationResult validValidation() {
        return new BiValidationResult(true, DIGEST, List.of(), VALIDATED_AT);
    }
    private static ExchangeDataSourceVersion dataSourceVersion() {
        return ExchangeDataSourceVersion.draft(
                3101L,
                3001L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "reporting-primary",
                "{\"host\":\"db.internal\",\"port\":5432,\"database\":\"reporting\"}",
                "{\"maxPoolSize\":4}",
                TenantIsolationMode.SQL_GUARD,
                OPERATOR_ID,
                CREATED_AT
        );
    }

    private static ExchangeQueryVersion queryVersion() {
        return ExchangeQueryVersion.draft(2101L, 2001L, 1, ExchangeConfigSource.ONLINE, "select record_no from record where tenant_id = :tenantId", QueryDataScope.TENANT, 3001L, 3101L, SHA256, new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "[{\"name\":\"record_no\",\"type\":\"string\",\"sensitive\":false}]", 1000, 60, OPERATOR_ID, CREATED_AT);
    }

    private static ExchangeTemplateVersion templateVersion() {
        return ExchangeTemplateVersion.draft(
                4101L,
                4001L,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE,
                "FILE-TEMPLATE-001",
                null,
                "record-import-handler",
                null,
                null,
                "{\"sheet\":\"Records\"}",
                100000,
                600,
                OPERATOR_ID,
                CREATED_AT
        );
    }
}
