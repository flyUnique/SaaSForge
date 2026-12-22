package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.adapter.channel.email.SmtpEmailMessageChannelPort;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.SmtpCredentialSendPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationEmailAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NotificationEmailAutoConfiguration.class));

    @Test
    void keepsSmtpChannelDisabledWithoutExplicitOptIn() {
        contextRunner.run(context -> {
            assertThat(context).doesNotHaveBean("notificationJavaMailSender");
            assertThat(context).doesNotHaveBean("smtpEmailMessageChannelPort");
        });
    }

    @Test
    void enabledAuthenticationRefusesLegacyPasswordAtStartup() {
        contextRunner.withPropertyValues(
                "saasforge.notification.email.enabled=true",
                "saasforge.notification.email.password=legacy-fixture-password"
        ).run(context -> assertThat(context).hasFailed());
    }

    @Test
    void configuresAnUnauthenticatedRelayWithoutAnyCredentialPort() {
        contextRunner.withPropertyValues("saasforge.notification.email.enabled=true",
                "saasforge.notification.email.auth-enabled=false",
                "saasforge.notification.email.ssl-enabled=true",
                "saasforge.notification.email.start-tls-enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            var sender = context.getBean("notificationJavaMailSender", JavaMailSenderImpl.class);
            assertThat(sender.getJavaMailProperties()).containsEntry("mail.smtp.auth", "false");
            assertThat(context.getBean("smtpEmailMessageChannelPort", SmtpEmailMessageChannelPort.class)
                    .requiresProviderExecution()).isFalse();
        });
    }

    @Test
    void configuresNeteaseEnterpriseSmtpChannel() {
        contextRunner
                .withPropertyValues(
                        "saasforge.notification.email.enabled=true",
                        "saasforge.notification.email.owner-scope=GLOBAL",
                        "saasforge.notification.email.connection-id=1",
                        "saasforge.notification.email.max-attachment-count=2",
                        "saasforge.notification.email.max-attachment-total-bytes=1024",
                        "saasforge.notification.email.allowed-attachment-content-types[0]=application/pdf"
                )
                .withBean(EmailAttachmentFilePort.class, EmailAttachmentFilePort::unavailable)
                .withBean(SmtpCredentialSendPort.class, () -> (command, execution, nativeSend) -> {
                    throw new AssertionError("Startup does not open a material lease");
                })
                .run(context -> {
                    assertThat(context).hasBean("notificationJavaMailSender");
                    assertThat(context).hasBean("smtpEmailMessageChannelPort");

                    JavaMailSenderImpl sender = context.getBean("notificationJavaMailSender", JavaMailSenderImpl.class);
                    EmailChannelProperties properties = context.getBean(EmailChannelProperties.class);
                    assertThat(sender.getHost()).isEqualTo("smtphz.qiye.163.com");
                    assertThat(sender.getPort()).isEqualTo(994);
                    assertThat(sender.getUsername()).isNull();
                    assertThat(sender.getPassword()).isNull();
                    assertThat(sender.getJavaMailProperties())
                            .containsEntry("mail.smtp.auth", "false")
                            .containsEntry("mail.smtp.ssl.enable", "true");
                    assertThat(properties.getMaxAttachmentCount()).isEqualTo(2);
                    assertThat(properties.getMaxAttachmentTotalBytes()).isEqualTo(1024);
                    assertThat(properties.getAllowedAttachmentContentTypes()).containsExactly("application/pdf");

                    assertThat(context.getBean("smtpEmailMessageChannelPort"))
                            .isInstanceOf(SmtpEmailMessageChannelPort.class);
                });
    }
}
