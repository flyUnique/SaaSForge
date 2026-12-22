package io.saasforge.metadatarelease.autoconfigure;

import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadatarelease.adapter.persistence.jdbc.JdbcNativeInstallationJournal;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(after = JdbcTemplateAutoConfiguration.class)
@ConditionalOnBean({JdbcTemplate.class, Clock.class})
public class NativeInstallationJournalAutoConfiguration {
    @Bean @ConditionalOnMissingBean(NativeInstallationJournal.class)
    NativeInstallationJournal nativeInstallationJournal(JdbcTemplate jdbc, Clock clock) { return new JdbcNativeInstallationJournal(jdbc, clock); }
}
