package io.saasforge.messaging.autoconfigure;

import io.saasforge.messaging.core.config.MessagingChannelDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Java capability registration is independent of network roles and persisted routes. */
@AutoConfiguration
public class MessagingBuiltInChannelsAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(name="domainEventMessagingChannelDefinition")
    public MessagingChannelDefinition domainEventMessagingChannelDefinition() {
        // Required event listeners still enforce reliable admission at their own call boundary.
        return new MessagingChannelDefinition("domain-event",false);
    }
}
