package io.saasforge.app.credential.payment;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.upgrade.CredentialUpgradeLock;
import io.saasforge.payment.adapter.channel.wechat.WechatLegacyCredentialGate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "saasforge.payment.wechat", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "saasforge.payment.wechat", name = "credential-mode", havingValue = "LEGACY", matchIfMissing = true)
class WechatLegacyCredentialConfiguration {

    @Bean
    WechatLegacyCredentialGate wechatLegacyCredentialGate(CredentialAdoptionReadiness readiness, DataSource dataSource) {
        return new WechatLegacyCredentialGate() {
            @Override
            public void requireAvailable() {
                verify(readiness.status(WechatPaymentCutover.BATCH, WechatPaymentCutover.STAGE, false));
            }

            @Override
            public DispatchLease acquireDispatch() {
                var lease = CredentialUpgradeLock.shared(dataSource, connection -> verify(CredentialAdoptionReadiness
                        .statusOnConnection(connection, WechatPaymentCutover.BATCH, WechatPaymentCutover.STAGE)),
                        () -> new IllegalStateException("WECHAT_LEGACY_CREDENTIAL_CUTOVER"));
                return lease::close;
            }
        };
    }

    private static void verify(CredentialAdoptionReadiness.Status status) {
        if (status == CredentialAdoptionReadiness.Status.CUTOVER) {
            throw new IllegalStateException("WECHAT_LEGACY_CREDENTIAL_CUTOVER");
        }
    }
}
