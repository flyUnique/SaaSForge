package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.cache.adapter.caffeine.CaffeineCacheLayer;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.transaction.SpringCacheReadGuard;
import io.saasforge.cache.core.CacheLoadCoordinator;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.DefaultCacheGateway;
import io.saasforge.cache.core.ResolvedCachePolicy;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionMapper;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportNativeMetadataCacheTest {
    private final Clock clock = Clock.systemUTC();
    private final CacheLoadCoordinator loads = new CacheLoadCoordinator(4, Duration.ofSeconds(2));
    private CacheMode mode = CacheMode.LOCAL;
    private final NativeMetadataContentCache cache = new NativeMetadataContentCache(new DefaultCacheGateway("test",
            (scene, scope) -> new ResolvedCachePolicy(mode == CacheMode.OFF ? CachePolicy.off()
                    : new CachePolicy(mode, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO,
                            100, 1048576, 262144, true), mode.name()),
            new CaffeineCacheLayer(clock, 1048576), null, loads, new SpringCacheReadGuard(), clock));
    private final ReportDefinitionPersistenceMapper converter = new ReportDefinitionPersistenceMapper(new ReportCanonicalJson());
    private final AtomicInteger bodyReads = new AtomicInteger();
    private final AtomicInteger descriptorReads = new AtomicInteger();
    private String title = "first";
    private long revision = 0;
    private Long updatedBy = 9L;
    private final ReportVersionMapper mapper = mock(ReportVersionMapper.class, invocation -> {
        String method = invocation.getMethod().getName();
        if (method.equals("findExactBodies")) { bodyReads.incrementAndGet(); java.util.List<io.saasforge.metadatachange.core.MetadataContentReference> refs = invocation.getArgument(0); return refs.stream().map(ref -> row(ref.identity().appId())).toList(); }
        if (method.startsWith("find")) {
            boolean descriptor = method.endsWith("Descriptor");
            if (descriptor) descriptorReads.incrementAndGet(); else bodyReads.incrementAndGet();
            ReportVersionEntity row = row(invocation.getArgument(0));
            if (descriptor) row.setDefinitionJson(null);
            return row;
        }
        return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
    });
    private final MybatisReportVersionRepository repository = repository();

    private MybatisReportVersionRepository repository() {
        return new MybatisReportVersionRepository(mapper, converter, cache);
    }

    @AfterEach void cleanup() { TransactionSynchronizationManager.clear(); loads.close(); }

    @Test void secondNativeReadSkipsBodyButReloadsAudit() {
        assertThat(repository.findById(1L, 200L).orElseThrow().payload().title()).isEqualTo("first");
        updatedBy = 10L;
        assertThat(repository.findById(1L, 200L).orElseThrow().audit().updatedBy()).isEqualTo(10L);
        assertThat(bodyReads).hasValue(1);
        assertThat(descriptorReads).hasValue(2);
    }

    @Test void appAndRealMutationRevisionSelectDistinctBodies() {
        repository.findById(1L, 200L); repository.findById(2L, 200L);
        title = "changed"; revision++;
        assertThat(repository.findById(1L, 200L).orElseThrow().payload().title()).isEqualTo("changed");
        assertThat(bodyReads).hasValue(3);
    }

    @Test void offWriteAndExplicitLockKeepOriginalReads() {
        mode = CacheMode.OFF; repository.findById(1L, 200L);
        mode = CacheMode.LOCAL;
        TransactionSynchronizationManager.setActualTransactionActive(true);
        repository.findById(1L, 200L); repository.findCurrentDraftForUpdate(1L, 100L);
        assertThat(bodyReads).hasValue(3); assertThat(descriptorReads).hasValue(0);
        TransactionSynchronizationManager.clear(); repository.findById(1L, 200L); repository.findById(1L, 200L);
        assertThat(bodyReads).hasValue(4);
    }

    private ReportVersionEntity row(Long appId) {
        var payload = new ReportDefinitionPayload(1, title, List.of(), List.of(), new ReportWorkbook(List.of()), List.of(),
                new ReportPresentation(ReportViewType.WORKBOOK, null), ZoneId.of("UTC"), Locale.ROOT);
        var result = converter.toEntity(ReportVersion.draft(200L, appId, 100L, 1, payload,
                "a".repeat(64), 9L, Instant.parse("2026-08-22T00:00:00Z")));
        result.setVersionNo(revision); result.setUpdatedBy(updatedBy); return result;
    }
    @Test void persistenceConfigurationActuallyInjectsSharedNativeCache() {
        var source = mock(javax.sql.DataSource.class);
        var sqlConfiguration = new org.apache.ibatis.session.Configuration();
        sqlConfiguration.setEnvironment(new org.apache.ibatis.mapping.Environment("test", new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(),source));
        var factory = new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(sqlConfiguration);
        var runner = new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        io.saasforge.reporting.autoconfigure.ReportingMetadataCacheAutoConfiguration.class,
                        io.saasforge.reporting.autoconfigure.ReportingPersistenceAutoConfiguration.class))
                .withBean(org.apache.ibatis.session.SqlSessionFactory.class, () -> factory)
                .withBean(javax.sql.DataSource.class, () -> source)
                .withBean(tools.jackson.databind.ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .withBean(io.saasforge.cache.adapter.metadata.NativeMetadataContentCache.class, () -> cache)
                .withBean(io.saasforge.security.AppContextResolver.class, () -> id -> new io.saasforge.security.AppContext(id,"app-"+id,"App",0L));
        runner = runner.withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("test-node"));
        runner = runner.withBean("reportManagementQueryMapper", io.saasforge.reporting.adapter.persistence.mybatis.ReportManagementQueryMapper.class, () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.ReportManagementQueryMapper.class));
        runner = runner.withBean("reportOperationsQueryMapper", io.saasforge.reporting.adapter.persistence.mybatis.ReportOperationsQueryMapper.class, () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.ReportOperationsQueryMapper.class));
        runner = runner.withBean("reportVersionMapper", io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionMapper.class, () -> mapper);
        runner = runner.withBean("reportResultSnapshotMapper", io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportResultSnapshotMapper.class, () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportResultSnapshotMapper.class));
        runner = runner.withBean("reportVersionDependencyMapper", io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionDependencyMapper.class, () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionDependencyMapper.class));
        runner = runner.withBean("reportExportMapper", io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportExportMapper.class, () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportExportMapper.class));
        runner = runner.withBean("reportNativePublicationMapper", io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportNativePublicationMapper.class, () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportNativePublicationMapper.class));
        runner = runner.withBean("reportDefinitionMapper", io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportDefinitionMapper.class, () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportDefinitionMapper.class));
        runner = runner.withBean("reportExecutionMapper", io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportExecutionMapper.class, () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportExecutionMapper.class));
        runner = runner.withBean("reportScheduleMapper", io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportScheduleMapper.class, () -> mock(io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportScheduleMapper.class));
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            var wired = context.getBean(io.saasforge.reporting.application.port.ReportVersionRepository.class);
            assertThat(wired.findById(1L,200L)).isPresent();
            assertThat(wired.findById(1L,200L)).isPresent();
            assertThat(bodyReads).hasValue(1);
            assertThat(context.getBeansOfType(io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition.class)).hasSize(1);
        });
    }
}
