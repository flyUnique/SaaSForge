package io.saasforge.app.credential.upgrade;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = FlywayAutoConfiguration.class)
public class FileParseDeliveryTestDatabaseAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FlywayMigrationStrategy.class)
    FlywayMigrationStrategy prepareFileParseDeliveryTestDatabase() {
        return FileParseDeliveryAdoptionFixture::migrateEmpty;
    }
}
