package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.channel.sms.RoutingSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.SmsSenderContext;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsSender;
import io.saasforge.notification.adapter.messaging.LocalMessageChannelPort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsRequest;
import io.saasforge.notification.port.sms.tencent.TencentCloudSmsResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationTencentSmsAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NotificationTencentSmsAutoConfiguration.class));

    private final ApplicationContextRunner runtimeContextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    NotificationTencentSmsAutoConfiguration.class,
                    NotificationRuntimeAutoConfiguration.class
            ));

    @Test
    void doesNotRegisterTencentSmsWhenDisabled() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean("smsMessageChannelPort"));
    }

    @Test
    void registersTencentPortWithCompleteEnabledProperties() {
        contextRunner
                .withPropertyValues(enabledTencentProperties())
                .run(context -> {
                    assertThat(context).doesNotHaveBean("smsMessageChannelPort");
                    assertThat(context.getBeansOfType(SmsSender.class).values())
                            .singleElement()
                            .isInstanceOf(TencentCloudSmsSender.class);
                });
    }

    @Test
    void registersLocalSmsFallbackWhenTencentSmsIsDisabled() {
        runtimeContextRunner.run(context -> {
            assertThat(context.getBean("smsMessageChannelPort"))
                    .isInstanceOf(LocalMessageChannelPort.class);
            assertThat(context.getBean("localInboxMessageChannelPort"))
                    .isInstanceOf(LocalMessageChannelPort.class);
            assertThat(smsChannelPorts(context)).hasSize(1);
        });
    }

    @Test
    void replacesLocalSmsFallbackWhenTencentSmsIsEnabled() {
        runtimeContextRunner
                .withPropertyValues(enabledTencentProperties())
                .run(context -> {
                    assertThat(context.getBean("smsMessageChannelPort"))
                            .isInstanceOf(RoutingSmsMessageChannelPort.class);
                    assertThat(context.getBean("localInboxMessageChannelPort"))
                            .isInstanceOf(LocalMessageChannelPort.class);
                    assertThat(smsChannelPorts(context)).hasSize(1);
                    assertThat(context.getBeansOfType(SmsSender.class).values())
                            .singleElement()
                            .isInstanceOf(TencentCloudSmsSender.class);
                });
    }

    @Test
    void explicitRegistrationAssemblesManagedSenderWithLegacyDisabled() {
        runtimeContextRunner
                .withBean(TencentCloudSmsCredentialPort.class, () -> new TencentCloudSmsCredentialPort() {
                    @Override
                    public Target target() {
                        return new Target(URI.create("https://sms.tencentcloudapi.com"), "ap-guangzhou",
                                "registered-tencent", "1400123456", "Fixture", null);
                    }

                    @Override
                    public TencentCloudSmsResponse send(Target target, SendMessageCommand command,
                            NotificationProviderExecution execution, TencentCloudSmsRequest request, AuthorizedSend operation) {
                        throw new AssertionError("Startup cannot obtain Tencent material");
                    }
                })
                .withPropertyValues("saasforge.notification.sms.tencent.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(SmsSender.class).values()).singleElement()
                            .satisfies(sender -> {
                                assertThat(sender.requiresTrustedExecution()).isTrue();
                                assertThat(sender.providerCode()).isEqualTo("registered-tencent");
                            });
                    assertThat(context.getBean("smsMessageChannelPort")).isInstanceOf(RoutingSmsMessageChannelPort.class);
                });
    }

    @Test
    void legacySenderRechecksCutoverBeforeCallingItsCachedSdk() {
        var guarded = new AtomicBoolean();
        contextRunner.withBean(TencentCloudSmsCredentialPort.class, () -> new TencentCloudSmsCredentialPort() {
            @Override public boolean managed() { return false; }
            @Override public Target target() { return null; }

            @Override
            public void requireLegacyRoute() {
                guarded.set(true);
                throw new Denied();
            }

            @Override
            public TencentCloudSmsResponse send(Target target, SendMessageCommand command,
                    NotificationProviderExecution execution, TencentCloudSmsRequest request, AuthorizedSend operation) {
                throw new AssertionError("A legacy sender cannot request managed material");
            }
        }).withPropertyValues(enabledTencentProperties()).run(context -> {
            var sender = context.getBean("tencentCloudSmsSender", SmsSender.class);
            assertThat(sender.requiresTrustedExecution()).isFalse();
            var command = new SendMessageCommand(1L, 1L, 2L, MessageChannel.SMS, MessageContentFormat.PLAIN_TEXT, "legacy-sms", null,
                    RecipientType.PHONE_NUMBER, "fixture", null, null, true, null, null, "1234", null, Map.of(), "fixture");
            assertThat(sender.send(new SmsSenderContext(command, "+85251234567")).errorCode())
                    .isEqualTo("TENCENT_SMS_CREDENTIAL_DENIED");
            assertThat(guarded).isTrue();
        });
    }

    private static String[] enabledTencentProperties() {
        return new String[]{
                "saasforge.notification.sms.tencent.enabled=true",
                "saasforge.notification.sms.tencent.secret-id=test-id",
                "saasforge.notification.sms.tencent.secret-key=test-key",
                "saasforge.notification.sms.tencent.sdk-app-id=1400123456"
        };
    }

    private static java.util.List<MessageChannelPort> smsChannelPorts(
            org.springframework.context.ApplicationContext context
    ) {
        return context.getBeansOfType(MessageChannelPort.class)
                .values()
                .stream()
                .filter(port -> port.channel() == MessageChannel.SMS)
                .toList();
    }
}
