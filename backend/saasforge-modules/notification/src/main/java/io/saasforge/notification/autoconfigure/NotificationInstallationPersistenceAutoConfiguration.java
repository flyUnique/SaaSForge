package io.saasforge.notification.autoconfigure;

import io.saasforge.notification.adapter.persistence.jdbc.JdbcMessageInstallationRepository;
import io.saasforge.notification.port.MessageInstallationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(after = NotificationPersistenceAutoConfiguration.class)
@ConditionalOnBean(JdbcTemplate.class)
public class NotificationInstallationPersistenceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(MessageInstallationRepository.class)
    MessageInstallationRepository messageInstallationRepository(JdbcTemplate jdbc) {
        return new JdbcMessageInstallationRepository(jdbc);
    }
}
