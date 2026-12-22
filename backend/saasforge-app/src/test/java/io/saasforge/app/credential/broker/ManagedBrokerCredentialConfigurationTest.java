package io.saasforge.app.credential.broker;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingManagedCredentialPort;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ManagedBrokerCredentialConfigurationTest {
    private final CredentialAdoptionReadiness readiness = mock(CredentialAdoptionReadiness.class);

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(ManagedBrokerCredentialConfiguration.class)
            .withBean(CredentialAdoptionReadiness.class, () -> readiness)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(MessagingConnectionRepository.class, () -> mock(MessagingConnectionRepository.class))
            .withBean(CurrentCredentialUser.class, () -> mock(CurrentCredentialUser.class))
            .withBean(IamTenantService.class, () -> mock(IamTenantService.class))
            .withBean(IamAppClientRepository.class, () -> mock(IamAppClientRepository.class))
            .withBean(CredentialRepository.class, () -> mock(CredentialRepository.class))
            .withBean(CredentialBindingRepository.class, () -> mock(CredentialBindingRepository.class))
            .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void registersOneMessagingOwnerAndAnIndependentConsumerForEachNativePurpose() {
        context.run(application -> {
            assertThat(application).hasNotFailed().hasSingleBean(MessagingManagedCredentialPort.class);
            assertThat(application.getBeansOfType(ScopedCredentialConsumerPort.class).values())
                    .extracting(ScopedCredentialConsumerPort::consumerType)
                    .containsExactlyInAnyOrder("MESSAGING_KAFKA", "MESSAGING_ROCKETMQ", "MESSAGING_RABBITMQ_AMQP",
                            "MESSAGING_RABBITMQ_MANAGEMENT");
            verify(readiness).requireReady(BrokerCredentialPolicy.TYPE, BrokerCredentialSlots.STAGE, false);
            verify(readiness).requireReady(BrokerCredentialSlots.NATIVE_BATCH, BrokerCredentialSlots.NATIVE_STAGE, false);
            assertThat(application).doesNotHaveBean("disabledLegacyMessagingCipher");
        });
    }

    @Test
    void refusesToConstructTheAdapterBeforeKafkaCutover() {
        doThrow(new IllegalStateException("CREDENTIAL_ADOPTION_UNVERIFIED")).when(readiness)
                .requireReady(BrokerCredentialPolicy.TYPE, BrokerCredentialSlots.STAGE, false);
        context.run(application -> assertThat(application).hasFailed()
                .getFailure().hasRootCauseMessage("CREDENTIAL_ADOPTION_UNVERIFIED"));
    }
}
