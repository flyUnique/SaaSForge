package io.saasforge.reporting.autoconfigure;

import io.saasforge.reporting.application.catalog.ReportCatalogApplicationService;
import io.saasforge.reporting.application.management.ReportManagementQueryService;
import io.saasforge.reporting.adapter.persistence.mybatis.ReportManagementQueryMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.ReportOperationsQueryMapper;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportCompiler;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.application.renderer.ReportRendererContributor;
import io.saasforge.reporting.application.renderer.ReportRendererSchemaValidator;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.execution.ReportPlanExecutor;
import io.saasforge.reporting.application.operations.ReportOperationsQueryService;
import io.saasforge.reporting.application.port.NoopReportingMetrics;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportReleaseAccessPort;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportPortableReferenceCodec;
import io.saasforge.reporting.adapter.notification.EventPublisherReportNotificationAdapter;
import io.saasforge.reporting.application.preview.ReportPreviewApplicationService;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;
import io.saasforge.reporting.domain.renderer.ReportRendererCapability;
import io.saasforge.reporting.domain.renderer.ReportRendererDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.support.TransactionOperations;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;

import tools.jackson.databind.node.JsonNodeFactory;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ReportingApplicationAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity.class,
                        () -> new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"))
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(
                    ReportingFoundationAutoConfiguration.class,
                    ReportingApplicationAutoConfiguration.class));

    @Test
    void assemblesMetadataServicesWithoutCentralAudit() {
        completeRunnerWithoutAudit().run(context -> assertThat(context).hasNotFailed().hasSingleBean(ReportDefinitionApplicationService.class));
    }

    @Test
    void missingBiOrTransactionOperationsKeepsApplicationLayerDisabled() {
        requiredMetadata(runner)
                .withBean(TransactionOperations.class, () -> mock(TransactionOperations.class))
                .run(context -> assertThat(context).doesNotHaveBean(ReportDefinitionApplicationService.class));

        requiredMetadata(runner)
                .withBean(ReportBiReadPort.class, () -> mock(ReportBiReadPort.class))
                .run(context -> assertThat(context).doesNotHaveBean(ReportDefinitionApplicationService.class));
    }

    @Test
    void fullyAssembledContextContainsCompilerExecutorCacheAndThreeServices() {
        completeRunner().run(context -> assertThat(context)
                .hasSingleBean(ReportFunctionRegistry.class)
                .hasSingleBean(ReportCanonicalJson.class)
                .hasSingleBean(ReportDigestService.class)
                .hasSingleBean(ReportRendererCatalog.class)
                .hasSingleBean(ReportRendererSchemaValidator.class)
                .hasSingleBean(ReportCompiler.class)
                .hasSingleBean(ReportPortableReferenceCodec.class)
                .hasSingleBean(ReportMetadataReleaseService.class)
                .hasSingleBean(ReportPlanExecutor.class)
                .hasSingleBean(ReportPlanCache.class)
                .hasSingleBean(ReportDefinitionApplicationService.class)
                .hasSingleBean(ReportPreviewApplicationService.class)
                .hasSingleBean(ReportCatalogApplicationService.class));
    }

    @Test
    void assemblesManagementQueryServiceWhenItsMapperIsAvailable() {
        completeRunner()
                .run(context -> assertThat(context).hasSingleBean(ReportManagementQueryService.class));
    }

    @Test
    void assemblesOperationsQueryServiceWhenItsMapperIsAvailable() {
        completeRunner()
                .run(context -> assertThat(context).hasSingleBean(ReportOperationsQueryService.class));
    }

    @Test
    void defaultRendererCatalogIncludesOperationSummaryV1AndV2ExactlyOnce() {
        completeRunner().run(context -> assertThat(context.getBean(ReportRendererCatalog.class).definitions())
                .extracting(definition -> definition.rendererKey() + ":" + definition.contractVersion())
                .containsExactly("operation_summary:v1", "operation_summary:v2"));
    }

    @Test
    void customCacheAuditAndMetricsPortsAreUsedWithoutDefaultReplacement() {
        ReportPlanCache cache = mock(ReportPlanCache.class);
        ReportingMetrics metrics = mock(ReportingMetrics.class);

        completeRunnerWithoutAudit()
                .withBean(ReportPlanCache.class, () -> cache)
                .withBean(ReportingMetrics.class, () -> metrics)
                .run(context -> {
                    assertThat(context.getBean(ReportPlanCache.class)).isSameAs(cache);
                    assertThat(context.getBean(ReportingMetrics.class)).isSameAs(metrics);
                    assertThat(context).doesNotHaveBean(NoopReportingMetrics.class);
                });
    }

    @Test
    void integrationAutoConfigurationAssemblesNotificationPortAndRecipientResolvers() {
        completeRunner()
                .withConfiguration(AutoConfigurations.of(ReportingIntegrationAutoConfiguration.class))
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(ReportNotificationPort.class)
                        .hasSingleBean(EventPublisherReportNotificationAdapter.class)
                        .getBeans(MessageRecipientStrategyResolverPort.class).hasSize(3));
    }

    @Test
    void catalogCollectsDefinitionsFromRendererContributors() {
        ReportRendererDefinition renderer = new ReportRendererDefinition(
                "custom_summary", "v1", "Custom summary", "Summary", List.of(), List.of(),
                Set.of(ReportRendererCapability.SCREEN), JsonNodeFactory.instance.objectNode(),
                JsonNodeFactory.instance.objectNode());

        completeRunner()
                .withBean(ReportRendererContributor.class, () -> () -> List.of(renderer))
                .run(context -> assertThat(context.getBean(ReportRendererCatalog.class).definitions())
                        .extracting(definition -> definition.rendererKey() + ":" + definition.contractVersion())
                        .containsExactly("custom_summary:v1", "operation_summary:v1", "operation_summary:v2"));
    }

    private ApplicationContextRunner completeRunner() {
        return completeRunnerWithoutAudit();
    }

    private ApplicationContextRunner completeRunnerWithoutAudit() {
        return requiredMetadata(runner)
                .withBean(ReportBiReadPort.class, () -> mock(ReportBiReadPort.class))
                .withBean(ReportReleaseAccessPort.class, () -> mock(ReportReleaseAccessPort.class))
                .withBean(TransactionOperations.class, () -> mock(TransactionOperations.class))
                .withBean(ReportManagementQueryMapper.class, () -> mock(ReportManagementQueryMapper.class))
                .withBean(ReportOperationsQueryMapper.class, () -> mock(ReportOperationsQueryMapper.class));
    }

    private static ApplicationContextRunner requiredMetadata(ApplicationContextRunner source) {
        return source
                .withBean(ReportDefinitionRepository.class, () -> mock(ReportDefinitionRepository.class))
                .withBean(ReportVersionRepository.class, () -> mock(ReportVersionRepository.class))
                .withBean(ReportVersionDependencyRepository.class,
                        () -> mock(ReportVersionDependencyRepository.class))
                .withBean(io.saasforge.reporting.application.port.ReportNativePublicationRepository.class,
                        () -> mock(io.saasforge.reporting.application.port.ReportNativePublicationRepository.class));
    }
}
