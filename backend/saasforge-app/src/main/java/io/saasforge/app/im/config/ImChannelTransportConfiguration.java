package io.saasforge.app.im.config;

import io.saasforge.app.im.channel.ImHttpTransport;
import io.saasforge.app.im.channel.PinnedImHttpTransport;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.AutoConfiguration;

@AutoConfiguration
public class ImChannelTransportConfiguration {
    @Bean
    @ConditionalOnMissingBean(ImHttpTransport.class)
    public ImHttpTransport imHttpTransport() {
        return new PinnedImHttpTransport();
    }
}
