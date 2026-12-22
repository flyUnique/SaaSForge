package io.saasforge.app.credential.esignbao;

import io.saasforge.credential.port.CredentialKeyReferencePort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
public class EsignbaoReceiptMaintenanceConfiguration {
    @Bean
    CredentialKeyReferencePort esignbaoReceiptKeyReferences(JdbcTemplate jdbc) {
        return key -> jdbc.queryForObject("""
                select count(*) from esignbao_provider_effect where receipt_key_version=? and receipt_ciphertext is not null
                """, Long.class, key);
    }

    @Bean
    EsignbaoReceiptRetentionContributor esignbaoReceiptRetention(JdbcTemplate jdbc) {
        return new EsignbaoReceiptRetentionContributor(jdbc);
    }
}
