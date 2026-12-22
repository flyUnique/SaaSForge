package io.saasforge.credential.autoconfigure;

import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.testsupport.MemoryCredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.security.SecurityContext;
import io.saasforge.credential.testsupport.CredentialTestContexts;
import io.saasforge.credential.testsupport.MemoryCredentialRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.Base64;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CredentialRuntimeAutoConfiguration.class))
            .withBean(ObjectMapper.class, JsonMapper::new)
            .withBean(CredentialRepository.class, MemoryCredentialRepository::new)
            .withBean(CredentialBindingRepository.class, MemoryCredentialBindingRepository::new)
            .withBean(CredentialUnitOfWork.class, MemoryCredentialRepository::directTransactions);

    @Test
    void assemblesWithoutAnEnableFlagButRefusesSecretWritesWithoutAKeyring() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(CredentialManagementService.class)
                    .hasSingleBean(CredentialCipherPort.class).hasSingleBean(CredentialAccessService.class)
                    .hasSingleBean(CredentialBindingService.class);
            var scope = new CredentialScope(1L, 2L);
            assertThatThrownBy(() -> context.getBean(CredentialManagementService.class)
                    .create(CredentialTestContexts.user(scope), new CreateCredentialCommand(scope,
                            "key", "Test key", new CredentialMaterial.ApiKey("fixture-key"), null)))
                    .hasMessageContaining("CREDENTIAL_KEYRING_UNAVAILABLE");
            assertThat(context.getBean(CredentialRepository.class).findByCode(scope, "key")).isEmpty();
        });
    }

    @Test
    void configuredKeyringProvidesTheWholeManagementChain() {
        runner.withPropertyValues("saasforge.credential.keyring.active-version=v1",
                "saasforge.credential.keyring.keys.v1=" + Base64.getEncoder().encodeToString(new byte[32]))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var scope = new CredentialScope(1L, 2L);
                    assertThat(context.getBean(CredentialManagementService.class).create(
                            CredentialTestContexts.user(scope), new CreateCredentialCommand(scope,
                                    "key", "Test key", new CredentialMaterial.ApiKey("fixture-key"), null)).currentVersion())
                            .isEqualTo(1L);
                });
    }

    @Test
    void registersScopedConsumersAndAppliesPinsThroughDefaultManagementAssembly() {
        var policy = new CredentialConsumerPolicy(CredentialTarget.https(URI.create("https://partner.example/path")),
                0, "b".repeat(64));
        runner.withBean(ScopedCredentialConsumerPort.class, () -> new ScopedCredentialConsumerPort() {
            @Override public String consumerType() { return "ASSEMBLY_FIXTURE"; }
            @Override public CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command) {
                return policy;
            }
            @Override public void lockForUnbinding(SecurityContext context, CredentialBinding binding) {
                throw new UnsupportedOperationException();
            }
            @Override public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
                    CredentialExecution.App execution) {
                throw new UnsupportedOperationException();
            }
        }).withPropertyValues("saasforge.credential.keyring.active-version=v1",
                "saasforge.credential.keyring.keys.v1=" + Base64.getEncoder().encodeToString(new byte[32]))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var scope = CredentialScope.app(1L);
                    var admin = CredentialTestContexts.admin(1L, false, Set.of("credential:app-record:*",
                            "credential:app-binding:write", "credential:app-material:use"));
                    var onlyBinding = CredentialTestContexts.admin(1L, false, Set.of("credential:app-binding:write"));
                    var manager = context.getBean(CredentialManagementService.class);
                    var bindings = context.getBean(CredentialBindingService.class);
                    var root = manager.create(admin, new CreateCredentialCommand(scope, "app-pin", "App pin",
                            new CredentialMaterial.ApiKey("fixture-key"), null));
                    var command = new BindCredentialCommand(scope, root.id(), scope,
                            new CredentialConsumerRef("ASSEMBLY_FIXTURE", 91L), "AUTH", policy,
                            CredentialAuthenticationScheme.API_KEY, 1L);
                    assertThatThrownBy(() -> bindings.bindScoped(onlyBinding, command))
                            .hasMessage("CREDENTIAL_PERMISSION_DENIED");
                    assertThat(bindings.bindScoped(admin, command).consumerPolicy()).isEqualTo(policy);
                    assertThatThrownBy(() -> manager.rotate(admin, new RotateCredentialCommand(scope, root.id(),
                            root.versionNo(), new CredentialMaterial.ApiKey("fixture-replacement"), null)))
                            .hasMessage("CREDENTIAL_MATERIAL_PINNED");
                });
    }

    @Test
    void invalidConfiguredKeyringFailsStartupInsteadOfSilentlyFallingBack() {
        runner.withPropertyValues("saasforge.credential.keyring.active-version=missing",
                "saasforge.credential.keyring.keys.v1=" + Base64.getEncoder().encodeToString(new byte[32]))
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseMessage("CREDENTIAL_KEYRING_CONFIGURATION_INVALID");
                });
    }

    @Test
    void oauthAssemblesByDefaultWithScopedStorageAndParticipatesInSecretRotation() {
        runner.withBean(io.saasforge.credential.port.oauth.OAuthRepository.class,
                io.saasforge.credential.testsupport.MemoryOAuthRepository::new)
                .withPropertyValues("saasforge.credential.keyring.active-version=v1",
                    "saasforge.credential.keyring.keys.v1="+Base64.getEncoder().encodeToString(new byte[32]))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.credential.core.service.OAuthTokenService.class)
                            .hasSingleBean(io.saasforge.credential.port.oauth.OAuthTokenEndpointPort.class);
                    var scope=new CredentialScope(1L,2L);
                    var manager=context.getBean(CredentialManagementService.class);
                    var material=new CredentialMaterial.OAuth2Client(CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"initial",null);
                    var root=manager.create(CredentialTestContexts.user(scope),new CreateCredentialCommand(scope,"oauth","OAuth",material,null));
                    assertThat(manager.rotate(CredentialTestContexts.user(scope),new io.saasforge.credential.core.service.RotateCredentialCommand(
                            scope,root.id(),root.versionNo(),material,null)).currentVersion()).isEqualTo(2);
                });
    }

    @Test
    void emergencyStopRemainsAvailableWhenOAuthProtocolStorageIsUnavailable() {
        runner.withPropertyValues("saasforge.credential.keyring.active-version=v1",
                "saasforge.credential.keyring.keys.v1="+Base64.getEncoder().encodeToString(new byte[32])).run(context -> {
            var scope=new CredentialScope(1L,2L);
            var manager=context.getBean(CredentialManagementService.class);
            var material=new CredentialMaterial.OAuth2Client(CredentialMaterial.ClientAuthentication.CLIENT_SECRET_BASIC,"initial",null);
            var user=CredentialTestContexts.user(scope);
            var root=manager.create(user,new CreateCredentialCommand(scope,"emergency","Emergency",material,null));
            var disabled=manager.changeStatus(user,scope,root.id(),root.versionNo(),io.saasforge.credential.core.model.CredentialStatus.DISABLED);
            assertThat(disabled.status()).isEqualTo(io.saasforge.credential.core.model.CredentialStatus.DISABLED);
            var revoked=manager.changeStatus(user,scope,root.id(),disabled.versionNo(),io.saasforge.credential.core.model.CredentialStatus.REVOKED);
            assertThat(revoked.status()).isEqualTo(io.saasforge.credential.core.model.CredentialStatus.REVOKED);
        });
    }

    @Test
    void browserAuthorityAndNativeHooksAssembleWithAttemptStorageWithoutAnEnableFlag() {
        runner.withConfiguration(AutoConfigurations.of(CredentialOAuthAuthorizationAutoConfiguration.class))
                .withBean(io.saasforge.credential.port.oauth.OAuthRepository.class,io.saasforge.credential.testsupport.MemoryOAuthRepository::new)
                .withBean(io.saasforge.credential.port.oauth.OAuthAttemptRepository.class,io.saasforge.credential.testsupport.MemoryOAuthAttemptRepository::new)
                .withPropertyValues("saasforge.credential.oauth.public-origin=https://console.example","saasforge.credential.oauth.query-logging-sanitized=true")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.credential.core.service.OAuthAuthorizationService.class)
                            .hasSingleBean(io.saasforge.credential.port.oauth.OAuthAuthorizationOperationPort.class)
                            .hasSingleBean(io.saasforge.credential.port.oauth.OAuthInitiatorAuthorizationPort.class);
                    assertThat(context.getBean(io.saasforge.credential.port.oauth.OAuthAuthorizationOperationPort.class))
                            .isSameAs(context.getBean(io.saasforge.credential.core.service.OAuthAuthorizationService.class));
                    var policy=context.getBean(io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy.class);
                    assertThat(policy.callbackUri(42L)).isEqualTo(java.net.URI.create("https://console.example/api/v1/credential-oauth/callback/42"));
                });
    }

    @Test
    void missingCallbackHostKeepsMetadataAssembledAndInvalidConfiguredHostFailsClosed() {
        var browserRunner=runner.withConfiguration(AutoConfigurations.of(CredentialOAuthAuthorizationAutoConfiguration.class))
                .withBean(io.saasforge.credential.port.oauth.OAuthRepository.class,io.saasforge.credential.testsupport.MemoryOAuthRepository::new)
                .withBean(io.saasforge.credential.port.oauth.OAuthAttemptRepository.class,io.saasforge.credential.testsupport.MemoryOAuthAttemptRepository::new);
        browserRunner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(CredentialManagementService.class);
            assertThat(context.getBean(io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy.class).publicOrigin()).isNull();
        });
        browserRunner.withPropertyValues("saasforge.credential.oauth.public-origin=http://unsafe.example").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseMessage("OAUTH_BROWSER_CONFIGURATION_INVALID");
        });
    }
    @Test
    void secretMaintenanceAndRetentionAssembleWithTrackedCipherWithoutEnableFlags() {
        runner.withConfiguration(AutoConfigurations.of(CredentialOAuthAuthorizationAutoConfiguration.class, CredentialRetentionAutoConfiguration.class,
                CredentialSharedRetentionAutoConfiguration.class))
                .withBean(io.saasforge.credential.port.oauth.OAuthRepository.class,io.saasforge.credential.testsupport.MemoryOAuthRepository::new)
                .withBean(io.saasforge.credential.port.oauth.OAuthAttemptRepository.class,io.saasforge.credential.testsupport.MemoryOAuthAttemptRepository::new)
                .withBean(io.saasforge.credential.port.CredentialEnvelopeStore.class,()->org.mockito.Mockito.mock(io.saasforge.credential.port.CredentialEnvelopeStore.class))
                .withBean(io.saasforge.credential.port.CredentialRetentionScanPort.class,()->org.mockito.Mockito.mock(io.saasforge.credential.port.CredentialRetentionScanPort.class))
                .withPropertyValues("saasforge.credential.keyring.active-version=v1","saasforge.credential.keyring.keys.v1="+Base64.getEncoder().encodeToString(new byte[32]))
                .run(context->{
                    assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.credential.core.service.OAuthTlsSupport.class)
                            .hasSingleBean(io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService.class)
                            .hasSingleBean(io.saasforge.credential.core.service.CredentialSecretRetentionService.class);
                    assertThat(context.getBean(CredentialCipherPort.class)).isInstanceOf(io.saasforge.credential.adapter.maintenance.TrackedCredentialCipher.class);
                    assertThat(context.getBeansOfType(io.saasforge.credential.adapter.maintenance.CredentialSecretRetentionContributor.class)
                            .values()).extracting(io.saasforge.credential.adapter.maintenance.CredentialSecretRetentionContributor::targetCode)
                            .containsExactlyInAnyOrder("credential-secret-material", "credential-app-secret-material", "credential-platform-secret-material");
                    var tenant = context.getBean("credentialSecretRetentionContributor",
                            io.saasforge.credential.adapter.maintenance.CredentialSecretRetentionContributor.class);
                    assertThat(tenant.supportsHolds()).isFalse();
                    assertThat(tenant.resourceScope()).isEqualTo(io.saasforge.retention.core.RetentionResourceScope.APP);
                });
    }

    @Test
    void sharedRetentionAssemblesWithoutOAuthExecution() {
        runner.withConfiguration(AutoConfigurations.of(CredentialRetentionAutoConfiguration.class, CredentialSharedRetentionAutoConfiguration.class))
                .withBean(io.saasforge.credential.port.CredentialEnvelopeStore.class,
                        () -> org.mockito.Mockito.mock(io.saasforge.credential.port.CredentialEnvelopeStore.class))
                .withBean(io.saasforge.credential.port.CredentialRetentionScanPort.class,
                        () -> org.mockito.Mockito.mock(io.saasforge.credential.port.CredentialRetentionScanPort.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(io.saasforge.credential.core.service.OAuthTokenService.class);
                    var contributors = context.getBeansOfType(io.saasforge.credential.adapter.maintenance.CredentialSecretRetentionContributor.class).values();
                    assertThat(contributors).extracting(io.saasforge.credential.adapter.maintenance.CredentialSecretRetentionContributor::targetCode)
                            .containsExactlyInAnyOrder("credential-app-secret-material", "credential-platform-secret-material");
                    assertThat(contributors).allSatisfy(contributor -> {
                        assertThat(contributor.supportsHolds()).isFalse();
                        assertThat(contributor.resourceScope()).isEqualTo(io.saasforge.retention.core.RetentionResourceScope.PLATFORM);
                    });
                });
    }
}
