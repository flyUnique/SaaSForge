package io.saasforge.verification.autoconfigure;

import io.saasforge.notification.port.EmailRecipientResolverPort;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import io.saasforge.verification.adapter.notification.VerificationChallengeRecipientStrategyResolver;
import io.saasforge.verification.adapter.notification.VerificationEmailRecipientResolver;
import io.saasforge.verification.adapter.notification.VerificationSmsRecipientResolver;
import io.saasforge.verification.port.VerificationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        after = VerificationPersistenceAutoConfiguration.class,
        beforeName = {
                "io.saasforge.notification.autoconfigure.NotificationAliyunWrappedSmsAutoConfiguration",
                "io.saasforge.notification.autoconfigure.NotificationRuntimeAutoConfiguration"
        }
)
public class VerificationSmsResolverAutoConfiguration {

    @Bean
    @ConditionalOnBean(VerificationRepository.class)
    public SmsRecipientResolverPort verificationSmsRecipientResolver(VerificationRepository repository) {
        return new VerificationSmsRecipientResolver(repository);
    }

    @Bean
    @ConditionalOnBean(VerificationRepository.class)
    @ConditionalOnMissingBean(name = "verificationEmailRecipientResolver")
    public EmailRecipientResolverPort verificationEmailRecipientResolver(VerificationRepository repository) {
        return new VerificationEmailRecipientResolver(repository);
    }

    @Bean
    @ConditionalOnBean(VerificationRepository.class)
    public MessageRecipientStrategyResolverPort verificationChallengeRecipientStrategyResolver(
            VerificationRepository repository
    ) {
        return new VerificationChallengeRecipientStrategyResolver(repository);
    }
}
