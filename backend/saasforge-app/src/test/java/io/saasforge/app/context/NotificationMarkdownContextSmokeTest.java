package io.saasforge.app.context;

import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.notification.application.InboxMessageViewFactory;
import io.saasforge.notification.application.MarkdownMessageBodyRenderer;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.TestMessageTemplateCommand;
import io.saasforge.notification.application.email.EmailTemplateInputResolver;
import io.saasforge.notification.autoconfigure.NotificationRuntimeAutoConfiguration;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationMarkdownContextSmokeTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NotificationRuntimeAutoConfiguration.class,
                    io.saasforge.notification.autoconfigure.NotificationMetadataAutoConfiguration.class,
                    io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration.class))
            .withBean(io.saasforge.metadatachange.port.MetadataRevisionRepository.class, () -> mock(io.saasforge.metadatachange.port.MetadataRevisionRepository.class))
            .withBean(io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository.class, () -> mock(io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository.class))
            .withBean(io.saasforge.security.AuthorizationPort.class, () -> (c, r) -> io.saasforge.security.PermissionDecision.allowed())
                .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
            .withBean(MessageDeliveryDispatchPort.class, () -> mock(MessageDeliveryDispatchPort.class))
            .withBean(EventCatalog.class, () -> mock(EventCatalog.class))
            .withBean(ActionCatalog.class, () -> mock(ActionCatalog.class));

    @Test
    void assemblesMarkdownEmailInboxAndApplicationChain() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(MarkdownMessageBodyRenderer.class);
            assertThat(context).hasSingleBean(EmailTemplateInputResolver.class);
            assertThat(context).hasSingleBean(InboxMessageViewFactory.class);
            assertThat(context).hasSingleBean(NotificationApplicationService.class);
            assertThat(context).hasSingleBean(io.saasforge.notification.application.MessageEventRuleManagementService.class);
            assertThat(context).hasSingleBean(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class);
            assertThat(context).hasSingleBean(io.saasforge.notification.adapter.metadata.MessageEventRuleLifecycleProvider.class);

        });
    }

    @Test
    void dryRunsMarkdownTemplateThroughAssembledApplicationService() {
        contextRunner.run(context -> {
            NotificationRepository repository = context.getBean(NotificationRepository.class);
            MessageTemplate template = MessageTemplate.draft(
                    1001L,
                    1L,
                    1L,
                    "markdown_context_smoke",
                    "Markdown Context Smoke",
                    List.of(MessageChannel.INBOX),
                    MessageType.TRANSACTIONAL,
                    MessageContentFormat.MARKDOWN,
                    "zh-HK",
                    1,
                    "通知",
                    "**验证码：{{code}}**",
                    null,
                    "{\"code\":{\"type\":\"STRING\",\"required\":true}}",
                    "{}",
                    1001L,
                    Instant.parse("2026-08-08T00:00:00Z")
            );
            when(repository.findTemplateById(1L, 1L, 1001L)).thenReturn(Optional.of(template));

            var result = context.getBean(NotificationApplicationService.class).testTemplate(
                    new TestMessageTemplateCommand(
                            adminContext(), io.saasforge.metadata.MetadataScope.TENANT,
                            1001L,
                            Map.of("code", "123456"),
                            false,
                            null,
                            null,
                            null
                    )
            );

            assertThat(result.renderedTemplates()).singleElement().satisfies(preview -> {
                assertThat(preview.contentFormat()).isEqualTo(MessageContentFormat.MARKDOWN);
                assertThat(preview.body()).isEqualTo("**验证码：123456**");
            });
        });
    }

    private static SecurityContext adminContext() {
        return new SecurityContext(
                new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-smoke"
        );
    }
}
