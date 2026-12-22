package io.saasforge.app.auth.config;

import io.saasforge.app.auth.external.ExternalLoginProvider;
import io.saasforge.app.auth.external.ExternalLoginProviderRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration(proxyBeanMethods = false)
public class ExternalLoginConfiguration {
    @Bean
    @ConditionalOnMissingBean
    ExternalLoginProviderRegistry externalLoginProviderRegistry(List<ExternalLoginProvider> providers) {
        return new ExternalLoginProviderRegistry(providers);
    }
}
