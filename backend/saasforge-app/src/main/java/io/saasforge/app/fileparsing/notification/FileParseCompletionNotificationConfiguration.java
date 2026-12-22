package io.saasforge.app.fileparsing.notification;

import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.port.NotificationEventAsyncOwner;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class FileParseCompletionNotificationConfiguration {
    @Bean
    public NotificationEventAsyncOwner fileParseCompletionNotificationOwner() {
        return (eventType, version) -> version == 1 && java.util.Arrays.stream(FileParseCompletionFact.Kind.values())
                .anyMatch(kind -> kind.eventType().equals(eventType));
    }
    @Bean
    public FileParseCompletionNotificationListener fileParseCandidateReadyNotificationListener(
            ObjectProvider<NotificationApplicationService> notifications, EventCatalog catalog, AppContextResolver apps) {
        return new FileParseCompletionNotificationListener(FileParseCompletionFact.Kind.CANDIDATE_READY, notifications::getObject, catalog, apps);
    }
    @Bean
    public FileParseCompletionNotificationListener fileParseAdoptedNotificationListener(
            ObjectProvider<NotificationApplicationService> notifications, EventCatalog catalog, AppContextResolver apps) {
        return new FileParseCompletionNotificationListener(FileParseCompletionFact.Kind.ADOPTED, notifications::getObject, catalog, apps);
    }
    @Bean
    public FileParseCompletionNotificationListener fileParseFailedNotificationListener(
            ObjectProvider<NotificationApplicationService> notifications, EventCatalog catalog, AppContextResolver apps) {
        return new FileParseCompletionNotificationListener(FileParseCompletionFact.Kind.PARSING_FAILED, notifications::getObject, catalog, apps);
    }
}
