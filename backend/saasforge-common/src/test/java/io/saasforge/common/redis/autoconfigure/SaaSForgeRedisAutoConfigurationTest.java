package io.saasforge.common.redis.autoconfigure;

import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class SaaSForgeRedisAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SaaSForgeRedisAutoConfiguration.class));

    @Test
    void createsRedissonClientWhenRedisIsEnabled() {
        contextRunner
                .withPropertyValues(
                        "saasforge.redis.enabled=true",
                        "saasforge.redis.address=redis://127.0.0.1:6379"
                )
                .run(context -> assertThat(context).hasSingleBean(RedissonClient.class));
    }

    @Test
    void doesNotCreateRedissonClientWhenRedisIsDisabled() {
        contextRunner.run(context -> assertThat(context).doesNotHaveBean(RedissonClient.class));
    }
}
