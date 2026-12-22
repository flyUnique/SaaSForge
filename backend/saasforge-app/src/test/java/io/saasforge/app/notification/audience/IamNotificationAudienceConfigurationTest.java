package io.saasforge.app.notification.audience;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.iam.port.IamOrganizationRepository;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.autoconfigure.NotificationRuntimeAutoConfiguration;
import io.saasforge.notification.port.NotificationAudienceResolverPort;
import io.saasforge.notification.port.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class IamNotificationAudienceConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(IamNotificationAudienceConfiguration.class)
            .withConfiguration(AutoConfigurations.of(
                    AsyncTaskRuntimeAutoConfiguration.class,
                    EventRuntimeAutoConfiguration.class,
                    NotificationRuntimeAutoConfiguration.class
            ))
            .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
            .withBean(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class, () -> org.mockito.Mockito.mock(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class))
                .withBean(NotificationRepository.class, () -> mock(NotificationRepository.class))
            .withBean(IamAccessRepository.class, () -> mock(IamAccessRepository.class))
            .withBean(IamOrganizationRepository.class, () -> mock(IamOrganizationRepository.class));

    @org.springframework.boot.autoconfigure.AutoConfiguration(before = NotificationRuntimeAutoConfiguration.class)
    static class LateIamRepositories {
        @org.springframework.context.annotation.Bean IamAccessRepository lateIamAccessRepository() { return mock(IamAccessRepository.class); }
        @org.springframework.context.annotation.Bean IamOrganizationRepository lateIamOrganizationRepository() { return mock(IamOrganizationRepository.class); }
    }
    @Test void registersTheAudienceWhenIamRepositoriesAreDeclaredByLaterAutoConfiguration() {
        new ApplicationContextRunner().withUserConfiguration(IamNotificationAudienceConfiguration.class)
                .withConfiguration(AutoConfigurations.of(LateIamRepositories.class,AsyncTaskRuntimeAutoConfiguration.class,EventRuntimeAutoConfiguration.class,NotificationRuntimeAutoConfiguration.class))
                .withBean(AsyncJobRepository.class,() -> mock(AsyncJobRepository.class))
                .withBean(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class,() -> mock(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class))
                .withBean(NotificationRepository.class,() -> mock(NotificationRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(NotificationAudienceResolverPort.class);
                    assertThat(context.getBean(MessageRecipientStrategyCatalog.class).definitions()).extracting(definition -> definition.strategyType()).contains("IAM_AUDIENCE");
                });
    }

    @Test
    void registersIamAudienceResolverAndNotificationStrategy() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(NotificationAudienceResolverPort.class);
            assertThat(context.getBean(NotificationAudienceResolverPort.class))
                    .isInstanceOf(IamNotificationAudienceResolver.class);
            assertThat(context.getBean(MessageRecipientStrategyCatalog.class).definitions())
                    .extracting(definition -> definition.strategyType())
                    .contains("IAM_AUDIENCE");
        });
    }

    @Test
    void backsOffWhenCustomAudienceResolverExists() {
        NotificationAudienceResolverPort customResolver = command -> List.of();

        contextRunner
                .withBean(NotificationAudienceResolverPort.class, () -> customResolver)
                .run(context -> {
                    assertThat(context).hasSingleBean(NotificationAudienceResolverPort.class);
                    assertThat(context.getBean(NotificationAudienceResolverPort.class)).isSameAs(customResolver);
                    assertThat(context.getBean(MessageRecipientStrategyCatalog.class).definitions())
                            .extracting(definition -> definition.strategyType())
                            .contains("IAM_AUDIENCE");
                });
    }
}
