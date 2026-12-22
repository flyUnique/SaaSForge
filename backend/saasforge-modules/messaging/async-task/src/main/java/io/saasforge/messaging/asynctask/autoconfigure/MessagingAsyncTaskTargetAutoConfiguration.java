package io.saasforge.messaging.asynctask.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskPersistenceAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobRetryGuard;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService;
import io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationAutoConfiguration;
import io.saasforge.messaging.core.MessagingTargetResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import java.time.Clock;

@AutoConfiguration(after={MessagingAsyncTaskPersistenceAutoConfiguration.class,AsyncTaskPersistenceAutoConfiguration.class,MessagingConfigurationAutoConfiguration.class},
        before={MessagingAsyncTaskPublisherAutoConfiguration.class,MessagingAsyncTaskConsumerAutoConfiguration.class})
@ConditionalOnProperty(prefix="saasforge.messaging",name="enabled",havingValue="true")
public class MessagingAsyncTaskTargetAutoConfiguration {
    @Bean
    public AsyncJobRetryGuard messagingAsyncJobRetryGuard(AsyncJobTargetBindingService targets) {
        return job -> {
            if (job.triggerMode()==AsyncJobTriggerMode.MQ) targets.restore(job);
        };
    }
    @Bean
    @ConditionalOnMissingBean(AsyncJobTargetBindingService.class)
    public AsyncJobTargetBindingService asyncJobTargetBindingService(AsyncJobMessageTargetRepository bindings,AsyncJobRepository jobs,MessagingTargetResolver targets,Clock clock,java.util.List<io.saasforge.messaging.asynctask.port.ConfiguredAsyncJobTargetProvider> providers) {
        return new AsyncJobTargetBindingService(bindings,jobs,targets,clock,MybatisPlusIdGenerator::nextId,providers);
    }
}
