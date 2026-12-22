package io.saasforge.apolloconfig.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@AutoConfiguration
@EnableConfigurationProperties(ApolloConfigProperties.class)
public class ApolloConfigAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ApolloConfigValidator apolloConfigValidator(
            ApolloConfigProperties properties,
            Environment environment
    ) {
        properties.validate(environment);
        return ApolloConfigValidator.INSTANCE;
    }
}
