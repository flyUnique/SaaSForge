package io.saasforge.app.context;

import io.saasforge.app.metadatarelease.config.MetadataReleaseWebConfiguration;
import io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialAuthority;
import io.saasforge.app.credential.releasetarget.ReleaseTargetCredentialSlots;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.metadatarelease.port.ReleaseTargetRegistrationPort;
import org.springframework.jdbc.core.JdbcTemplate;
import io.saasforge.app.metadatachange.routing.MetadataRouteConfiguration;
import io.saasforge.metadatarelease.core.routing.RouteRegistry;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.core.routing.RouteObservationService;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import io.saasforge.metadatarelease.port.routing.RouteManagementAccess;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.AppContext;
import io.saasforge.security.TenantContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.PrincipalType;
import io.saasforge.app.metadatarelease.web.MetadataReleaseReceiverController;
import io.saasforge.app.metadatarelease.web.MetadataReleaseWebMapper;
import io.saasforge.metadatarelease.adapter.http.HttpReleaseTransport;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ReleaseBundleService;
import io.saasforge.metadatarelease.core.ReleaseActivationContextService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.core.ReleaseReferenceGuard;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import io.saasforge.metadatarelease.port.ReleaseTransportPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

class MetadataReleaseApplicationContextSmokeTest {

    @Test
    void sharedEnvironmentRegistersPromotionTransportAndBundleServicesByDefault() {
        runner()
                .withPropertyValues("saasforge.env=target-test", "env=DEV")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ReleaseBundleService.class);
                    assertThat(context).hasSingleBean(ReleaseTransportPort.class);
                    assertThat(context).hasSingleBean(ReleasePromotionService.class);
                    assertThat(context).hasSingleBean(ReleaseTargetRegistrationPort.class);
                    assertThat(context.getBean(ReleaseTransportPort.class)).isInstanceOf(HttpReleaseTransport.class);
                    assertThat(ReflectionTestUtils.getField(
                            context.getBean(ReleasePromotionService.class), "environmentId"))
                            .isEqualTo("target-test");
                });
    }

    @Test
    void oldUnverifiedTargetsPreventApplicationStartup() {
        runner().withPropertyValues("saasforge.env=target-test").withAllowBeanDefinitionOverriding(true)
                .withBean(CredentialAdoptionReadiness.class, () -> {
                    var readiness = mock(CredentialAdoptionReadiness.class);
                    doThrow(new IllegalStateException("CREDENTIAL_ADOPTION_MISSING")).when(readiness)
                            .requireReady(ReleaseTargetCredentialSlots.TYPE, ReleaseTargetCredentialSlots.STAGE, false);
                    return readiness;
                })
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().hasRootCauseMessage("CREDENTIAL_ADOPTION_MISSING"));
    }

    @Test
    void missingContributorsDoNotAffectApplicationStartup() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(io.saasforge.app.metadatarelease.config.MetadataReleaseCoreConfiguration.class, io.saasforge.app.metadatarelease.config.MetadataActivationConfiguration.class, MetadataRouteConfiguration.class, MetadataReleaseWebConfiguration.class))
                .withPropertyValues("saasforge.env=target-test")
                .withBean(ReleaseInstallationRepository.class,
                        () -> mock(ReleaseInstallationRepository.class))
                .withBean(ReleasePromotionRepository.class,
                        () -> mock(ReleasePromotionRepository.class))
                .withBean(PortableArtifactJson.class, PortableArtifactJson::new)
                .withBean(MetadataReleaseWebMapper.class,
                        () -> mock(MetadataReleaseWebMapper.class))
                .withBean(MetadataReleaseReceiverController.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ReleasePromotionService.class);
                    assertThat(context).hasSingleBean(MetadataReleaseReceiverController.class);
                });
    }

    @Test
    void registersGenericRouteAuthorityAndObservationWhenItsPortsAreAvailable() {
        routeRunner()
                .withBean(RouteObservationService.ObservationPort.class, () -> {
                    var observations = mock(RouteObservationService.ObservationPort.class);
                    when(observations.resourceType()).thenReturn("REPORT_VERSION");
                    return observations;
                })
                .withBean(ReleaseAdmissionService.class, () -> mock(ReleaseAdmissionService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(RouteRegistry.class);
                    assertThat(context).hasSingleBean(RouteService.class);
                    assertThat(context).hasSingleBean(RouteManagementAccess.class);
                    assertThat(context).hasSingleBean(RouteObservationService.class);
                    assertThat(context).hasSingleBean(ReleaseReferenceGuard.class);
                    assertThat(context).hasSingleBean(RouteObservationService.ObservationPort.class);
                });
    }

    @Test
    void currentRouteManagementUsesTheAuthorizationDecisionAndFailsClosed() {
        routeRunner().run(context -> {
            assertThat(context).hasNotFailed();
            var caller = new SecurityContext(
                    new TenantContext(9L, "tenant-9", "INTERNAL", "Tenant 9", 0L),
                    new AppContext(1L, "app-one", "App One", 0L),
                    new SecurityActor(PrincipalType.SYS_USER, 91L, "Admin", "INTERNAL"),
                    Set.of(), Set.of(), List.of(), "test-route").withSessionId(99L);
            var identity = new MetadataIdentity(MetadataScope.APP, 1L, "REPORT_VERSION", "sales");

            assertThatThrownBy(() -> context.getBean(RouteManagementAccess.class)
                    .require(caller, identity, RouteModels.Action.READ))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class)
                    .hasMessage("Metadata routing access is denied");
            verifyNoInteractions(context.getBean(RouteStore.class));
        });
    }

    @Test
    void registersActivationContextWhenTargetReadPortsAreAvailable() {
        runner()
                .withPropertyValues("saasforge.env=target-test")
                .withBean(RouteRegistry.class, () -> new RouteRegistry(List.of()))
                .withBean(ReleasePreflightService.class, () -> mock(ReleasePreflightService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ReleaseActivationContextService.class);
                });
    }

    @Test
    void missingRouteRegistryLeavesActivationUnavailableWithoutBreakingOtherModules() {
        runner().withPropertyValues("saasforge.env=target-test")
                .withBean(ReleasePreflightService.class, () -> mock(ReleasePreflightService.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ReleaseActivationContextService.class));
    }

    private static ApplicationContextRunner routeRunner() {
        return runner().withPropertyValues("saasforge.env=target-test")
                .withBean(RouteStore.class, () -> mock(RouteStore.class))
                .withBean(AuthorizationPort.class, () -> (context, request) ->
                        PermissionDecision.denied("TEST_DENIED", "No route management grant"));
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(io.saasforge.app.metadatarelease.config.MetadataReleaseCoreConfiguration.class, io.saasforge.app.metadatarelease.config.MetadataActivationConfiguration.class, MetadataRouteConfiguration.class, MetadataReleaseWebConfiguration.class))
                .withBean(ReleaseInstallationRepository.class,
                        () -> mock(ReleaseInstallationRepository.class))
                .withBean(ReleasePromotionRepository.class,
                        () -> mock(ReleasePromotionRepository.class))
                .withBean(PortableArtifactJson.class, PortableArtifactJson::new)
                .withBean(MetadataContributor.class, () -> {
                    MetadataContributor contributor = mock(MetadataContributor.class);
                    when(contributor.resourceType()).thenReturn("REPORT_VERSION");
                    when(contributor.descriptor()).thenReturn(new io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor(
                            "REPORT_VERSION", "REPORT", java.util.Set.of("APP"), 1, "2",
                            io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                            io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED));
                    return contributor;
                })
                .withBean(ReleaseTargetCredentialAuthority.class, () -> mock(ReleaseTargetCredentialAuthority.class))
                .withBean(ReleaseTargetCredentialSlots.class, () -> mock(ReleaseTargetCredentialSlots.class))
                .withBean(CredentialBindingService.class, () -> mock(CredentialBindingService.class))
                .withBean(CredentialBindingRepository.class, () -> mock(CredentialBindingRepository.class))
                .withBean(CredentialRepository.class, () -> mock(CredentialRepository.class))
                .withBean(CredentialAdoptionReadiness.class, () -> mock(CredentialAdoptionReadiness.class))
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(PlatformTransactionManager.class,
                        () -> mock(PlatformTransactionManager.class));
    }
}
