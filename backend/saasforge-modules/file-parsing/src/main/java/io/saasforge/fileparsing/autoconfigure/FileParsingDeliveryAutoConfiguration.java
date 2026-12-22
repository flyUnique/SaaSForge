package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.fileparsing.adapter.delivery.FileParseCompletionEventDefinitions;
import io.saasforge.fileparsing.adapter.delivery.FileParseCompletionEventPublisher;
import io.saasforge.fileparsing.adapter.delivery.FileParseHttpDeliveryJobHandler;
import io.saasforge.fileparsing.application.delivery.FileParseCompletionDeliveryListener;
import io.saasforge.fileparsing.application.delivery.FileParseDeliveryCredentials;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.fileparsing.application.delivery.FileParseDeliverySubscriptionRegistry;
import io.saasforge.fileparsing.config.FileParseDeliveryProperties;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.port.FileParseCompletionPublisher;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;

@AutoConfiguration(afterName = {"io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration",
        "io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration",
        "io.saasforge.fileparsing.autoconfigure.FileParsingFoundationAutoConfiguration"})
@EnableConfigurationProperties(FileParseDeliveryProperties.class)
public class FileParsingDeliveryAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    public FileParseCompletionEventDefinitions fileParseCompletionEventDefinitions() {
        return new FileParseCompletionEventDefinitions();
    }
    @Bean @ConditionalOnMissingBean(FileParseCompletionPublisher.class)
    @ConditionalOnBean({EventPublisher.class, AppContextResolver.class})
    public FileParseCompletionPublisher fileParseCompletionPublisher(EventPublisher publisher, AppContextResolver apps) {
        return new FileParseCompletionEventPublisher(publisher, apps);
    }
    @Bean @ConditionalOnMissingBean(name = "fileParseCandidateReadyDeliveryListener")
    @ConditionalOnBean({AsyncJobService.class, AppContextResolver.class, FileParseDeliverySubscriptionRegistry.class, FileParseDeliveryCredentials.class})
    public FileParseCompletionDeliveryListener fileParseCandidateReadyDeliveryListener(FileParseDeliverySubscriptionRegistry registry,
            FileParseDeliveryCredentials credentials, AsyncJobService jobs, AppContextResolver apps, FileParseDeliveryProperties properties, ObjectProvider<ObjectMapper> mapper) {
        return new FileParseCompletionDeliveryListener(registry, credentials, jobs, apps, properties, mapper.getIfAvailable(JsonMapper::new),
                FileParseCompletionFact.Kind.CANDIDATE_READY);
    }
    @Bean @ConditionalOnMissingBean(name = "fileParseFailedDeliveryListener")
    @ConditionalOnBean({AsyncJobService.class, AppContextResolver.class, FileParseDeliverySubscriptionRegistry.class, FileParseDeliveryCredentials.class})
    public FileParseCompletionDeliveryListener fileParseFailedDeliveryListener(FileParseDeliverySubscriptionRegistry registry,
            FileParseDeliveryCredentials credentials, AsyncJobService jobs, AppContextResolver apps, FileParseDeliveryProperties properties, ObjectProvider<ObjectMapper> mapper) {
        return new FileParseCompletionDeliveryListener(registry, credentials, jobs, apps, properties, mapper.getIfAvailable(JsonMapper::new),
                FileParseCompletionFact.Kind.PARSING_FAILED);
    }
    @Bean @ConditionalOnMissingBean(name = "fileParseAdoptedDeliveryListener")
    @ConditionalOnBean({AsyncJobService.class, AppContextResolver.class, FileParseDeliverySubscriptionRegistry.class, FileParseDeliveryCredentials.class})
    public FileParseCompletionDeliveryListener fileParseAdoptedDeliveryListener(FileParseDeliverySubscriptionRegistry registry,
            FileParseDeliveryCredentials credentials, AsyncJobService jobs, AppContextResolver apps, FileParseDeliveryProperties properties, ObjectProvider<ObjectMapper> mapper) {
        return new FileParseCompletionDeliveryListener(registry, credentials, jobs, apps, properties, mapper.getIfAvailable(JsonMapper::new),
                FileParseCompletionFact.Kind.ADOPTED);
    }
    @Bean @ConditionalOnMissingBean(FileParseHttpDeliveryJobHandler.class)
    @ConditionalOnBean({FileParseDeliverySubscriptionRegistry.class, FileParseDeliveryCredentials.class})
    public FileParseHttpDeliveryJobHandler fileParseHttpDeliveryJobHandler(FileParseDeliverySubscriptionRegistry registry,
            FileParseDeliveryCredentials credentials, FileParseDeliveryProperties properties, ObjectProvider<Clock> clock,
            ObjectProvider<ObjectMapper> mapper) {
        return new FileParseHttpDeliveryJobHandler(registry, credentials, new BoundedPinnedHttpTransport(),
                FileParseHttpDeliveryJobHandler::approvedAddresses, properties, clock.getIfAvailable(Clock::systemUTC),
                mapper.getIfAvailable(JsonMapper::new));
    }
}
