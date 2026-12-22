package io.saasforge.payment.config;

import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.payment.application.PaymentApplicationService;
import io.saasforge.payment.domain.PaymentEventDefinitionProvider;
import io.saasforge.payment.port.PaymentAttemptRepository;
import io.saasforge.payment.port.PaymentCallbackRecordRepository;
import io.saasforge.payment.port.PaymentRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class PaymentRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PaymentRuntimeAutoConfiguration.class));

    @Test
    void registersPaymentEventDefinitionProvider() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(PaymentEventDefinitionProvider.class);
            assertThat(context.getBean(PaymentEventDefinitionProvider.class).providerId())
                    .isEqualTo("payment-events");
        });
    }

    @Test
    void keepsUserProvidedPaymentEventDefinitionProvider() {
        PaymentEventDefinitionProvider customProvider = new PaymentEventDefinitionProvider();

        contextRunner
                .withBean(PaymentEventDefinitionProvider.class, () -> customProvider)
                .run(context -> {
                    assertThat(context).hasSingleBean(PaymentEventDefinitionProvider.class);
                    assertThat(context.getBean(PaymentEventDefinitionProvider.class)).isSameAs(customProvider);
                });
    }

    @Test
    void registersPaymentApplicationServiceWhenAppContextResolverIsAvailable() {
        contextRunner
                .withBean(PaymentRepository.class, () -> mock(PaymentRepository.class))
                .withBean(PaymentAttemptRepository.class, () -> mock(PaymentAttemptRepository.class))
                .withBean(PaymentCallbackRecordRepository.class, () -> mock(PaymentCallbackRecordRepository.class))
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .withBean(AppContextResolver.class, () -> appContextResolver())
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(PaymentApplicationService.class);
                    var payment = context.getBean(PaymentApplicationService.class);
                    assertThat(ReflectionTestUtils.getField(payment, "notificationVerification"))
                            .isInstanceOfSatisfying(TransactionTemplate.class, template -> {
                                assertThat(template.getTransactionManager())
                                        .isSameAs(context.getBean(PlatformTransactionManager.class));
                                assertThat(template.getPropagationBehavior())
                                        .isEqualTo(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
                            });
                });
    }

    @Test
    void doesNotRegisterPaymentApplicationServiceWithoutAppContextResolver() {
        contextRunner
                .withBean(PaymentRepository.class, () -> mock(PaymentRepository.class))
                .withBean(PaymentAttemptRepository.class, () -> mock(PaymentAttemptRepository.class))
                .withBean(PaymentCallbackRecordRepository.class, () -> mock(PaymentCallbackRecordRepository.class))
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> assertThat(context).doesNotHaveBean(PaymentApplicationService.class));
    }

    @Test
    void doesNotRegisterPaymentApplicationServiceWithoutTransactionManager() {
        contextRunner
                .withBean(PaymentRepository.class, () -> mock(PaymentRepository.class))
                .withBean(PaymentAttemptRepository.class, () -> mock(PaymentAttemptRepository.class))
                .withBean(PaymentCallbackRecordRepository.class, () -> mock(PaymentCallbackRecordRepository.class))
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .withBean(AppContextResolver.class, () -> appContextResolver())
                .run(context -> assertThat(context).doesNotHaveBean(PaymentApplicationService.class));
    }

    private static AppContextResolver appContextResolver() {
        return appId -> new AppContext(appId, "app-" + appId, "App " + appId, 0L);
    }
}
