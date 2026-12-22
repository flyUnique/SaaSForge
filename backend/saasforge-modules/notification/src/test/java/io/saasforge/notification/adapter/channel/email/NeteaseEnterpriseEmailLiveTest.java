package io.saasforge.notification.adapter.channel.email;

import io.saasforge.event.action.DefaultActionCatalog;
import io.saasforge.event.catalog.DefaultEventCatalog;
import io.saasforge.notification.adapter.memory.InMemoryNotificationRepository;
import io.saasforge.notification.application.CreateMessageTemplateCommand;
import io.saasforge.notification.application.DispatchMessageDeliveryCommand;
import io.saasforge.notification.application.MessageRequestResult;
import io.saasforge.notification.application.MessageRuleValidator;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationRuleCatalog;
import io.saasforge.notification.application.PublishMessageTemplateCommand;
import io.saasforge.notification.application.SendManualNotificationCommand;
import io.saasforge.notification.application.SimpleMessageTemplateRenderer;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.TemplateVariableSchemaParser;
import io.saasforge.notification.application.recipient.FixedRecipientsStrategyResolver;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.RecipientChannelPlanner;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBindingJsonCodec;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "NOTIFICATION_EMAIL_LIVE_TEST", matches = "true")
class NeteaseEnterpriseEmailLiveTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-10T04:00:00Z"), ZoneOffset.UTC);

    @Test
    void sendsEmailThroughNotificationApplicationChain() {
        EmailChannelProperties properties = propertiesFromEnvironment();
        JavaMailSenderImpl mailSender = new JavaMailSenderImpl();
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        AtomicLong ids = new AtomicLong(1000L);
        var publicationCatalog1 = new NotificationRuleCatalog(repository);
        NotificationApplicationService service = new NotificationApplicationService(
                repository,
                publicationCatalog1,
                new MessageRuleValidator(
                        new DefaultEventCatalog(List.of()),
                        new DefaultActionCatalog(List.of()),
                        repository,
                        new TemplateVariableSchemaParser()
                ),
                new SimpleMessageTemplateRenderer(),
                List.of(new SmtpEmailMessageChannelPort(mailSender, properties, List.of(), EmailAttachmentFilePort.unavailable(),
                        (command, execution, send) -> send.send(
                                environment("NOTIFICATION_EMAIL_USERNAME", "notification@saasforge.example"),
                                requiredEnvironment("NOTIFICATION_EMAIL_PASSWORD"), execution.deadline(), () -> { }, () -> { }, () -> { }), CLOCK)),
                org.mockito.Mockito.mock(MessageDeliveryDispatchPort.class),
                new MessageRecipientStrategyCatalog(List.of(new FixedRecipientsStrategyResolver())),
                new RecipientStrategyBindingJsonCodec(),
                new RecipientChannelPlanner(),
                ids::incrementAndGet,
                CLOCK,
                io.saasforge.notification.adapter.memory.MessageEventRulePublicationFixture.create(repository, CLOCK)
        );
        MessageTemplate template = service.publishTemplate(new PublishMessageTemplateCommand(
                context(), io.saasforge.metadata.MetadataScope.TENANT,
                service.createTemplate(new CreateMessageTemplateCommand(
                        context(), io.saasforge.metadata.MetadataScope.TENANT,
                        "netease_email_live_test",
                        "网易企业邮箱链路测试",
                        MessageChannel.EMAIL,
                        MessageType.OPERATIONS,
                        "zh-HK",
                        1,
                        "SaaSForge 邮件通知链路测试",
                        "<p>SaaSForge 邮件通知链路已成功接入网易企业邮箱 SMTP。</p>",
                        null,
                        "{}",
                        "{}"
                )).id()
        ));
        MessageRequestResult request = service.sendManual(new SendManualNotificationCommand(
                context(),
                MessageType.OPERATIONS,
                "notification_email_test",
                "netease-20260710",
                Map.of(),
                List.of(new TemplateBinding(MessageChannel.EMAIL, template.templateCode(), true)),
                List.of(new RecipientStrategyBinding(
                        "FIXED_RECIPIENTS",
                        List.of(MessageChannel.EMAIL),
                        true,
                        Map.of("recipients", List.of(Map.of(
                                "recipientType", RecipientType.EMAIL_ADDRESS.name(),
                                "recipientId", "netease-live-test-recipient",
                                "addressHash", "netease-live-test-recipient",
                                "addressMask", "n*******@example.invalid",
                                "channels", List.of(MessageChannel.EMAIL.name())
                        )))
                )),
                "netease-email-live-test-20260710",
                0
        ));

        MessageDelivery delivery = service.dispatchDelivery(new DispatchMessageDeliveryCommand(
                context(),
                request.deliveries().getFirst().id()
        ));

        assertThat(delivery.status())
                .withFailMessage(
                        "SMTP delivery failed: %s - %s",
                        delivery.providerErrorCode(),
                        delivery.providerErrorMessage()
                )
                .isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(delivery.providerCode()).isEqualTo("netease-enterprise-smtp");
        assertThat(delivery.providerMessageId()).startsWith("saasforge-email-");
    }

    private static EmailChannelProperties propertiesFromEnvironment() {
        EmailChannelProperties properties = new EmailChannelProperties();
        properties.setOwnerScope(io.saasforge.metadata.MetadataScope.GLOBAL);
        properties.setHost(environment("NOTIFICATION_EMAIL_HOST", properties.getHost()));
        properties.setPort(Integer.parseInt(environment(
                "NOTIFICATION_EMAIL_PORT",
                String.valueOf(properties.getPort())
        )));
        properties.setFromAddress(environment(
                "NOTIFICATION_EMAIL_FROM_ADDRESS",
                properties.getFromAddress()
        ));
        properties.setRecipientAddress(environment(
                "NOTIFICATION_EMAIL_TO_ADDRESS",
                properties.getRecipientAddress()
        ));
        return properties;
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " must be set for the live email test");
        }
        return value;
    }

    private static String environment(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYSTEM, null, "Email Live Test", null),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-email-live-test"
        );
    }
}
