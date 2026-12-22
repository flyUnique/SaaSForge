package io.saasforge.file.autoconfigure;

import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.retention.port.RetentionHoldLookup;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class StorageWriteAutoConfigurationTest {
    @Test void createsAdmissionMechanismsWithoutActivatingAnOwnerOrTransport() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(StorageWriteAutoConfiguration.class))
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .withBean(FileRepository.class, () -> mock(FileRepository.class))
                .withBean(RetentionHoldLookup.class, () -> mock(RetentionHoldLookup.class))
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasSingleBean(StorageWriteRepository.class).hasSingleBean(StorageWriteLifecycle.class);
                    assertThat(context).doesNotHaveBean(FileStorageOwner.class);
                });
    }
}
