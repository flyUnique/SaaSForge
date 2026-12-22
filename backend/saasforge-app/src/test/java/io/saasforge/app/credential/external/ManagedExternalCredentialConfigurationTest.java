package io.saasforge.app.credential.external;

import io.saasforge.app.credential.oauth.ManagedOAuthExecution;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialConsumerAuthorizationPort;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.externalautomation.port.ExternalAccountCredentialPort;
import io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ManagedExternalCredentialConfigurationTest {
    @Test void theAppRegistersTheManagedPortAndTheActualConsumerWithoutAnUnavailableFallback() {
        new ApplicationContextRunner().withUserConfiguration(ManagedExternalCredentialConfiguration.class)
                .withPropertyValues("saasforge.external-automation.enabled=true")
                .withBean(ExternalSiteAccountRepository.class,()->mock(ExternalSiteAccountRepository.class))
                .withBean(CredentialRepository.class,()->mock(CredentialRepository.class))
                .withBean(CredentialBindingRepository.class,()->mock(CredentialBindingRepository.class))
                .withBean(AsyncJobRepository.class,()->mock(AsyncJobRepository.class))
                .withBean(CurrentCredentialUser.class,()->mock(CurrentCredentialUser.class))
                .withBean(ExternalAccountOwnershipChecker.class,()->(context,owner)->{ })
                .withBean(AppContextResolver.class,()->mock(AppContextResolver.class))
                .withBean(IamAppRepository.class,()->mock(IamAppRepository.class))
                .withBean(IamTenantService.class,()->mock(IamTenantService.class))
                .withBean(ManagedOAuthExecution.class,()->mock(ManagedOAuthExecution.class))
                .withBean(OAuthRepository.class,()->mock(OAuthRepository.class))
                .withBean(CredentialBindingService.class,()->mock(CredentialBindingService.class))
                .withBean(CredentialAccessService.class,()->mock(CredentialAccessService.class))
                .withBean(OAuthTokenService.class,()->mock(OAuthTokenService.class))
                .withBean(CredentialMaterialCodec.class,()->mock(CredentialMaterialCodec.class))
                .withBean(CredentialUnitOfWork.class,()->mock(CredentialUnitOfWork.class))
                .withBean(ObjectMapper.class,JsonMapper::new).withBean(Clock.class,Clock::systemUTC)
                .run(context->{
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ExternalAccountCredentialPort.class);
                    assertThat(context.getBean(ExternalAccountCredentialPort.class)).isInstanceOf(ManagedExternalAccountCredentials.class);
                    assertThat(context).hasSingleBean(CredentialConsumerAuthorizationPort.class);
                    assertThat(context.getBean(CredentialConsumerAuthorizationPort.class).consumerType()).isEqualTo("EXTERNAL_SITE_ACCOUNT");
                    assertThat(context.getBean(ExternalSiteCredentialPolicies.Properties.class).sites()).isEmpty();
                });
    }
}
