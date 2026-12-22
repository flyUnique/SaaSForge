package io.saasforge.verification.autoconfigure;

import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.autoconfigure.NotificationEmailAutoConfiguration;
import io.saasforge.notification.autoconfigure.NotificationRuntimeAutoConfiguration;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.notification.port.SmtpCredentialSendPort;
import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.verification.application.GrantAuthenticationService;
import io.saasforge.verification.application.GrantApplicationService;
import io.saasforge.verification.application.VerificationApplicationService;
import io.saasforge.verification.application.VerificationFailureRecorder;
import io.saasforge.verification.application.VerificationPurposePolicy;
import io.saasforge.verification.application.VerificationPurposePolicyRegistry;
import io.saasforge.verification.adapter.notification.VerificationEmailRecipientResolver;
import io.saasforge.verification.domain.VerificationEventDefinitionProvider;
import io.saasforge.verification.domain.VerificationGrantType;
import io.saasforge.verification.domain.VerificationPurpose;
import io.saasforge.verification.port.VerificationCodeHasher;
import io.saasforge.verification.port.VerificationEmailMasker;
import io.saasforge.verification.port.VerificationEmailNormalizer;
import io.saasforge.verification.port.VerificationNotificationPort;
import io.saasforge.verification.port.VerificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class VerificationRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    VerificationRuntimeAutoConfiguration.class,
                    VerificationNotificationAutoConfiguration.class,
                    VerificationWorkflowAutoConfiguration.class
            ))
            .withBean(VerificationRepository.class, () -> mock(VerificationRepository.class));

    private final ApplicationContextRunner emailDeliveryContextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    VerificationSmsResolverAutoConfiguration.class,
                    VerificationRuntimeAutoConfiguration.class,
                    VerificationNotificationAutoConfiguration.class,
                    VerificationWorkflowAutoConfiguration.class,
                    NotificationEmailAutoConfiguration.class,
                    NotificationRuntimeAutoConfiguration.class
            ))
            .withBean(VerificationRepository.class, () -> mock(VerificationRepository.class))
            .withBean(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class, () -> org.mockito.Mockito.mock(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class))
                .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
            .withBean(MessageDeliveryDispatchPort.class, () -> mock(MessageDeliveryDispatchPort.class))
            .withBean(EventCatalog.class, () -> mock(EventCatalog.class))
            .withBean(ActionCatalog.class, () -> mock(ActionCatalog.class));

    @Test
    void notificationSecretCipherReusesExistingCodeSecretWithoutNewRequiredProperties() {
        contextRunner.withPropertyValues("saasforge.verification.code-secret=test-existing-secret").run(context -> {
            assertThat(context).hasSingleBean(io.saasforge.notification.application.NotificationSecretCodec.class);
            var codec = context.getBean(io.saasforge.notification.application.NotificationSecretCodec.class);
            var now = java.time.Instant.parse("2026-10-16T00:00:00Z");
            var sealed = codec.seal(1L, 2L, 3L, now.plusSeconds(30), "123456");
            assertThat(codec.open(1L, 2L, 3L, sealed, now)).isEqualTo("123456");
        });
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(io.saasforge.notification.application.NotificationSecretCodec.class));
    }

    @Test
    void runsBeforeNotificationRuntimeAndEmailAutoConfigurations() {
        AutoConfiguration autoConfiguration = VerificationRuntimeAutoConfiguration.class
                .getAnnotation(AutoConfiguration.class);

        assertThat(autoConfiguration.beforeName()).containsExactlyInAnyOrder(
                "io.saasforge.notification.autoconfigure.NotificationRuntimeAutoConfiguration",
                "io.saasforge.notification.autoconfigure.NotificationEmailAutoConfiguration"
        );
    }

    @Test
    void registersVerificationEventDefinitionProvider() {
        contextRunner.run(context -> assertThat(context)
                .hasSingleBean(VerificationEventDefinitionProvider.class));
    }

    @Test
    void registersIndependentVerificationFailureRecorder() {
        contextRunner.run(context -> assertThat(context)
                .hasSingleBean(VerificationFailureRecorder.class));
    }

    @Test
    void registersVerificationPurposePolicyRegistryFromAvailablePolicies() {
        VerificationPurpose purpose = VerificationPurpose.of("TEST_ACTION");
        VerificationPurposePolicy policy = new VerificationPurposePolicy() {
            @Override
            public Long sourceAppId() {
                return 42L;
            }

            @Override
            public VerificationPurpose purpose() {
                return purpose;
            }

            @Override
            public VerificationGrantType initialGrantType() {
                return VerificationGrantType.ENTRY;
            }

            @Override
            public Set<String> sessionGrantScopes() {
                return Set.of("verification:test");
            }

            @Override
            public Duration sessionGrantTtl() {
                return Duration.ofMinutes(5);
            }
        };

        contextRunner
                .withBean(VerificationPurposePolicy.class, () -> policy)
                .run(context -> {
                    VerificationPurposePolicyRegistry registry = context.getBean(VerificationPurposePolicyRegistry.class);

                    assertThat(context).hasSingleBean(VerificationPurposePolicyRegistry.class);
                    assertThat(registry.requirePolicy(42L, purpose)).isSameAs(policy);
                });
    }

    @Test
    void registersVerificationEmailNormalizer() {
        contextRunner.run(context -> {
            VerificationEmailNormalizer normalizer = context.getBean(VerificationEmailNormalizer.class);

            assertThat(context).hasSingleBean(VerificationEmailNormalizer.class);
            assertThat(normalizer.normalize(" Alice@Example.COM ")).isEqualTo("Alice@example.com");
            assertThat(normalizer.normalize("a@b@example.com")).isNull();
            assertThat(normalizer.normalize("@example.com")).isNull();
            assertThat(normalizer.normalize("a@ ")).isNull();
            assertThat(normalizer.normalize("a".repeat(308) + "@example.com")).isEqualTo(
                    "a".repeat(308) + "@example.com"
            );
            assertThat(normalizer.normalize("a".repeat(309) + "@example.com")).isNull();
        });
    }

    @Test
    void registersVerificationEmailMasker() {
        contextRunner.run(context -> {
            VerificationEmailMasker masker = context.getBean(VerificationEmailMasker.class);

            assertThat(context).hasSingleBean(VerificationEmailMasker.class);
            assertThat(masker.mask("Alice@example.com")).isEqualTo("A***@example.com");
            assertThat(masker.mask("a@example.com")).isEqualTo("a***@example.com");
            assertThat(masker.mask(" ")).isEmpty();
        });
    }

    @Test
    void keepsUserProvidedVerificationEmailNormalizer() {
        VerificationEmailNormalizer customNormalizer = value -> "custom@example.com";

        contextRunner
                .withBean(VerificationEmailNormalizer.class, () -> customNormalizer)
                .run(context -> assertThat(context.getBean(VerificationEmailNormalizer.class)).isSameAs(customNormalizer));
    }

    @Test
    void keepsUserProvidedVerificationEmailMasker() {
        VerificationEmailMasker customMasker = value -> "custom-mask";

        contextRunner
                .withBean(VerificationEmailMasker.class, () -> customMasker)
                .run(context -> assertThat(context.getBean(VerificationEmailMasker.class)).isSameAs(customMasker));
    }

    @Test
    void keepsUserProvidedVerificationEventDefinitionProvider() {
        VerificationEventDefinitionProvider customProvider = new VerificationEventDefinitionProvider();

        contextRunner
                .withBean(VerificationEventDefinitionProvider.class, () -> customProvider)
                .run(context -> assertThat(context.getBean(VerificationEventDefinitionProvider.class))
                        .isSameAs(customProvider));
    }

    @Test
    void registersGrantAuthenticationServiceWhenSecretIsConfigured() {
        contextRunner
                .withPropertyValues("saasforge.verification.grant.secret=test-secret")
                .run(context -> assertThat(context)
                        .hasSingleBean(GrantAuthenticationService.class)
                        .hasSingleBean(GrantApplicationService.class));
    }

    @Test
    void backsOffWhenGrantAuthenticationServiceAlreadyExists() {
        GrantAuthenticationService customService = mock(GrantAuthenticationService.class);

        contextRunner
                .withPropertyValues("saasforge.verification.grant.secret=test-secret")
                .withBean(GrantAuthenticationService.class, () -> customService)
                .run(context -> assertThat(context).getBean(GrantAuthenticationService.class).isSameAs(customService));
    }

    @Test
    void doesNotRegisterGrantAuthenticationServiceWhenSecretIsMissing() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(GrantAuthenticationService.class));
    }

    @Test
    void failsWhenBlankGrantSecretIsExplicitlyConfigured() {
        contextRunner
                .withPropertyValues("saasforge.verification.grant.secret=")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void registersChallengeWorkflowWhenCodeSecretAndNotificationPortAreConfigured() {
        contextRunner
                .withPropertyValues("saasforge.verification.code-secret=test-code-secret")
                .withBean(VerificationNotificationPort.class, () -> mock(VerificationNotificationPort.class))
                .run(context -> assertThat(context)
                        .hasSingleBean(VerificationCodeHasher.class)
                        .hasSingleBean(VerificationApplicationService.class));
    }

    @Test
    void composesEmailVerificationWorkflowWithRealEmailAutoConfiguration() {
        emailDeliveryContextRunner
                .withPropertyValues(
                        "saasforge.verification.code-secret=test-code-secret",
                        "saasforge.notification.email.enabled=true",
                        "saasforge.notification.email.host=localhost",
                        "saasforge.notification.email.connection-id=1",
                        "saasforge.notification.email.owner-scope=GLOBAL",
                        "spring.mail.host=localhost"
                )
                .withBean(SmtpCredentialSendPort.class, () -> (command, execution, nativeSend) -> {
                    throw new AssertionError("Startup does not open a material lease");
                })
                .run(context -> assertThat(context)
                        .hasSingleBean(VerificationEmailNormalizer.class)
                        .hasSingleBean(VerificationEmailRecipientResolver.class)
                        .hasBean("smtpEmailMessageChannelPort")
                        .hasSingleBean(VerificationApplicationService.class));
    }

    @Test
    void registersVerificationNotificationPortWhenNotificationApplicationServiceExists() {
        contextRunner
                .withBean(NotificationApplicationService.class, () -> mock(NotificationApplicationService.class))
                .run(context -> assertThat(context).hasSingleBean(VerificationNotificationPort.class));
    }

    @Test
    void assemblesChallengeWorkflowWithDefaultNotificationBridge() {
        contextRunner
                .withPropertyValues("saasforge.verification.code-secret=test-code-secret")
                .withBean(NotificationApplicationService.class, () -> mock(NotificationApplicationService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(VerificationNotificationPort.class))
                            .isInstanceOf(io.saasforge.verification.adapter.notification.NotificationVerificationNotificationPort.class);
                    assertThat(context).hasSingleBean(VerificationApplicationService.class);
                });
    }

    @Test
    void customNotificationPortOverridesDefaultBridgeWithoutDisablingWorkflow() {
        var custom = mock(VerificationNotificationPort.class);
        contextRunner
                .withPropertyValues("saasforge.verification.code-secret=test-code-secret")
                .withBean(NotificationApplicationService.class, () -> mock(NotificationApplicationService.class))
                .withBean(VerificationNotificationPort.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(VerificationNotificationPort.class)).isSameAs(custom);
                    assertThat(context).hasSingleBean(VerificationApplicationService.class);
                });
    }

    @Test
    void missingNotificationDependencyDoesNotExposeAnUnusableWorkflow() {
        contextRunner
                .withPropertyValues("saasforge.verification.code-secret=test-code-secret")
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(VerificationNotificationPort.class)
                        .doesNotHaveBean(VerificationApplicationService.class));
    }

    @Test
    void doesNotRegisterChallengeWorkflowWhenCodeSecretIsMissing() {
        contextRunner
                .withBean(VerificationNotificationPort.class, () -> mock(VerificationNotificationPort.class))
                .run(context -> assertThat(context).doesNotHaveBean(VerificationApplicationService.class));
    }

    @Test
    void failsWhenBlankCodeSecretIsExplicitlyConfigured() {
        contextRunner
                .withPropertyValues("saasforge.verification.code-secret=")
                .withBean(VerificationNotificationPort.class, () -> mock(VerificationNotificationPort.class))
                .run(context -> assertThat(context).hasFailed());
    }
}
