package io.saasforge.bi.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.dashboard.BiDashboardApplicationService;
import io.saasforge.bi.application.dashboard.BiDashboardValidator;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.dataset.PublishedQueryCatalogService;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class BiApplicationAutoConfigurationTest {

    private final ApplicationContextRunner withoutAudit = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(BiApplicationAutoConfiguration.class))
            .withBean(BiDashboardRepository.class, () -> mock(BiDashboardRepository.class))
            .withBean(BiChartRepository.class, () -> mock(BiChartRepository.class))
            .withBean(BiDatasetRepository.class, () -> mock(BiDatasetRepository.class))
            .withBean(BiSemanticRepository.class, () -> mock(BiSemanticRepository.class))
            .withBean(io.saasforge.bi.application.port.BiNativePublicationRepository.class,
                    () -> mock(io.saasforge.bi.application.port.BiNativePublicationRepository.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));

    private final ApplicationContextRunner contextRunner = withoutAudit;

    @Test
    void assemblesMetadataManagementWithoutCentralAudit() {
        withoutAudit.run(context -> assertThat(context).hasNotFailed().hasSingleBean(BiDashboardApplicationService.class));
    }

    @Test
    void registersDashboardApplicationServiceWithDefaultDenyPermissionCatalog() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(BiPermissionCatalogPort.class);
            assertThat(context.getBean(BiPermissionCatalogPort.class)
                    .isEnabled(1L, "bi:dashboard:view")).isFalse();
            assertThat(context).hasSingleBean(BiDashboardApplicationService.class);
            assertThat(context).hasSingleBean(BiDashboardValidator.class);
            assertThat(context).hasSingleBean(io.saasforge.bi.application.port.BiDashboardRendererCatalogPort.class);
            assertThat(context.getBean(io.saasforge.bi.application.port.BiDashboardRendererCatalogPort.class).find("UNDEPLOYED")).isEmpty();
        });
    }

    @Test
    void deployedRendererContractsAreAssembledOnceAndInjectedIntoNativeValidator() {
        var definition = new io.saasforge.bi.application.port.BiDashboardRendererDefinition(
                "EXTENSION", "v1", java.util.Map.of("main", true), java.util.Map.of());
        contextRunner.withBean(io.saasforge.bi.application.port.BiDashboardRendererDefinition.class, () -> definition).run(context -> {
            assertThat(context).hasNotFailed();
            var catalog = context.getBean(io.saasforge.bi.application.port.BiDashboardRendererCatalogPort.class);
            assertThat(catalog.find("EXTENSION")).contains(definition);
            assertThat(org.springframework.test.util.ReflectionTestUtils.getField(context.getBean(BiDashboardValidator.class), "renderers"))
                    .isSameAs(catalog);
        });
    }

    @Test
    void externalPermissionCatalogOverridesDefaultDenyPort() {
        BiPermissionCatalogPort allow = (appId, permissionCode) -> true;

        contextRunner.withBean(BiPermissionCatalogPort.class, () -> allow)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(BiPermissionCatalogPort.class);
                    assertThat(context.getBean(BiPermissionCatalogPort.class)).isSameAs(allow);
                    assertThat(context).hasSingleBean(BiDashboardApplicationService.class);
                });
    }

    @Test
    void datasetApplicationAssemblyExposesPublishedQueryCatalogForWebController() {
        contextRunner.withBean(BiDatasetQueryPort.class, () -> mock(BiDatasetQueryPort.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(BiDatasetApplicationService.class);
                    assertThat(context).hasSingleBean(PublishedQueryCatalogService.class);
                    assertThat(context).hasSingleBean(BiMetadataReleaseService.class);
                });
    }

    @Test
    void missingRepositoryBacksOffWithoutPartialServiceAssembly() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(BiApplicationAutoConfiguration.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(BiDashboardApplicationService.class);
                });
    }

    @Test
    void autoConfigurationImportDiscoveryIncludesBiApplication() {
        assertThat(ImportCandidates.load(
                org.springframework.boot.autoconfigure.AutoConfiguration.class,
                getClass().getClassLoader()))
                .contains(BiApplicationAutoConfiguration.class.getName());
    }
}
