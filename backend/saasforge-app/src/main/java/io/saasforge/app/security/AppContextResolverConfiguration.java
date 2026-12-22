package io.saasforge.app.security;

import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = IamPersistenceAutoConfiguration.class,
        before = {
                io.saasforge.dataexchange.autoconfigure.DataExchangeRuntimeAutoConfiguration.class,
                io.saasforge.reporting.autoconfigure.ReportingRuntimeAutoConfiguration.class
        })
public class AppContextResolverConfiguration {

    @Bean
    @ConditionalOnBean(IamAppRepository.class)
    @ConditionalOnMissingBean(AppContextResolver.class)
    public AppContextResolver appContextResolver(IamAppRepository appRepository) {
        return new IamAppContextResolver(appRepository);
    }
}
