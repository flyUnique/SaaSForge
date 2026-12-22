package io.saasforge.messaging.asynctask.autoconfigure;

import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
public class MessagingAsyncTaskDefinitionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(name="asyncJobMessagingChannelDefinition")
    public MessagingChannelDefinition asyncJobMessagingChannelDefinition() { return new MessagingChannelDefinition("async-job",true); }
}
