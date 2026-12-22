package io.saasforge.notification.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.httpclient.autoconfigure.HttpClientRuntimeAutoConfiguration;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.notification.application.http.NotificationHttpExecutionService;
import io.saasforge.notification.application.http.NotificationHttpSubmissionService;
import io.saasforge.notification.adapter.channel.http.HttpCallbackMessageChannelPort;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.NotificationHttpRepository;
import io.saasforge.notification.testsupport.HttpNotificationFixtures;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class NotificationHttpAutoConfigurationTest {
    @Test void realUpstreamRuntimeConfigurationsAssembleDefaultHttpNotificationMechanism() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AsyncTaskRuntimeAutoConfiguration.class,
                EventRuntimeAutoConfiguration.class,HttpClientRuntimeAutoConfiguration.class,NotificationHttpAutoConfiguration.class,
                NotificationRuntimeAutoConfiguration.class,NotificationMessagingAutoConfiguration.class))
                .withBean(AsyncJobRepository.class,()->mock(AsyncJobRepository.class))
                .withBean(HttpEndpointProfileRepository.class,()->mock(HttpEndpointProfileRepository.class))
                .withBean(NotificationRepository.class,()->mock(NotificationRepository.class))
                .withBean(JdbcTemplate.class,()->mock(JdbcTemplate.class))
                .withBean(PlatformTransactionManager.class,HttpNotificationFixtures.Transactions::new)
                .withBean(AppContextResolver.class,()->id->new AppContext(id,"app","App",1L))
                .withBean(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class,
                        ()->mock(io.saasforge.notification.application.MessageEventRulePublicationCoordinator.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(NotificationHttpRepository.class);
                    assertThat(context).hasSingleBean(NotificationHttpSubmissionService.class);
                    assertThat(context).hasSingleBean(NotificationHttpExecutionService.class);
                    assertThat(context).hasSingleBean(HttpCallbackMessageChannelPort.class);
                    assertThat(context).hasSingleBean(io.saasforge.notification.adapter.messaging.NotificationSendJobHandler.class);
                });
    }
}
