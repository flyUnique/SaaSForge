package io.saasforge.app.credential.schema;

import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;

@AutoConfiguration(afterName={"org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration"})
@ConditionalOnBean(DataSource.class)
public class CredentialSchemaGuardAutoConfiguration {
    @Bean
    @Lazy(false)
    @org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
    public CredentialSchemaGuard credentialSchemaGuard(DataSource source) { return new CredentialSchemaGuard(source); }

    @Bean
    @org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
    public CredentialAdoptionReadiness credentialAdoptionReadiness(DataSource source) {
        return new CredentialAdoptionReadiness(source);
    }
}
