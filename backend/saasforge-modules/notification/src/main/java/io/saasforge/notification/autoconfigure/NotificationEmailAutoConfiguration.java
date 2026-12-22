package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.adapter.channel.email.SmtpEmailMessageChannelPort;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.EmailRecipientResolverPort;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.SmtpCredentialSendPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Properties;

@AutoConfiguration(before = NotificationRuntimeAutoConfiguration.class)
@ConditionalOnClass(JavaMailSender.class)
@EnableConfigurationProperties(EmailChannelProperties.class)
public class NotificationEmailAutoConfiguration {

    @Bean("notificationJavaMailSender")
    @ConditionalOnProperty(prefix = "saasforge.notification.email", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(name = "notificationJavaMailSender")
    public JavaMailSender notificationJavaMailSender(EmailChannelProperties properties,
            ObjectProvider<SmtpCredentialSendPort> credentials) {
        properties.validate();
        if (properties.isAuthEnabled() && credentials.getIfAvailable() == null) {
            throw new IllegalStateException("SMTP_MANAGED_AUTHENTICATION_UNAVAILABLE");
        }
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setProtocol("smtp");
        sender.setHost(properties.getHost());
        sender.setPort(properties.getPort());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());

        Properties mailProperties = sender.getJavaMailProperties();
        mailProperties.setProperty("mail.smtp.auth", "false");
        mailProperties.setProperty("mail.smtp.ssl.enable", String.valueOf(properties.isSslEnabled()));
        mailProperties.setProperty("mail.smtp.ssl.trust", properties.getHost());
        mailProperties.setProperty("mail.smtp.starttls.enable", String.valueOf(properties.isStartTlsEnabled()));
        mailProperties.setProperty("mail.smtp.starttls.required", String.valueOf(properties.isStartTlsEnabled()));
        mailProperties.setProperty("mail.smtp.connectiontimeout", timeoutMillis(properties.getConnectionTimeout()));
        mailProperties.setProperty("mail.smtp.timeout", timeoutMillis(properties.getReadTimeout()));
        mailProperties.setProperty("mail.smtp.writetimeout", timeoutMillis(properties.getWriteTimeout()));
        mailProperties.setProperty("mail.smtp.quitwait", "false");
        return sender;
    }

    @Bean("smtpEmailMessageChannelPort")
    @ConditionalOnProperty(prefix = "saasforge.notification.email", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(name = "smtpEmailMessageChannelPort")
    public MessageChannelPort smtpEmailMessageChannelPort(
            @Qualifier("notificationJavaMailSender") JavaMailSender mailSender,
            EmailChannelProperties properties,
            List<EmailRecipientResolverPort> recipientResolvers,
            ObjectProvider<EmailAttachmentFilePort> attachmentFilePort,
            ObjectProvider<SmtpCredentialSendPort> credentials,
            ObjectProvider<Clock> clocks
    ) {
        return new SmtpEmailMessageChannelPort(
                mailSender,
                properties,
                recipientResolvers,
                attachmentFilePort.getIfAvailable(EmailAttachmentFilePort::unavailable),
                credentials.getIfAvailable(),
                clocks.getIfAvailable(Clock::systemUTC)
        );
    }

    private static String timeoutMillis(java.time.Duration duration) {
        return String.valueOf(duration.toMillis());
    }
}
