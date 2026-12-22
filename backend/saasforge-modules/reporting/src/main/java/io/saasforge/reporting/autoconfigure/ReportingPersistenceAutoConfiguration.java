package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.adapter.persistence.mybatis.MybatisReportDefinitionRepository;
import io.saasforge.reporting.adapter.persistence.mybatis.MybatisReportExecutionRepository;
import io.saasforge.reporting.adapter.persistence.mybatis.MybatisReportExportRepository;
import io.saasforge.reporting.adapter.persistence.mybatis.MybatisReportResultSnapshotRepository;
import io.saasforge.reporting.adapter.persistence.mybatis.MybatisReportScheduleRepository;
import io.saasforge.reporting.adapter.persistence.mybatis.MybatisReportVersionDependencyRepository;
import io.saasforge.reporting.adapter.persistence.mybatis.MybatisReportVersionRepository;
import io.saasforge.reporting.adapter.persistence.mybatis.ReportDefinitionPersistenceMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.ReportRuntimePersistenceMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportDefinitionMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportExecutionMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportExportMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportResultSnapshotMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportScheduleMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionDependencyMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionMapper;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionRepository;

import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportScheduleRepository;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportNativePublicationRepository;
import io.saasforge.reporting.adapter.persistence.mybatis.MybatisReportNativePublicationRepository;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportNativePublicationMapper;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaProbe;
import io.saasforge.reporting.config.ReportingProperties;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

@AutoConfiguration(after = ReportingFoundationAutoConfiguration.class)
@ConditionalOnBean(DataSource.class)
@EnableConfigurationProperties(ReportingProperties.class)
public class ReportingPersistenceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(io.saasforge.reporting.application.port.ReportRuntimeReferencePort.class)
    io.saasforge.reporting.application.port.ReportRuntimeReferencePort reportRuntimeReferencePort(DataSource source) {
        return new io.saasforge.reporting.adapter.persistence.reference.JdbcReportRuntimeReferenceAdapter(source);
    }

    @Bean
    public static MapperScannerConfigurer reportingMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage("io.saasforge.reporting.adapter.persistence.mybatis");
        return configurer;
    }

    @Bean
    @ConditionalOnBean(PlatformTransactionManager.class)
    @ConditionalOnMissingBean(TransactionOperations.class)
    TransactionOperations reportingTransactionOperations(PlatformTransactionManager transactionManager) {
        return new TransactionTemplate(transactionManager);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportCanonicalJson reportCanonicalJson() {
        return new ReportCanonicalJson();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportDefinitionPersistenceMapper reportDefinitionPersistenceMapper(ReportCanonicalJson reportCanonicalJson) {
        return new ReportDefinitionPersistenceMapper(reportCanonicalJson);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportRuntimePersistenceMapper reportRuntimePersistenceMapper(ReportCanonicalJson reportCanonicalJson) {
        return new ReportRuntimePersistenceMapper(reportCanonicalJson);
    }

    @Bean
    @ConditionalOnMissingBean(ReportDefinitionRepository.class)
    ReportDefinitionRepository reportDefinitionRepository(
            ReportDefinitionMapper mapper, ReportDefinitionPersistenceMapper persistenceMapper
    ) {
        return new MybatisReportDefinitionRepository(mapper, persistenceMapper);
    }

    @Bean
    @ConditionalOnMissingBean(ReportNativePublicationRepository.class)
    ReportNativePublicationRepository reportNativePublicationRepository(ReportNativePublicationMapper mapper,
            javax.sql.DataSource dataSource) {
        return new MybatisReportNativePublicationRepository(mapper, dataSource);
    }

    @Bean
    @ConditionalOnMissingBean(ReportVersionRepository.class)
    ReportVersionRepository reportVersionRepository(
            ReportVersionMapper mapper, ReportDefinitionPersistenceMapper persistenceMapper,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.cache.adapter.metadata.NativeMetadataContentCache> contentCache
    ) {
        return new MybatisReportVersionRepository(mapper, persistenceMapper, contentCache.getIfAvailable());
    }

    @Bean
    @ConditionalOnMissingBean(ReportVersionDependencyRepository.class)
    ReportVersionDependencyRepository reportVersionDependencyRepository(
            ReportVersionDependencyMapper mapper, ReportVersionMapper versionMapper,
            ReportDefinitionPersistenceMapper persistenceMapper
    ) {
        return new MybatisReportVersionDependencyRepository(mapper, versionMapper, persistenceMapper);
    }

    @Bean
    @ConditionalOnMissingBean(ReportExecutionRepository.class)
    ReportExecutionRepository reportExecutionRepository(
            ReportExecutionMapper mapper, ReportRuntimePersistenceMapper persistenceMapper
    ) {
        return new MybatisReportExecutionRepository(mapper, persistenceMapper);
    }

    @Bean
    @ConditionalOnMissingBean(ReportExportRepository.class)
    ReportExportRepository reportExportRepository(ReportExportMapper mapper) {
        return new MybatisReportExportRepository(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportRuntimeQuotaProbe reportRuntimeQuotaProbe(
            ReportExecutionRepository executions,
            ReportExportRepository exports
    ) {
        return new ReportRuntimeQuotaProbe() {
            @Override
            public long countActiveExecutions(Long sourceAppId, Long tenantId) {
                return executions.countActive(sourceAppId, tenantId);
            }

            @Override
            public long countActiveExports(Long sourceAppId, Long tenantId) {
                return exports.countActive(sourceAppId, tenantId);
            }

            @Override
            public long countExecutionSubmissionsSince(Long sourceAppId, Long tenantId, java.time.Instant since) {
                return executions.countSubmittedSince(sourceAppId, tenantId, since);
            }

            @Override
            public long countExportSubmissionsSince(Long sourceAppId, Long tenantId, java.time.Instant since) {
                return exports.countSubmittedSince(sourceAppId, tenantId, since);
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean(ReportResultSnapshotRepository.class)
    ReportResultSnapshotRepository reportResultSnapshotRepository(
            ReportResultSnapshotMapper mapper, ReportRuntimePersistenceMapper persistenceMapper
    ) {
        return new MybatisReportResultSnapshotRepository(mapper, persistenceMapper);
    }

    @Bean
    @ConditionalOnMissingBean(ReportScheduleRepository.class)
    ReportScheduleRepository reportScheduleRepository(ReportScheduleMapper mapper) {
        return new MybatisReportScheduleRepository(mapper);
    }
}
