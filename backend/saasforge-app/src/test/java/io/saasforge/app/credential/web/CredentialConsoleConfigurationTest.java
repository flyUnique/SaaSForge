package io.saasforge.app.credential.web;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.OAuthManagementService;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.security.AuthorizationPort;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CredentialConsoleConfigurationTest {
    @Test void assemblesManagementAndTheRegisteredNativeTlsConsumerFromOwningPorts() {
        new ApplicationContextRunner().withUserConfiguration(CredentialConsoleConfiguration.class)
                .withBean(CurrentCredentialUser.class,()->mock(CurrentCredentialUser.class))
                .withBean(CredentialManagementService.class,()->mock(CredentialManagementService.class))
                .withBean(CredentialBindingService.class,()->mock(CredentialBindingService.class))
                .withBean(CredentialRepository.class,()->mock(CredentialRepository.class))
                .withBean(CredentialBindingRepository.class,()->mock(CredentialBindingRepository.class))
                .withBean(OAuthRepository.class,()->mock(OAuthRepository.class))
                .withBean(OAuthTokenService.class,()->mock(OAuthTokenService.class))
                .withBean(CredentialUnitOfWork.class,()->mock(CredentialUnitOfWork.class))
                .withBean(AuthorizationPort.class,()->mock(AuthorizationPort.class))
                .withBean(Clock.class,Clock::systemUTC)
                .run(context->{assertThat(context).hasNotFailed();assertThat(context).hasSingleBean(CredentialConsoleService.class);
                    assertThat(context).hasSingleBean(CredentialSiteReferences.class);
                    assertThat(context).hasSingleBean(CredentialBindingReferenceReader.class);
                    assertThat(context).hasSingleBean(CredentialBindingReferences.class);
                    assertThat(context).hasSingleBean(OAuthManagementService.class);assertThat(context).hasSingleBean(OAuthTlsCredentialConsumer.class);});
    }
}
