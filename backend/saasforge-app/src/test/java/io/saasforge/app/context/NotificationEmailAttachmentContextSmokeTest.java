package io.saasforge.app.context;

import io.saasforge.app.notification.email.FileModuleEmailAttachmentAdapter;
import io.saasforge.app.notification.email.NotificationEmailAttachmentConfiguration;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.autoconfigure.AutoConfigurations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class NotificationEmailAttachmentContextSmokeTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NotificationEmailAttachmentConfiguration.class,
                    io.saasforge.app.notification.file.MessageTemplateFileMutationConfiguration.class))
            .withBean(AppContextResolver.class, () -> appId -> {
                if (!Long.valueOf(1L).equals(appId)) {
                    throw new IllegalArgumentException("test App is unavailable");
                }
                return new AppContext(1L, "app-one", "App One", 0L);
            })
            .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class));

    @Test
    void registersFileBackedNotificationEmailAttachmentPort() {
        contextRunner.withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
                .withBean(EmailTemplateConfigurationParser.class, EmailTemplateConfigurationParser::new).run(context -> {
            assertThat(context).hasSingleBean(EmailAttachmentFilePort.class);
            assertThat(context).hasSingleBean(io.saasforge.app.notification.file.MessageTemplateFileMutationGuard.class);
            assertThat(context.getBean(EmailAttachmentFilePort.class))
                    .isInstanceOf(FileModuleEmailAttachmentAdapter.class);
        });
    }

    @Test
    void missingNotificationRepositoryLeavesNoUnusableAttachmentAdapter() {
        contextRunner.withBean(EmailTemplateConfigurationParser.class, EmailTemplateConfigurationParser::new)
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(EmailAttachmentFilePort.class));
    }

    @Test
    void missingTemplateParserLeavesNoUnusableAttachmentAdapter() {
        contextRunner.withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(EmailAttachmentFilePort.class));
    }
}
