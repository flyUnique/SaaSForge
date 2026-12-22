package io.saasforge.app.credential.payment;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.payment.adapter.channel.wechat.WechatLegacyCredentialGate;
import io.saasforge.payment.port.PaymentChannelPort;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.Clock;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WechatManagedPaymentConfigurationTest {
    private final CredentialAdoptionReadiness readiness = mock(CredentialAdoptionReadiness.class);
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(WechatManagedPaymentConfiguration.class, WechatLegacyCredentialConfiguration.class)
            .withBean(CredentialAdoptionReadiness.class, () -> readiness)
            .withBean(CredentialRepository.class, () -> mock(CredentialRepository.class))
            .withBean(CredentialBindingService.class, () -> mock(CredentialBindingService.class))
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(DataSource.class, () -> mock(DataSource.class))
            .withBean(CredentialCipherPort.class, () -> mock(CredentialCipherPort.class))
            .withBean(CredentialUnitOfWork.class, () -> mock(CredentialUnitOfWork.class))
            .withBean(ObjectMapper.class, JsonMapper::new)
            .withBean(CredentialBindingRepository.class, () -> mock(CredentialBindingRepository.class))
            .withBean(CurrentCredentialUser.class, () -> mock(CurrentCredentialUser.class))
            .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
            .withBean(IamTenantService.class, () -> mock(IamTenantService.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void vaultModeOwnsBothTheScopedCredentialAndPaymentChannel() {
        context.withPropertyValues("saasforge.payment.wechat.enabled=true",
                        "saasforge.payment.wechat.credential-mode=VAULT")
                .run(application -> {
                    assertThat(application).hasSingleBean(PaymentChannelPort.class)
                            .hasSingleBean(ScopedCredentialConsumerPort.class);
                    assertThat(application.getBean(PaymentChannelPort.class))
                            .isSameAs(application.getBean(ScopedCredentialConsumerPort.class));
                });
        verify(readiness).requireReady(WechatPaymentCutover.BATCH, WechatPaymentCutover.STAGE, false);
    }

    @Test
    void verifiedModeFailsBeforeProviderAssemblyIfTheLegacySecretStillExists() {
        doThrow(new IllegalStateException("CREDENTIAL_ADOPTION_LEGACY_CONFIGURED")).when(readiness)
                .requireReady(WechatPaymentCutover.BATCH, WechatPaymentCutover.STAGE, true);
        context.withPropertyValues("saasforge.payment.wechat.enabled=true", "saasforge.payment.wechat.credential-mode=VAULT",
                        "saasforge.payment.wechat.merchant-private-key-path=/controlled/legacy.pem")
                .run(application -> {
                    assertThat(application).hasFailed();
                    assertThat(application.getStartupFailure()).hasRootCauseMessage("CREDENTIAL_ADOPTION_LEGACY_CONFIGURED");
                });
    }

    @Test
    void legacyModeRejectsOldSourceAfterVerifiedCutover() {
        when(readiness.status(WechatPaymentCutover.BATCH, WechatPaymentCutover.STAGE, false))
                .thenReturn(CredentialAdoptionReadiness.Status.CUTOVER);
        context.withPropertyValues("saasforge.payment.wechat.enabled=true")
                .run(application -> assertThatThrownBy(() -> application.getBean(WechatLegacyCredentialGate.class).requireAvailable())
                        .hasMessage("WECHAT_LEGACY_CREDENTIAL_CUTOVER"));
    }

    @Test
    void noManagedChannelIsRegisteredForADeploymentThatHasNotSelectedIt() {
        context.withPropertyValues("saasforge.payment.wechat.enabled=true")
                .run(application -> assertThat(application).doesNotHaveBean(WechatManagedPaymentChannel.class));
    }
}
