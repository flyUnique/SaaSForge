package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.WorkflowMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.WorkflowPortableArtifactExporter;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.EnvironmentBindingRegistry;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.InstallationPreparationCoordinator;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import io.saasforge.metadatarelease.core.ReleaseBundleService;
import io.saasforge.metadatarelease.core.ReleaseInstallationService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationRepository;
import io.saasforge.metadatarelease.port.PreparationExecutionPort;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService;
import io.saasforge.app.metadatachange.routing.MetadataRouteConfiguration;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort;
import io.saasforge.app.metadatarelease.adapter.SessionValidatedReleaseAuthorizationAdapter;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.PermissionDecision;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class MetadataRuntimeModuleIndependenceTest {
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final WorkflowTemplateInstallationService workflow = mock(WorkflowTemplateInstallationService.class);
    private final WorkflowPortableArtifactExporter exporter = mock(WorkflowPortableArtifactExporter.class);
    private final DataSource database = mock(DataSource.class);
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final WorkflowMetadataContributor contributor = new WorkflowMetadataContributor(workflow, exporter, materials,
            json, new tools.jackson.databind.json.JsonMapper(), Clock.systemUTC());

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(MetadataReleaseRuntimeConfiguration.class, MetadataReleaseRequesterConfiguration.class, MetadataRouteConfiguration.class, MetadataApplicationConfiguration.class))

                .withBean(WorkflowMetadataContributor.class, () -> contributor)
                .withBean(PortableArtifactJson.class, () -> json)
                .withBean(ReleaseBundleService.class, () -> new ReleaseBundleService(List.of(contributor)))
                .withBean(ReleaseInstallationRepository.class, () -> mock(ReleaseInstallationRepository.class))
                .withBean(EnvironmentBindingRepository.class, () -> mock(EnvironmentBindingRepository.class))
                .withBean(InstallationMaterialRepository.class, () -> materials)
                .withBean(PreparationExecutionPort.class, () -> mock(PreparationExecutionPort.class))
                .withBean(InstallationOwnerResolver.class, () -> mock(InstallationOwnerResolver.class))
                .withBean(EnvironmentBindingRegistry.class, () -> new EnvironmentBindingRegistry(List.of(),
                        mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)))
                .withBean(ReleaseAttachmentService.class, () -> mock(ReleaseAttachmentService.class))
                .withBean(MetadataApplicationRepository.class, () -> mock(MetadataApplicationRepository.class))

                .withBean(RouteStore.class, () -> mock(RouteStore.class))

                .withBean(AuthorizationPort.class, () -> (context, request) ->
                        PermissionDecision.denied("TEST_DENIED", "No route management grant"))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(IamAccessRepository.class, () -> mock(IamAccessRepository.class))
                .withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class))
                .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .withBean(DataSource.class, () -> database)
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(Clock.class, Clock::systemUTC);
    }

    @Test
    void workflowOnlyRegistersSharedPreparationAndApplicationWithoutReportingOrExchange() {
        runner().run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ReleasePreflightService.class)
                    .hasSingleBean(InstallationPreparationCoordinator.class).hasSingleBean(ReleaseInstallationService.class)
                    .hasSingleBean(MetadataApplicationService.class).hasSingleBean(RouteRegistry.class)
                    .hasSingleBean(RouteService.class);
            assertThat(context.getBean(LiveReleaseAuthorizationPort.class))
                    .isInstanceOf(SessionValidatedReleaseAuthorizationAdapter.class);
            verifyNoInteractions(workflow, exporter, materials, database);
        });
    }

    @Test
    void incompleteMechanismLeavesNoUnusableSharedRuntime() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(MetadataReleaseRuntimeConfiguration.class, MetadataReleaseRequesterConfiguration.class, MetadataRouteConfiguration.class, MetadataApplicationConfiguration.class))
                .withBean(WorkflowMetadataContributor.class, () -> contributor)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ReleasePreflightService.class)
                        .doesNotHaveBean(InstallationPreparationCoordinator.class).doesNotHaveBean(ReleaseInstallationService.class)
                        .doesNotHaveBean(MetadataApplicationService.class));
    }
}
