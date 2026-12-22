package io.saasforge.app.credential.payment;

import io.saasforge.credential.port.CredentialKeyReferencePort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
class WechatCredentialKeyUsageConfiguration {
    @Bean
    CredentialKeyReferencePort wechatLaunchKeyUsage(JdbcTemplate jdbc) {
        return keyVersion -> {
            if (!Boolean.TRUE.equals(jdbc.queryForObject(
                    "select to_regclass('payment_wechat_provider_effect') is not null", Boolean.class))) return 0;
            return jdbc.queryForObject("""
                    select (select count(*) from payment_wechat_provider_effect
                              where launch_key_version=? and launch_expires_at>clock_timestamp())
                         + (select count(*) from payment_attempt a
                            join payment p on p.tenant_id=a.tenant_id and p.id=a.payment_id
                            where a.managed_prepay_intent_key_version=? and a.status in ('INITIATING','FAILED')
                              and p.status='PENDING' and p.expires_at>clock_timestamp()
                              and not exists (select 1 from payment_wechat_provider_effect e
                                  where e.tenant_id=p.tenant_id and e.source_app_id=p.source_app_id
                                    and e.payment_id=p.id and e.operation='PREPAY'))
                    """, Long.class, keyVersion, keyVersion);
        };
    }
}
