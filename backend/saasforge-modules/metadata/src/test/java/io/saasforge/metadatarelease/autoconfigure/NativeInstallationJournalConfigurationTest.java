package io.saasforge.metadatarelease.autoconfigure;

import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class NativeInstallationJournalConfigurationTest {
    @Test void theJournalHasNoDatabaseIoDuringAssembly() {
        var jdbc = mock(JdbcTemplate.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(NativeInstallationJournalAutoConfiguration.class))
                .withBean(JdbcTemplate.class, () -> jdbc).withBean(Clock.class, Clock::systemUTC).run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(NativeInstallationJournal.class);
                    verify(jdbc).afterPropertiesSet(); verifyNoMoreInteractions(jdbc);
                });
    }
    @Test void aMissingDatabaseDoesNotInventAProcessLocalJournal() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(NativeInstallationJournalAutoConfiguration.class))
                .withBean(Clock.class, Clock::systemUTC).run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(NativeInstallationJournal.class));
    }
}
