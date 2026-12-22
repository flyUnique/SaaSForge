package io.saasforge.messaging.asynctask.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobMessagePublisher;
import io.saasforge.messaging.asynctask.MessagingAsyncJobMessagePublisher;
import io.saasforge.messaging.port.MessagePublisher;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        before = AsyncTaskRuntimeAutoConfiguration.class,
        afterName = {
                "io.saasforge.messaging.autoconfigure.MessagingRuntimeAutoConfiguration",
                "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration"
        }
)
@ConditionalOnBean({MessagePublisher.class, ObjectMapper.class})
@ConditionalOnProperty(prefix = "saasforge.messaging", name = "enabled", havingValue = "true")
public class MessagingAsyncTaskPublisherAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(AsyncJobMessagePublisher.class)
    public AsyncJobMessagePublisher messagingAsyncJobMessagePublisher(
            MessagePublisher messagePublisher,
            ObjectMapper objectMapper,
            io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService targets,
            org.springframework.beans.factory.ObjectProvider<org.springframework.transaction.PlatformTransactionManager> transactionManagers
    ) {
        return new MessagingAsyncJobMessagePublisher(messagePublisher, objectMapper, targets,
                io.saasforge.messaging.autoconfigure.MessagingRuntimeAutoConfiguration.committedOutboxTransaction(transactionManagers));
    }
}
