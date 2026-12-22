package io.saasforge.messaging.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@AutoConfiguration(before = MessagingPersistenceAutoConfiguration.class)
@EnableConfigurationProperties(MessagingProperties.class)
public class MessagingPropertiesAutoConfiguration {
}
