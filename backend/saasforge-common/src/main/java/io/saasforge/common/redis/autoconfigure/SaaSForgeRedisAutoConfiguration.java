package io.saasforge.common.redis.autoconfigure;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@ConditionalOnClass(RedissonClient.class)
@EnableConfigurationProperties(SaaSForgeRedisProperties.class)
public class SaaSForgeRedisAutoConfiguration {

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(RedissonClient.class)
    @ConditionalOnProperty(prefix = "saasforge.redis", name = "enabled", havingValue = "true")
    public RedissonClient redissonClient(SaaSForgeRedisProperties properties) {
        Config config = new Config();
        config.setLazyInitialization(properties.lazyInitialization());
        config.useSingleServer()
                .setAddress(properties.address())
                .setPassword(properties.normalizedPassword())
                .setDatabase(properties.database())
                .setConnectionPoolSize(properties.connectionPoolSize())
                .setConnectionMinimumIdleSize(properties.connectionMinimumIdleSize())
                .setTimeout(properties.timeout());
        return Redisson.create(config);
    }
}
