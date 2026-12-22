package io.saasforge.sharelink.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.sharelink.adapter.security.SecureRandomResourceShareTokenGenerator;
import io.saasforge.sharelink.adapter.security.Sha256ResourceShareTokenHasher;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import io.saasforge.sharelink.application.ResourceShareLinkRepository;
import io.saasforge.sharelink.application.ResourceShareTokenGenerator;
import io.saasforge.sharelink.application.ResourceShareTokenHasher;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = ResourceShareLinkAutoConfiguration.class)
@ConditionalOnClass(ResourceShareLinkApplicationService.class)
public class ResourceShareLinkRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ResourceShareTokenGenerator.class)
    public ResourceShareTokenGenerator resourceShareTokenGenerator() {
        return new SecureRandomResourceShareTokenGenerator();
    }

    @Bean
    @ConditionalOnMissingBean(ResourceShareTokenHasher.class)
    public ResourceShareTokenHasher resourceShareTokenHasher() {
        return new Sha256ResourceShareTokenHasher();
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock resourceShareLinkClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnBean(ResourceShareLinkRepository.class)
    @ConditionalOnMissingBean(ResourceShareLinkApplicationService.class)
    public ResourceShareLinkApplicationService resourceShareLinkApplicationService(
            ResourceShareLinkRepository repository,
            ResourceShareTokenGenerator tokenGenerator,
            ResourceShareTokenHasher tokenHasher,
            Clock clock
    ) {
        return new ResourceShareLinkApplicationService(
                repository,
                tokenGenerator,
                tokenHasher,
                MybatisPlusIdGenerator::nextId,
                clock
        );
    }
}
