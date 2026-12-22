package io.saasforge.bi.adapter.persistence.mybatis;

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
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import static org.mockito.Mockito.mock;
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

class BiNativeMetadataCacheTest {
    private final Clock clock = Clock.systemUTC();
    private final CacheLoadCoordinator loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2));
    private CacheMode mode = CacheMode.LOCAL;
    private final NativeMetadataContentCache cache = new NativeMetadataContentCache(new DefaultCacheGateway("test",
            (scene, scope) -> new ResolvedCachePolicy(mode == CacheMode.OFF ? CachePolicy.off()
                    : new CachePolicy(mode, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO,
                            100, 1048576, 262144, true), mode.name()),
            new CaffeineCacheLayer(clock, 1048576), null, loads, new SpringCacheReadGuard(), clock));

    private static final Instant CREATED_AT = Instant.parse("2026-08-11T00:00:00Z");
    private static final Instant PUBLISHED_AT = CREATED_AT.plusSeconds(60);
    private static final Instant VALIDATED_AT = CREATED_AT.plusSeconds(30);
    private static final String DIGEST = "a".repeat(64);
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final AtomicInteger bodies = new AtomicInteger();
    private final AtomicInteger headers = new AtomicInteger();
    private final AtomicInteger children = new AtomicInteger();
    private long revision;
    private Long owner = 1L;
    private Long updatedBy = 7L;

    @AfterEach void cleanup() { TransactionSynchronizationManager.clear(); loads.close(); }

    private <T> T mapper(Class<T> type, java.util.function.Supplier<Object> row) {
        Object example = row.get();
        if (example != null) com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(new com.baomidou.mybatisplus.core.MybatisConfiguration(), "test"), example.getClass());
        return mock(type, call -> {
            if (call.getMethod().getName().equals("selectExactDescriptors")) {
                headers.incrementAndGet(); List<io.saasforge.metadatachange.core.MetadataContentReference> refs = call.getArgument(0);
                var result = new ArrayList<Object>();
                for (var ref : refs) { var entity = row.get(); entity.getClass().getMethod("setId", Long.class).invoke(entity, ref.versionId()); result.add(entity); }
                return result;
            }
            if (call.getMethod().getName().equals("selectDescriptors")) {
                headers.incrementAndGet(); List<Long> ids = call.getArgument(1); var result = new ArrayList<Object>();
                for (Long id : ids) { var entity = row.get(); entity.getClass().getMethod("setId", Long.class).invoke(entity, id); result.add(entity); }
                return result;
            }
            if (call.getMethod().getName().equals("selectDescriptor")) { headers.incrementAndGet(); var entity = row.get();
                entity.getClass().getMethod("setId", Long.class).invoke(entity, (Object) call.getArgument(1)); return entity; }
            if (call.getMethod().getName().equals("selectExactBodies")) { bodies.incrementAndGet();
                List<io.saasforge.metadatachange.core.MetadataContentReference> refs = call.getArgument(0);
                var result = new ArrayList<Object>();
                for (var ref : refs) { var entity = row.get(); entity.getClass().getMethod("setId", Long.class).invoke(entity, ref.versionId()); result.add(entity); }
                return result;
            }
            if (call.getMethod().getName().matches("selectOne|selectLiveOne")) {
                bodies.incrementAndGet(); Object result = row.get();
                var query = (com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?,?,?>) call.getArgument(0);
                query.getSqlSegment();
                var selectedId = query.getParamNameValuePairs().values().stream().filter(value -> value instanceof Long && (Long) value > 100L).findFirst();
                if (selectedId.isPresent()) result.getClass().getMethod("setId", Long.class).invoke(result, selectedId.get());
                return result;
            }
            if (call.getMethod().getName().matches("selectList|selectLiveList")) { children.incrementAndGet(); return List.of(); }
            return org.mockito.Answers.RETURNS_DEFAULTS.answer(call);
        });
    }

    private <T> T version(T entity) {
        try {
            entity.getClass().getMethod("setAppId", Long.class).invoke(entity, owner);
            entity.getClass().getMethod("setVersionNo", long.class).invoke(entity, revision);
            entity.getClass().getMethod("setUpdatedBy", Long.class).invoke(entity, updatedBy);
            return entity;
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private void check(java.util.function.Supplier<?> read) {
        assertThat(read.get()).isNotNull(); updatedBy = 8L;
        Object current = read.get(); assertThat(current).isNotNull();
        try { assertThat(((BiVersionAudit) current.getClass().getMethod("audit").invoke(current)).updatedBy()).isEqualTo(8L); }
        catch(ReflectiveOperationException error) { throw new AssertionError(error); }
        assertThat(bodies).hasValue(1);
        owner = 2L; assertThat(read.get()).isNotNull(); assertThat(bodies).hasValue(2);
        revision++; assertThat(read.get()).isNotNull(); assertThat(bodies).hasValue(3);
        mode = CacheMode.OFF; read.get(); assertThat(bodies).hasValue(4);
        mode = CacheMode.LOCAL; TransactionSynchronizationManager.setActualTransactionActive(true);
        read.get(); assertThat(bodies).hasValue(5);
    }

    @Test void datasetRuntimeCachesNativeSchemasAndReloadsHeader() {
        var converter = new BiDatasetEntityConverter(json);
        var vm = mapper(BiDatasetVersionMapper.class, () -> version(converter.toEntity(draftDataset(null))));
        var repository = new MybatisBiDatasetRepository(mock(BiDatasetMapper.class), vm, converter, mock(javax.sql.DataSource.class), cache);
        check(() -> repository.findPinnedAggregate(owner,111L).orElseThrow());
    }

    @Test void dimensionRuntimeCachesNativeSemanticsAndReloadsHeader() {
        var converter = new BiSemanticEntityConverter(json);
        var vm = mapper(BiDimensionVersionMapper.class, () -> version(converter.toEntity(new BiDimensionVersion(
                411L, owner, 401L, 1, BiVersionStatus.DRAFT,101L,111L,"created_at", DimensionValueType.DATETIME,
                DimensionSemanticType.TIME,List.of(TimeGranularity.DAY),"Asia/Hong_Kong",TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ),null,"yyyy-MM-dd","ASC",DIGEST,null,draftAudit(),revision))));
        var repository = new MybatisBiSemanticRepository(mock(BiSemanticMapper.class),vm,mock(BiMetricMapper.class),
                mock(BiMetricVersionMapper.class),converter,mock(javax.sql.DataSource.class), cache);
        check(() -> repository.findPinnedDimension(owner,411L).orElseThrow());
    }

    @Test void metricRuntimeCachesNativeFormatAndReloadsHeader() {
        var converter = new BiSemanticEntityConverter(json);
        var vm = mapper(BiMetricVersionMapper.class, () -> version(converter.toEntity(new BiMetricVersion(
                511L,owner,501L,1,BiVersionStatus.DRAFT,101L,111L,"amount",MetricAggregation.SUM,
                DimensionValueType.DECIMAL,"#,##0.00","HKD",MetricEmptyValuePolicy.ZERO,DIGEST,null,draftAudit(),revision))));
        var repository = new MybatisBiSemanticRepository(mock(BiSemanticMapper.class),mock(BiDimensionVersionMapper.class),
                mock(BiMetricMapper.class),vm,converter,mock(javax.sql.DataSource.class), cache);
        check(() -> repository.findPinnedMetric(owner,511L).orElseThrow());
    }

    @Test void chartRuntimeWarmBodySkipsBothChildren() {
        var converter = new BiChartEntityConverter(json);
        var vm = mapper(BiChartVersionMapper.class, () -> version(converter.toEntity(new BiChartVersion(
                611L,owner,601L,1,BiVersionStatus.DRAFT,111L,BiChartType.TABLE,List.of(),List.of(),null,
                null,BiChartStyle.defaults(),DIGEST,null,draftAudit(),revision))));
        var repository = new MybatisBiChartRepository(mock(BiChartMapper.class),vm,
                mapper(BiChartDimensionBindingMapper.class,()->null),mapper(BiChartMetricBindingMapper.class,()->null),
                converter,mock(javax.sql.DataSource.class), cache);
        repository.findPinnedAggregate(owner,611L).orElseThrow(); repository.findPinnedAggregate(owner,611L).orElseThrow();
        assertThat(bodies).hasValue(1); assertThat(children).hasValue(2);
        owner=2L; repository.findPinnedAggregate(owner,611L); revision++; repository.findPinnedAggregate(owner,611L);
        mode=CacheMode.OFF; repository.findPinnedAggregate(owner,611L); mode=CacheMode.LOCAL;
        TransactionSynchronizationManager.setActualTransactionActive(true); repository.findPinnedAggregate(owner,611L);
        assertThat(bodies).hasValue(5);
    }

    @Test void dashboardRuntimeWarmBodySkipsAllChildren() {
        var converter = new BiDashboardEntityConverter(json);
        var vm = mapper(BiDashboardVersionMapper.class, () -> version(converter.toEntity(BiDashboardVersion.draft(
                711L,owner,701L,1,"Overview",null,null,"test:dashboard:view",BiDashboardRendererSpec.grid(),
                new DashboardLayout(12,36,8),List.of(),List.of(),List.of(),7L,CREATED_AT))));
        var repository = new MybatisBiDashboardRepository(mock(BiDashboardMapper.class),vm,
                mapper(BiDashboardWidgetMapper.class,()->null),mapper(BiDashboardFilterMapper.class,()->null),
                mapper(BiDashboardFilterBindingMapper.class,()->null),mock(BiChartVersionMapper.class),
                converter,mock(javax.sql.DataSource.class), cache);
        repository.findPinnedAggregate(owner,711L).orElseThrow(); repository.findPinnedAggregate(owner,711L).orElseThrow();
        assertThat(bodies).hasValue(1); assertThat(children).hasValue(3);
        owner=2L; repository.findPinnedAggregate(owner,711L); revision++; repository.findPinnedAggregate(owner,711L);
        mode=CacheMode.OFF; repository.findPinnedAggregate(owner,711L); mode=CacheMode.LOCAL;
        TransactionSynchronizationManager.setActualTransactionActive(true); repository.findPinnedAggregate(owner,711L);
        assertThat(bodies).hasValue(5);
    }
    @Test void nativeDatasetBatchUsesOneExactBodyQueryAndOnlyDescriptorsWhenWarm() throws Exception {
        var converter = new BiDatasetEntityConverter(json);
        var vm = mapper(BiDatasetVersionMapper.class, () -> version(converter.toEntity(draftDataset(null))));
        var repository = new MybatisBiDatasetRepository(mock(BiDatasetMapper.class), vm, converter, mock(javax.sql.DataSource.class), cache);
        readBatch(repository); readBatch(repository);
        assertThat(bodies).hasValue(1);
    }

    private void readBatch(MybatisBiDatasetRepository repository) {
        assertThat(repository.findPinnedAggregates(owner, List.of(111L,112L))).hasSize(2);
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
    @Test void persistenceConfigurationActuallyInjectsSharedNativeCache() {
        var source = mock(javax.sql.DataSource.class);
        var sqlConfiguration = new org.apache.ibatis.session.Configuration();
        sqlConfiguration.setEnvironment(new org.apache.ibatis.mapping.Environment("test", new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(),source));
        var factory = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(sqlConfiguration);
        var runner = new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        io.saasforge.bi.autoconfigure.BiMetadataCacheAutoConfiguration.class,
                        io.saasforge.bi.autoconfigure.BiPersistenceAutoConfiguration.class))
                .withBean(org.apache.ibatis.session.SqlSessionFactory.class, () -> factory)
                .withBean(javax.sql.DataSource.class, () -> source)
                .withBean(tools.jackson.databind.ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .withBean(io.saasforge.cache.adapter.metadata.NativeMetadataContentCache.class, () -> cache)
                .withBean(io.saasforge.security.AppContextResolver.class, () -> id -> new io.saasforge.security.AppContext(id,"app-"+id,"App",0L));
        var converter = new BiDatasetEntityConverter(json);
        var vm = mapper(BiDatasetVersionMapper.class, () -> version(converter.toEntity(draftDataset(null))));
        runner = runner.withBean("biDatasetVersionMapper", io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetVersionMapper.class, () -> vm);
        runner = runner.withBean("biDatasetMapper", io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetMapper.class));
        runner = runner.withBean("biChartVersionMapper", io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionMapper.class));
        runner = runner.withBean("biChartMapper", io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMapper.class));
        runner = runner.withBean("biChartDimensionBindingMapper", io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartDimensionBindingMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartDimensionBindingMapper.class));
        runner = runner.withBean("biChartMetricBindingMapper", io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMetricBindingMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMetricBindingMapper.class));
        runner = runner.withBean("biNativePublicationMapper", io.saasforge.bi.adapter.persistence.mybatis.release.BiNativePublicationMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.release.BiNativePublicationMapper.class));
        runner = runner.withBean("biDashboardVersionMapper", io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardVersionMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardVersionMapper.class));
        runner = runner.withBean("biDashboardMapper", io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardMapper.class));
        runner = runner.withBean("biDashboardFilterBindingMapper", io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterBindingMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterBindingMapper.class));
        runner = runner.withBean("biDashboardFilterMapper", io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardFilterMapper.class));
        runner = runner.withBean("biDashboardWidgetMapper", io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardWidgetMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardWidgetMapper.class));
        runner = runner.withBean("biSemanticMapper", io.saasforge.bi.adapter.persistence.mybatis.semantic.BiSemanticMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.semantic.BiSemanticMapper.class));
        runner = runner.withBean("biMetricMapper", io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricMapper.class));
        runner = runner.withBean("biDimensionVersionMapper", io.saasforge.bi.adapter.persistence.mybatis.semantic.BiDimensionVersionMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.semantic.BiDimensionVersionMapper.class));
        runner = runner.withBean("biMetricVersionMapper", io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricVersionMapper.class, () -> mock(io.saasforge.bi.adapter.persistence.mybatis.semantic.BiMetricVersionMapper.class));
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            var wired = context.getBean(io.saasforge.bi.application.port.BiDatasetRepository.class);
            assertThat(wired.findPinnedAggregate(owner,111L)).isPresent();
            assertThat(wired.findPinnedAggregate(owner,111L)).isPresent();
            assertThat(bodies).hasValue(1);
            assertThat(context.getBeansOfType(io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition.class)).hasSize(5);
        });
    }
    @Test void cachedDashboardChildrenKeepExactNativeScalarCarriers() {
        var converter = new BiDashboardEntityConverter(json);
        var source = BiDashboardVersion.draft(711L,1L,701L,1,"Overview",null,null,"test:dashboard:view",BiDashboardRendererSpec.grid(),
                new DashboardLayout(12,36,8),List.of(),List.of(
                        new BiDashboardFilter("day","Day",DimensionValueType.DATE,DimensionFilterOperator.EQ,false,
                                new BiScalar(BiScalarType.DATE, LocalDate.of(2026,1,1))),
                        new BiDashboardFilter("integer","Integer",DimensionValueType.INTEGER,DimensionFilterOperator.EQ,false,
                                new BiScalar(BiScalarType.INTEGER, 9007199254740993L))),List.of(),7L,CREATED_AT);
        var entity = converter.toEntity(source); entity.setChildrenPayload(converter.childrenPayload(source));
        assertThat(converter.toCachedDomain(entity)).isEqualTo(source);
    }
}
