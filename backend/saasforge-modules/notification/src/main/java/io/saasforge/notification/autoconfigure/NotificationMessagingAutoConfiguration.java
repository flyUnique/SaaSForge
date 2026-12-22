package io.saasforge.notification.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.notification.port.NotificationDeliveryJobStatePort;
import io.saasforge.notification.port.NotificationExecutionContextPort;
import io.saasforge.notification.adapter.messaging.AsyncJobNotificationDeliveryStatePort;
import io.saasforge.notification.application.NotificationDeliveryRecoveryService;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.adapter.messaging.NotificationDeliveryJobRecovery;

import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.notification.adapter.messaging.NotificationActionTriggerListener;
import io.saasforge.notification.adapter.messaging.NotificationEventListener;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.port.NotificationEventAsyncOwner;
import java.util.List;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = NotificationRuntimeAutoConfiguration.class)
public class NotificationMessagingAutoConfiguration {

    @Bean
    @ConditionalOnBean(AsyncJobRepository.class)
    @ConditionalOnMissingBean(NotificationDeliveryJobStatePort.class)
    public NotificationDeliveryJobStatePort notificationDeliveryJobStatePort(
            AsyncJobRepository jobs) {
        return new AsyncJobNotificationDeliveryStatePort(jobs);
    }

    @Bean
    @ConditionalOnBean({NotificationApplicationService.class, AppContextResolver.class,
            AsyncJobRepository.class, NotificationRepository.class})
    @ConditionalOnMissingBean(NotificationDeliveryRecoveryService.class)
    public NotificationDeliveryRecoveryService notificationDeliveryRecoveryService(
            NotificationDeliveryJobStatePort jobs, AppContextResolver apps,
            NotificationApplicationService notifications,
            ObjectProvider<io.saasforge.notification.application.http.NotificationHttpExecutionService> httpExecutions) {
        return new NotificationDeliveryRecoveryService(jobs, apps, notifications,httpExecutions::getIfAvailable);
    }

    @Bean
    @ConditionalOnBean({NotificationApplicationService.class, AppContextResolver.class,
            AsyncJobRepository.class, NotificationRepository.class})
    @ConditionalOnMissingBean(NotificationDeliveryJobRecovery.class)
    public NotificationDeliveryJobRecovery notificationDeliveryJobRecovery(
            NotificationRepository repository,
            NotificationDeliveryRecoveryService recovery) {
        return new NotificationDeliveryJobRecovery(repository, recovery);
    }

    @Bean
    @ConditionalOnBean({NotificationApplicationService.class, AppContextResolver.class})
    @ConditionalOnMissingBean(NotificationSendJobHandler.class)
    public NotificationSendJobHandler notificationSendJobHandler(
            ObjectProvider<NotificationApplicationService> applicationService,
            AppContextResolver appContextResolver,
            ObjectProvider<io.saasforge.notification.application.http.NotificationHttpExecutionService> httpExecutions,
            ObjectProvider<NotificationExecutionContextPort> executionContexts
    ) {
        return new NotificationSendJobHandler(applicationService::getObject, appContextResolver,
                httpExecutions::getIfAvailable, executionContexts::getIfAvailable);
    }

    @Bean
    @ConditionalOnBean({NotificationApplicationService.class, EventCatalog.class, AppContextResolver.class})
    @ConditionalOnMissingBean(NotificationEventListener.class)
    public NotificationEventListener notificationEventListener(
            NotificationApplicationService applicationService,
            EventCatalog eventCatalog,
            AppContextResolver appContextResolver,
            List<NotificationEventAsyncOwner> owners
    ) {
        return new NotificationEventListener(applicationService, eventCatalog, appContextResolver, owners);
    }

    @Bean
    @ConditionalOnBean({NotificationApplicationService.class, ActionCatalog.class, AppContextResolver.class})
    @ConditionalOnMissingBean(NotificationActionTriggerListener.class)
    public NotificationActionTriggerListener notificationActionTriggerListener(
            NotificationApplicationService applicationService,
            ActionCatalog actionCatalog,
            AppContextResolver appContextResolver
    ) {
        return new NotificationActionTriggerListener(applicationService, actionCatalog, appContextResolver);
    }
}
