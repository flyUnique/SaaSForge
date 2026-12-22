package io.saasforge.payment.config;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.payment.adapter.channel.manual.ManualTransferInstructions;
import io.saasforge.payment.adapter.channel.manual.ManualTransferPaymentChannelAdapter;
import io.saasforge.payment.application.PaymentApplicationService;
import io.saasforge.payment.application.PaymentChannelRegistry;
import io.saasforge.payment.domain.PaymentEventDefinitionProvider;
import io.saasforge.payment.port.PaymentAttemptRepository;
import io.saasforge.payment.port.PaymentCallbackRecordRepository;
import io.saasforge.payment.port.PaymentChannelPort;
import io.saasforge.payment.port.PaymentRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = {PaymentPersistenceAutoConfiguration.class, EventRuntimeAutoConfiguration.class})
@EnableConfigurationProperties(PaymentProperties.class)
public class PaymentRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(PaymentEventDefinitionProvider.class)
    public PaymentEventDefinitionProvider paymentEventDefinitionProvider() {
        return new PaymentEventDefinitionProvider();
    }

    @Bean
    @ConditionalOnProperty(prefix = "saasforge.payment.manual", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(ManualTransferPaymentChannelAdapter.class)
    public ManualTransferPaymentChannelAdapter manualTransferPaymentChannelAdapter(PaymentProperties properties) {
        properties.validateManual();
        return new ManualTransferPaymentChannelAdapter(
                new ManualTransferInstructions(properties.getManual().getTransferInstructions())
        );
    }

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock paymentClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(PaymentChannelRegistry.class)
    public PaymentChannelRegistry paymentChannelRegistry(List<PaymentChannelPort> channels) {
        return new PaymentChannelRegistry(channels);
    }

    @Bean
    @ConditionalOnBean({
            PaymentRepository.class,
            PaymentAttemptRepository.class,
            PaymentCallbackRecordRepository.class,
            EventPublisher.class,
            AppContextResolver.class,
            PlatformTransactionManager.class
    })
    @ConditionalOnMissingBean(PaymentApplicationService.class)
    public PaymentApplicationService paymentApplicationService(
            PaymentRepository payments,
            PaymentAttemptRepository attempts,
            PaymentCallbackRecordRepository callbackRecords,
            PaymentChannelRegistry channelRegistry,
            EventPublisher events,
            AppContextResolver appContextResolver,
            PlatformTransactionManager transactionManager,
            Clock clock
    ) {
        TransactionTemplate notificationVerification = new TransactionTemplate(transactionManager);
        notificationVerification.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        return new PaymentApplicationService(
                payments,
                attempts,
                callbackRecords,
                channelRegistry,
                events,
                appContextResolver,
                notificationVerification,
                new TransactionTemplate(transactionManager),
                MybatisPlusIdGenerator::nextId,
                clock
        );
    }
}
