package io.saasforge.app.credential.payment;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.payment.adapter.channel.wechat.SdkWechatJsapiGateway;
import io.saasforge.payment.config.PaymentProperties;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentProperties.class)
@ConditionalOnProperty(prefix = "saasforge.payment.wechat", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "saasforge.payment.wechat", name = "credential-mode", havingValue = "VAULT")
class WechatManagedPaymentConfiguration {

    @Bean
    @ConditionalOnMissingBean(WechatManagedPaymentChannel.GatewayFactory.class)
    WechatManagedPaymentChannel.GatewayFactory wechatManagedGatewayFactory(PaymentProperties properties) {
        var settings = properties.getWechat();
        return (target, signing, confirmDispatch) -> SdkWechatJsapiGateway.managedOutbound(
                target.merchantId(), target.providerAppId(), target.host(), signing, settings.getConnectTimeout(),
                settings.getReadTimeout(), settings.getWriteTimeout(), confirmDispatch);
    }

    @Bean
    WechatManagedPaymentChannel wechatManagedPaymentChannel(JdbcTemplate jdbc, CredentialBindingRepository bindings,
            ObjectProvider<CredentialAccessService> access, CurrentCredentialUser users, AppContextResolver apps,
            IamTenantService tenants, WechatManagedPaymentChannel.GatewayFactory gateways, Clock clock,
            CredentialAdoptionReadiness readiness, PaymentProperties properties, CredentialCipherPort cipher,
            CredentialUnitOfWork transactions, ObjectMapper json) {
        var legacy = properties.getWechat();
        boolean legacyMaterialPresent = StringUtils.hasText(legacy.getMerchantPrivateKeyPath())
                || StringUtils.hasText(legacy.getApiV3Key());
        readiness.requireReady(WechatPaymentCutover.BATCH, WechatPaymentCutover.STAGE, legacyMaterialPresent);
        return new WechatManagedPaymentChannel(new JdbcWechatPaymentState(jdbc), bindings, access, users, apps, tenants,
                gateways, clock, cipher, transactions, json);
    }

    @Bean
    WechatMerchantManagement wechatMerchantManagement(JdbcTemplate jdbc, CurrentCredentialUser users,
            CredentialRepository credentials, CredentialBindingRepository bindings, CredentialBindingService bindingService,
            PlatformTransactionManager manager, Clock clock) {
        return new WechatMerchantManagement(jdbc, users, credentials, bindings, bindingService, manager, clock);
    }
}
