package io.saasforge.app.bootstrap;

import io.saasforge.iam.port.PasswordHasher;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "saasforge.bootstrap.admin", name = "enabled", havingValue = "true")
public class PlatformAdminBootstrapConfiguration {
    @Bean
    PlatformAdminInitializer platformAdminInitializer(JdbcTemplate jdbc, PlatformTransactionManager transactions,
            PasswordHasher passwords, Clock clock) {
        return new PlatformAdminInitializer(jdbc, new TransactionTemplate(transactions), passwords, clock);
    }

    @Bean
    ApplicationRunner initializePlatformAdministrator(PlatformAdminInitializer initializer, Environment environment) {
        return args -> initializer.initialize(
                environment.getRequiredProperty("saasforge.bootstrap.admin.username"),
                environment.getRequiredProperty("saasforge.bootstrap.admin.password"),
                environment.getRequiredProperty("saasforge.bootstrap.admin.execution-id"));
    }
}
