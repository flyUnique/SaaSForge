package io.saasforge.app.notification.email;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.notification.port.EmailAttachmentContent;
import io.saasforge.notification.port.EmailAttachmentDescriptor;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.EmailAttachmentFileReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class NotificationEmailAttachmentConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(NotificationEmailAttachmentConfiguration.class)
            .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
            .withBean(io.saasforge.notification.port.NotificationRepository.class,
                    () -> mock(io.saasforge.notification.port.NotificationRepository.class))
            .withBean(io.saasforge.notification.application.email.EmailTemplateConfigurationParser.class,
                    io.saasforge.notification.application.email.EmailTemplateConfigurationParser::new)
            .withBean(io.saasforge.security.AppContextResolver.class, () -> appId ->
                    new io.saasforge.security.AppContext(appId, "app-" + appId, "App " + appId, 0L));

    @Test
    void registersFileModuleEmailAttachmentAdapter() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(EmailAttachmentFilePort.class);
            org.mockito.Mockito.verifyNoInteractions(context.getBean(io.saasforge.notification.port.NotificationRepository.class),
                    context.getBean(FileApplicationService.class));
            assertThat(context.getBean(EmailAttachmentFilePort.class))
                    .isInstanceOf(FileModuleEmailAttachmentAdapter.class);
        });
    }

    @Test
    void backsOffWhenCustomEmailAttachmentFilePortExists() {
        EmailAttachmentFilePort customPort = new CustomEmailAttachmentFilePort();

        contextRunner
                .withBean(EmailAttachmentFilePort.class, () -> customPort)
                .run(context -> {
                    assertThat(context).hasSingleBean(EmailAttachmentFilePort.class);
                    assertThat(context.getBean(EmailAttachmentFilePort.class)).isSameAs(customPort);
                });
    }

    private static final class CustomEmailAttachmentFilePort implements EmailAttachmentFilePort {

        @Override
        public EmailAttachmentDescriptor describe(
                io.saasforge.notification.port.EmailAttachmentAccess access,
                EmailAttachmentFileReference reference,
                String bizType,
                String bizId,
                String bizRole
        ) {
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            throw new UnsupportedOperationException();
        }

        @Override
        public EmailAttachmentContent read(
                io.saasforge.notification.port.EmailAttachmentAccess.Delivery access,
                String fileCode,
                String bizType,
                String bizId,
                String bizRole,
                Set<String> allowedContentTypes
        ) {
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            throw new UnsupportedOperationException();
        }
    }
}
