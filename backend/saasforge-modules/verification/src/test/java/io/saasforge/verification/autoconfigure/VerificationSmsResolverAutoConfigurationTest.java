package io.saasforge.verification.autoconfigure;

import io.saasforge.notification.port.EmailRecipientResolverPort;
import io.saasforge.notification.port.MessageRecipientStrategyResolverPort;
import io.saasforge.notification.port.SmsRecipientResolverPort;
import io.saasforge.verification.adapter.notification.VerificationChallengeRecipientStrategyResolver;
import io.saasforge.verification.adapter.notification.VerificationEmailRecipientResolver;
import io.saasforge.verification.adapter.notification.VerificationSmsRecipientResolver;
import io.saasforge.verification.port.VerificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class VerificationSmsResolverAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(VerificationSmsResolverAutoConfiguration.class))
            .withBean(VerificationRepository.class, () -> mock(VerificationRepository.class));

    @Test
    void registersVerificationSmsRecipientResolver() {
        contextRunner.run(context -> assertThat(context.getBean(SmsRecipientResolverPort.class))
                .isInstanceOf(VerificationSmsRecipientResolver.class));
    }

    @Test
    void registersVerificationChallengeRecipientStrategyResolver() {
        contextRunner.run(context -> assertThat(context.getBean(MessageRecipientStrategyResolverPort.class))
                .isInstanceOf(VerificationChallengeRecipientStrategyResolver.class));
    }

    @Test
    void registersVerificationEmailRecipientResolver() {
        contextRunner.run(context -> assertThat(context.getBean(EmailRecipientResolverPort.class))
                .isInstanceOf(VerificationEmailRecipientResolver.class));
    }

    @Test
    void registersVerificationEmailResolverAlongsideCustomResolver() {
        EmailRecipientResolverPort customResolver = mock(EmailRecipientResolverPort.class);

        contextRunner
                .withBean(EmailRecipientResolverPort.class, () -> customResolver)
                .run(context -> assertThat(context.getBeansOfType(EmailRecipientResolverPort.class).values())
                        .anySatisfy(resolver -> assertThat(resolver).isSameAs(customResolver))
                        .anySatisfy(resolver -> assertThat(resolver)
                                .isInstanceOf(VerificationEmailRecipientResolver.class)));
    }

    @Test
    void registersVerificationResolverAlongsideCustomResolver() {
        SmsRecipientResolverPort customResolver = mock(SmsRecipientResolverPort.class);

        contextRunner
                .withBean(SmsRecipientResolverPort.class, () -> customResolver)
                .run(context -> assertThat(context.getBeansOfType(SmsRecipientResolverPort.class).values())
                        .anySatisfy(resolver -> assertThat(resolver).isSameAs(customResolver))
                        .anySatisfy(resolver -> assertThat(resolver)
                                .isInstanceOf(VerificationSmsRecipientResolver.class)));
    }
}
