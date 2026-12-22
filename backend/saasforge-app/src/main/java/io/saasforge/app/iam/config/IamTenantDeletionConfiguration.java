package io.saasforge.app.iam.config;

import io.saasforge.app.iam.adapter.persistence.PlatformTenantDeletionGuard;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
public class IamTenantDeletionConfiguration {
    @Bean
    public PlatformTenantDeletionGuard platformTenantDeletionGuard(JdbcTemplate jdbc) {
        return new PlatformTenantDeletionGuard(jdbc);
    }
}
