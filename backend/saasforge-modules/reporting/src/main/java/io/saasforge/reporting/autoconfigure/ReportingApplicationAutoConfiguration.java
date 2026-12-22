package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.adapter.cache.caffeine.CaffeineReportPlanCache;
import io.saasforge.reporting.adapter.cache.ReportPlanCacheCodec;
import io.saasforge.reporting.adapter.cache.TieredReportPlanCache;
import io.saasforge.reporting.adapter.cache.redisson.RedissonReportPlanCache;
import io.saasforge.reporting.application.catalog.ReportCatalogApplicationService;
import io.saasforge.reporting.application.management.ReportManagementQueryService;
import io.saasforge.reporting.adapter.persistence.mybatis.ReportManagementQueryMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.ReportOperationsQueryMapper;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportCompiler;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.compilation.ReportExpressionTypeChecker;
import io.saasforge.reporting.application.compilation.ReportLayoutValidator;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.application.renderer.ReportRendererContributor;
import io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor;
import io.saasforge.reporting.application.renderer.ReportRendererSchemaValidator;
import io.saasforge.reporting.application.execution.ReportAggregateEvaluator;
import io.saasforge.reporting.application.execution.ReportLookupIndexBuilder;
import io.saasforge.reporting.application.execution.ReportPlanExecutor;
import io.saasforge.reporting.application.execution.ReportRepeatRegionEvaluator;
import io.saasforge.reporting.application.execution.ReportSlotAssembler;
import io.saasforge.reporting.application.execution.ReportTableOrderer;
import io.saasforge.reporting.application.port.NoopReportingMetrics;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportNativePublicationRepository;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportReleaseAccessPort;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportNativeApplicationService;
import io.saasforge.reporting.application.release.ReportPortableReferenceCodec;
import io.saasforge.reporting.application.operations.ReportOperationsQueryService;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaProbe;
import io.saasforge.reporting.application.preview.ReportPreviewApplicationService;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.BuiltInReportFunctions;
import io.saasforge.reporting.domain.formula.ReportExpressionEvaluator;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;
import io.saasforge.reporting.domain.plan.ReportPlanNodeType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionOperations;
import org.redisson.api.RedissonClient;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;

@AutoConfiguration(after = {
        ReportingPersistenceAutoConfiguration.class,
        ReportingBiAdapterAutoConfiguration.class
})
@ConditionalOnBean({
        ReportDefinitionRepository.class,
        ReportVersionRepository.class,
        ReportVersionDependencyRepository.class,
        ReportNativePublicationRepository.class,
        ReportBiReadPort.class,
        TransactionOperations.class
})
@EnableConfigurationProperties(ReportingProperties.class)
public class ReportingApplicationAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ReportAccessPolicy reportAccessPolicy() {
        return new ReportAccessPolicy();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportCanonicalJson reportingCanonicalJson() {
        return new ReportCanonicalJson();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportDigestService reportDigestService() {
        return new ReportDigestService();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportPlanCacheCodec reportPlanCacheCodec(ReportCanonicalJson canonicalJson, ReportDigestService digests) {
        return new ReportPlanCacheCodec(canonicalJson, digests);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportFunctionRegistry reportFunctionRegistry() {
        return BuiltInReportFunctions.createRegistry();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportLayoutValidator reportLayoutValidator() {
        return new ReportLayoutValidator();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportExpressionTypeChecker reportExpressionTypeChecker(ReportFunctionRegistry functions) {
        return new ReportExpressionTypeChecker(functions);
    }

    @Bean
    ReportRendererContributor builtInReportRendererContributor() {
        return new BuiltInReportRendererContributor();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportRendererCatalog reportRendererCatalog(ObjectProvider<ReportRendererContributor> contributors) {
        return new ReportRendererCatalog(contributors.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean
    ReportRendererSchemaValidator reportRendererSchemaValidator() {
        return new ReportRendererSchemaValidator();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportCompiler reportCompiler(
            ReportBiReadPort biReadPort,
            ReportFunctionRegistry functions,
            ReportingProperties properties,
            ReportCanonicalJson canonicalJson,
            ReportDigestService digests,
            ReportLayoutValidator layoutValidator,
            ReportExpressionTypeChecker typeChecker,
            ReportRendererCatalog rendererCatalog,
            ReportRendererSchemaValidator rendererSchemaValidator
    ) {
        return new ReportCompiler(biReadPort, functions, properties, canonicalJson, digests,
                layoutValidator, typeChecker, rendererCatalog, rendererSchemaValidator);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportPortableReferenceCodec reportPortableReferenceCodec(ReportCanonicalJson canonicalJson) {
        return new ReportPortableReferenceCodec(canonicalJson);
    }

    @Bean
    @ConditionalOnBean(ReportReleaseAccessPort.class)
    @ConditionalOnMissingBean
    ReportMetadataReleaseService reportMetadataReleaseService(
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportVersionDependencyRepository dependencies,
            ReportBiReadPort biReadPort,
            ReportReleaseAccessPort releaseAccess,
            ReportCompiler compiler,
            ReportCanonicalJson canonicalJson,
            ReportDigestService digests,
            Clock clock,
            @Qualifier("reportingIdSupplier") Supplier<Long> idSupplier,
            TransactionOperations transactions
    ) {
        return new ReportMetadataReleaseService(
                definitions, versions, dependencies, biReadPort, releaseAccess, compiler,
                canonicalJson, digests, clock, idSupplier, transactions);
    }

    @Bean
    @ConditionalOnBean({ReportReleaseAccessPort.class, ReportNativePublicationRepository.class})
    @ConditionalOnMissingBean
    ReportNativeApplicationService reportNativeApplicationService(ReportAccessPolicy access,
            ReportDefinitionRepository definitions, ReportVersionRepository versions,
            ReportVersionDependencyRepository dependencies, ReportMetadataReleaseService releases,
            ReportBiReadPort bi, ReportNativePublicationRepository publications, ReportCompiler compiler, ReportPortableReferenceCodec references,
            ReportCanonicalJson json, ReportDigestService digests, ReportPlanCache cache, Clock clock,
            @Qualifier("reportingIdSupplier") Supplier<Long> ids) {
        return new ReportNativeApplicationService(access, definitions, versions, dependencies, releases,
                bi, publications, compiler, references, json, digests, cache, clock, ids::get);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportExpressionEvaluator reportExpressionEvaluator(ReportFunctionRegistry functions) {
        return new ReportExpressionEvaluator(functions);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportAggregateEvaluator reportAggregateEvaluator() {
        return new ReportAggregateEvaluator();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportRepeatRegionEvaluator reportRepeatRegionEvaluator(
            ReportExpressionEvaluator expressions,
            ReportAggregateEvaluator aggregates
    ) {
        return new ReportRepeatRegionEvaluator(expressions, aggregates);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportTableOrderer reportTableOrderer() {
        return new ReportTableOrderer();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportLookupIndexBuilder reportLookupIndexBuilder() {
        return new ReportLookupIndexBuilder();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportSlotAssembler reportSlotAssembler() {
        return new ReportSlotAssembler();
    }

    @Bean
    @ConditionalOnMissingBean
    ReportPlanExecutor reportPlanExecutor(
            ReportBiReadPort biReadPort,
            ReportExpressionEvaluator expressions,
            ReportRepeatRegionEvaluator regions,
            ReportAggregateEvaluator aggregates,
            @Qualifier("reportingDatasetExecutor") ExecutorService reportingDatasetExecutor,
            Clock clock,
            ReportLookupIndexBuilder indexes,
            ReportTableOrderer orderer,
            ReportSlotAssembler slots,
            ObjectProvider<ReportingMetrics> metrics
    ) {
        return new ReportPlanExecutor(
                biReadPort, expressions, regions, aggregates, reportingDatasetExecutor, clock,
                indexes, orderer, slots, lateBoundMetrics(metrics));
    }

    @Bean
    @ConditionalOnMissingBean(ReportPlanCache.class)
    ReportPlanCache reportPlanCache(
            ReportingProperties properties,
            ReportPlanCacheCodec codec,
            ObjectProvider<RedissonClient> redissonClient,
            ObjectProvider<ReportingMetrics> metrics
    ) {
        ReportPlanCache local = new CaffeineReportPlanCache(properties, lateBoundMetrics(metrics));
        RedissonClient redisson = redissonClient.getIfAvailable();
        if (!properties.getCache().isDistributedEnabled() || redisson == null) {
            return local;
        }
        return new TieredReportPlanCache(local,
                new RedissonReportPlanCache(redisson, codec, properties, lateBoundMetrics(metrics)));
    }

    @Bean
    @ConditionalOnMissingBean
    ReportRuntimeQuotaPolicy reportRuntimeQuotaPolicy(
            ReportingProperties properties,
            ObjectProvider<ReportRuntimeQuotaProbe> probes,
            Clock clock
    ) {
        return new ReportRuntimeQuotaPolicy(properties,
                probes.getIfAvailable(ReportRuntimeQuotaProbe::noop), clock);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportDefinitionApplicationService reportDefinitionApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportVersionDependencyRepository dependencies,
            ReportNativePublicationRepository nativePublications,
            ReportCompiler compiler,
            ReportCanonicalJson canonicalJson,
            ReportDigestService digests,
            ReportPlanCache planCache,
            ObjectProvider<RouteService> routes,
            TransactionOperations transactions,
            Clock clock,
            @Qualifier("reportingIdSupplier") Supplier<Long> idSupplier
    ) {
        return new ReportDefinitionApplicationService(
                accessPolicy, definitions, versions, dependencies, nativePublications, compiler, canonicalJson, digests,
                planCache, transactions, clock,
                () -> idSupplier.get(), routes::getIfAvailable);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportPreviewApplicationService reportPreviewApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportCanonicalJson canonicalJson,
            ReportCompiler compiler,
            ReportPlanExecutor executor,
            ReportingProperties properties,
            ObjectProvider<ReportingMetrics> metrics,
            ReportRuntimeQuotaPolicy quotaPolicy,
            Clock clock
    ) {
        return new ReportPreviewApplicationService(
                accessPolicy, definitions, versions, canonicalJson, compiler, executor, properties,
                lateBoundMetrics(metrics), quotaPolicy, clock);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportCatalogApplicationService reportCatalogApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportBiReadPort biReadPort,
            ReportFunctionRegistry functions,
            ReportingProperties properties,
            ReportDefinitionApplicationService definitions
    ) {
        return new ReportCatalogApplicationService(accessPolicy, biReadPort, functions, properties, definitions);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportManagementQueryService reportManagementQueryService(
            ReportManagementQueryMapper mapper, ReportAccessPolicy accessPolicy
    ) {
        return new ReportManagementQueryService(mapper, accessPolicy);
    }

    @Bean
    @ConditionalOnMissingBean
    ReportOperationsQueryService reportOperationsQueryService(
            ReportOperationsQueryMapper mapper,
            ReportPlanCache planCache,
            ReportRuntimeQuotaPolicy quotaPolicy,
            ReportAccessPolicy accessPolicy,
            Clock clock
    ) {
        return new ReportOperationsQueryService(mapper, planCache, quotaPolicy, accessPolicy, clock);
    }

    static ReportingMetrics lateBoundMetrics(ObjectProvider<ReportingMetrics> provider) {
        return new ReportingMetrics() {
            private ReportingMetrics delegate() {
                return provider.getIfAvailable(NoopReportingMetrics::new);
            }

            @Override
            public void execution(ReportExecutionStatus status, ReportTriggerType triggerType) {
                delegate().execution(status, triggerType);
            }

            @Override
            public void executionDuration(ReportExecutionStatus status, ReportTriggerType triggerType,
                                          Duration duration) {
                delegate().executionDuration(status, triggerType, duration);
            }

            @Override
            public void nodeDuration(ReportPlanNodeType nodeType, Duration duration) {
                delegate().nodeDuration(nodeType, duration);
            }

            @Override
            public void stageDuration(Stage stage, Duration duration) {
                delegate().stageDuration(stage, duration);
            }

            @Override
            public void resources(Resource resource, long count) {
                delegate().resources(resource, count);
            }

            @Override
            public void datasetRows(long rows) {
                delegate().datasetRows(rows);
            }

            @Override
            public void repeatRows(long rows) {
                delegate().repeatRows(rows);
            }

            @Override
            public void previewRejected(PreviewRejection reason) {
                delegate().previewRejected(reason);
            }

            @Override
            public void cache(CacheOutcome outcome) {
                delegate().cache(outcome);
            }

            @Override
            public void snapshotBytes(long bytes) {
                delegate().snapshotBytes(bytes);
            }

            @Override
            public void queueWait(ReportTriggerType triggerType, Duration duration) {
                delegate().queueWait(triggerType, duration);
            }
        };
    }

    static ReportNotificationPort lateBoundNotifications(ObjectProvider<ReportNotificationPort> provider) {
        return (context, event) -> provider.getIfAvailable(ReportNotificationPort::noop).publish(context, event);
    }
}
