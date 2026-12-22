package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.channel.sms.RoutingSmsMessageChannelPort;
import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedDomesticSmsSender;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedGlobalSmsSender;
import io.saasforge.notification.adapter.messaging.LocalMessageChannelPort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.port.AliyunWrappedSmsCredentialPort;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationAliyunWrappedSmsAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NotificationAliyunWrappedSmsAutoConfiguration.class))
            .withBean(SmsRecipientResolverPort.class,
                    () -> (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Optional.empty());

    private final ApplicationContextRunner runtimeContextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    NotificationAliyunWrappedSmsAutoConfiguration.class,
                    NotificationRuntimeAutoConfiguration.class
            ))
            .withBean(SmsRecipientResolverPort.class,
                    () -> (tenantId, sourceAppId, recipientType, recipientId, addressHash) -> Optional.empty());

    @Test
    void refusesToEnableTheLegacyTokenOnlySender() {
        contextRunner.withPropertyValues(enabledAliyunWrapperProperties())
                .withPropertyValues("saasforge.notification.sms.aliyun-wrapper.token=test-token").run(context ->
                assertThat(context).hasFailed());
    }

    @Test
    void doesNotRegisterAliyunWrapperSmsWhenDisabled() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean("smsMessageChannelPort"));
    }

    @Test
    void registersAliyunWrapperPortWithCompleteEnabledProperties() {
        contextRunner
                .withBean(AliyunWrappedSmsCredentialPort.class, () -> org.mockito.Mockito.mock(AliyunWrappedSmsCredentialPort.class))
                .withPropertyValues(enabledAliyunWrapperProperties())
                .run(context -> {
                    assertThat(context).doesNotHaveBean("smsMessageChannelPort");
                    assertThat(context.getBeansOfType(SmsSender.class).values())
                            .singleElement()
                            .isInstanceOf(AliyunWrappedDomesticSmsSender.class);
                });
    }

    @Test
    void registersAliyunGlobalSenderWhenGlobalPropertiesAreEnabled() {
        contextRunner
                .withBean(AliyunWrappedSmsCredentialPort.class, () -> org.mockito.Mockito.mock(AliyunWrappedSmsCredentialPort.class))
                .withPropertyValues(enabledAliyunWrapperProperties())
                .withPropertyValues(enabledAliyunGlobalProperties())
                .run(context -> assertThat(context.getBeansOfType(SmsSender.class).values())
                        .anySatisfy(sender -> assertThat(sender).isInstanceOf(AliyunWrappedDomesticSmsSender.class))
                        .anySatisfy(sender -> assertThat(sender).isInstanceOf(AliyunWrappedGlobalSmsSender.class)));
    }

    @Test
    void replacesLocalSmsFallbackWhenAliyunWrapperSmsIsEnabled() {
        runtimeContextRunner
                .withBean(AliyunWrappedSmsCredentialPort.class, () -> org.mockito.Mockito.mock(AliyunWrappedSmsCredentialPort.class))
                .withPropertyValues(enabledAliyunWrapperProperties())
                .run(context -> {
                    assertThat(context.getBean("smsMessageChannelPort"))
                            .isInstanceOf(RoutingSmsMessageChannelPort.class);
                    assertThat(context.getBean("localInboxMessageChannelPort"))
                            .isInstanceOf(LocalMessageChannelPort.class);
                    assertThat(smsChannelPorts(context)).hasSize(1);
                    assertThat(context.getBeansOfType(SmsSender.class).values())
                            .singleElement()
                            .isInstanceOf(AliyunWrappedDomesticSmsSender.class);
                });
    }

    private static String[] enabledAliyunWrapperProperties() {
        return new String[]{
                "saasforge.notification.sms.aliyun-wrapper.enabled=true",
                "saasforge.notification.sms.aliyun-wrapper.endpoint=https://example.test/sms/sendSyncSms",
                "saasforge.notification.sms.aliyun-wrapper.api-code=959"
        };
    }

    private static String[] enabledAliyunGlobalProperties() {
        return new String[]{
                "saasforge.notification.sms.aliyun-wrapper.global-enabled=true",
                "saasforge.notification.sms.aliyun-wrapper.global-endpoint=https://example.test/sms/sendBatchMessageToGlobe",
                "saasforge.notification.sms.aliyun-wrapper.global-from=Platform Console",
                "saasforge.notification.sms.aliyun-wrapper.global-region=ap-southeast-5",
                "saasforge.notification.sms.aliyun-wrapper.global-endpoint-override=dysmsapi.ap-southeast-5.aliyuncs.com"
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
