package io.saasforge.messaging.asynctask.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobExecutionDispatcher;
import io.saasforge.messaging.asynctask.AsyncJobMessageHandler;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        after = AsyncTaskRuntimeAutoConfiguration.class,
        afterName = "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration"
)
@ConditionalOnBean({AsyncJobWorker.class, ObjectMapper.class})
@ConditionalOnProperty(prefix = "saasforge.messaging", name = "enabled", havingValue = "true")
public class MessagingAsyncTaskConsumerAutoConfiguration {

    @Bean("asyncJobMessageHandler")
    @ConditionalOnMissingBean(AsyncJobMessageHandler.class)
    public AsyncJobMessageHandler asyncJobMessageHandler(
            AsyncJobWorker worker,
            ObjectMapper objectMapper,
            io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService targets,
            ObjectProvider<AsyncJobExecutionDispatcher> executionDispatcher
    ) {
        return new AsyncJobMessageHandler(worker, objectMapper, targets, executionDispatcher.getIfAvailable());
    }
}
