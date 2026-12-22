package io.saasforge.bi.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.adapter.cache.caffeine.CaffeineBiQueryCache;
import io.saasforge.bi.adapter.dataexchange.DataExchangeBiDatasetQueryAdapter;
import io.saasforge.bi.adapter.retention.BiDashboardExportRetentionContributor;
import io.saasforge.bi.application.dashboard.BiDatasetRuntime;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.export.BiExportBindingRef;
import io.saasforge.bi.application.export.BiCsvExportService;
import io.saasforge.bi.application.export.BiPngAuthorizationService;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiExportFilePort;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiQueryCache;
import io.saasforge.bi.application.port.BiRuntimeLog;
import io.saasforge.bi.application.port.BiReleaseAccessPort;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.iam.application.IamPermissionCatalog;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class BiRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    BiIamPermissionAutoConfiguration.class,

                   BiRuntimePortAutoConfiguration.class,
                    BiDataExchangeAdapterAutoConfiguration.class,
                    BiRuntimeAutoConfiguration.class))

            .withBean(io.saasforge.security.AppContextResolver.class,
                    () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "Test App", 1L))
            .withBean(BiDashboardRepository.class, () -> mock(BiDashboardRepository.class))
            .withBean(BiChartRepository.class, () -> mock(BiChartRepository.class))
            .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
            .withBean(BiSemanticRepository.class, () -> mock(BiSemanticRepository.class))
            .withBean(io.saasforge.dataexchange.application.release.ExchangeInstallationQueryReadService.class,
                    () -> mock(io.saasforge.dataexchange.application.release.ExchangeInstallationQueryReadService.class))
            .withBean(PublishedExchangeQueryReadService.class,
                    () -> mock(PublishedExchangeQueryReadService.class))
            .withBean(BiPermissionCatalogPort.class, () -> (appId, code) -> true)
            .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
            .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
            .withBean(FileRepository.class, () -> mock(FileRepository.class))
            .withBean(IamPermissionCatalog.class, () -> (appId, permissionCode) -> true);

    @Test
    void enabledBiAssemblesRuntimeAdaptersAndAllowsCustomPortsToOverrideDefaults() {
        BiMetrics customMetrics = mock(BiMetrics.class);
        BiRuntimeLog customLog = mock(BiRuntimeLog.class);

        contextRunner
                .withBean(BiMetrics.class, () -> customMetrics)
                .withBean(BiRuntimeLog.class, () -> customLog)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(BiQueryCache.class);
                    assertThat(context.getBean(BiQueryCache.class))
                            .isExactlyInstanceOf(CaffeineBiQueryCache.class);
                    assertThat(context).hasSingleBean(BiDatasetQueryPort.class);
                    assertThat(context.getBean(BiDatasetQueryPort.class))
                            .isExactlyInstanceOf(DataExchangeBiDatasetQueryAdapter.class);
                    assertThat(context).hasSingleBean(BiDatasetRuntime.class);
                    assertThat(context).hasSingleBean(PublishedBiReadService.class);
                    assertThat(context).hasSingleBean(PublishedDashboardQueryService.class);
                    assertThat(context).hasSingleBean(BiCsvExportService.class);
                    assertThat(context).hasSingleBean(BiPngAuthorizationService.class);
                    assertThat(context).hasSingleBean(BiDashboardExportRetentionContributor.class);
                    assertThat(context).hasSingleBean(RetentionCleanupContributor.class);
                    assertThat(context.getBean(BiMetrics.class)).isSameAs(customMetrics);
                    assertThat(context.getBean(BiRuntimeLog.class)).isSameAs(customLog);
                });
    }

    @Test
    void publishedReadServiceUsesConfiguredReleaseAdmissionPort() {
        BiReleaseAccessPort releaseAccess = mock(BiReleaseAccessPort.class);

        contextRunner.withBean(BiReleaseAccessPort.class, () -> releaseAccess)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(ReflectionTestUtils.getField(
                            context.getBean(PublishedBiReadService.class), "releaseAccess"))
                            .isSameAs(releaseAccess);
                });
    }

    @Test
    void autoConfigurationImportDiscoveryIncludesRuntimeAssembly() {
        assertThat(ImportCandidates.load(
                org.springframework.boot.autoconfigure.AutoConfiguration.class,
                getClass().getClassLoader()))
                .contains(BiIamPermissionAutoConfiguration.class.getName())
                .contains(BiRuntimePortAutoConfiguration.class.getName())
                .contains(BiDataExchangeAdapterAutoConfiguration.class.getName())
                .contains(BiRuntimeAutoConfiguration.class.getName());
    }

    @Test
    void runtimeIamPermissionCatalogOverridesApplicationDefaultDenyPort() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        BiIamPermissionAutoConfiguration.class,
                        BiApplicationAutoConfiguration.class,

                   BiRuntimePortAutoConfiguration.class,
                        BiDataExchangeAdapterAutoConfiguration.class,
                        BiRuntimeAutoConfiguration.class))

                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new AppContext(appId, "app-" + appId, "Test App", 1L))
                .withBean(BiDashboardRepository.class, () -> mock(BiDashboardRepository.class))
                .withBean(BiChartRepository.class, () -> mock(BiChartRepository.class))
                .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
                .withBean(BiSemanticRepository.class, () -> mock(BiSemanticRepository.class))
                .withBean(PlatformTransactionManager.class,
                        () -> mock(PlatformTransactionManager.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .withBean(IamPermissionCatalog.class,
                        () -> (appId, permissionCode) -> true)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(BiPermissionCatalogPort.class);
                    assertThat(context.getBean(BiPermissionCatalogPort.class)
                            .isEnabled(1L, "bi:dashboard:export")).isTrue();
                });
    }

    @Test
    void orderedAutoConfigurationsSeeIamFileAndDataExchangeDependencies() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        BiRuntimeAutoConfiguration.class,

                   BiRuntimePortAutoConfiguration.class,
                        BiApplicationAutoConfiguration.class,
                        BiDataExchangeAdapterAutoConfiguration.class,
                        BiIamPermissionAutoConfiguration.class,
                        IamPersistenceAutoConfiguration.class,
                        FileRuntimeAutoConfiguration.class))

                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new AppContext(appId, "app-" + appId, "Test App", 1L))
                .withBean(BiDashboardRepository.class, () -> mock(BiDashboardRepository.class))
                .withBean(BiChartRepository.class, () -> mock(BiChartRepository.class))
                .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
                .withBean(BiSemanticRepository.class, () -> mock(BiSemanticRepository.class))
                .withBean(PlatformTransactionManager.class,
                        () -> mock(PlatformTransactionManager.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(io.saasforge.dataexchange.application.release.ExchangeInstallationQueryReadService.class,
                    () -> mock(io.saasforge.dataexchange.application.release.ExchangeInstallationQueryReadService.class))
            .withBean(PublishedExchangeQueryReadService.class,
                        () -> mock(PublishedExchangeQueryReadService.class))
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(FileRepository.class, () -> mock(FileRepository.class))
                .withBean(IamPermissionCatalog.class,
                        () -> (appId, permissionCode) -> true)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(BiPermissionCatalogPort.class)
                            .isEnabled(1L, "bi:dashboard:view")).isTrue();
                    assertThat(context.getBean(BiDatasetQueryPort.class))
                            .isExactlyInstanceOf(DataExchangeBiDatasetQueryAdapter.class);
                    assertThat(context).hasSingleBean(BiExportFilePort.class);
                    assertThat(context).hasSingleBean(BiCsvExportService.class);
                    assertThat(context).hasSingleBean(BiDashboardExportRetentionContributor.class);

                });
    }

    private static SecurityContext internalUploadContext() {
        return SecurityContext.systemExecution(
                new TenantContext(9L, "tenant", "BUSINESS", "Tenant", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                "trace-bi",
                "bi-export:test",
                Set.of());
    }
}
