package io.saasforge.file.autoconfigure;

import io.saasforge.file.adapter.persistence.jdbc.JdbcStorageWriteRepository;
import io.saasforge.file.application.FileStorageCleanupGuard;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.retention.port.RetentionHoldLookup;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.util.List;

/** Persistence/admission mechanisms only; does not activate FileStorageOwner or a native transport. */
@AutoConfiguration(after = FileRuntimeAutoConfiguration.class,
        afterName = "io.saasforge.retention.autoconfigure.DataRetentionPhysicalCleanupAutoConfiguration")
@ConditionalOnBean({JdbcTemplate.class, PlatformTransactionManager.class, FileRepository.class, RetentionHoldLookup.class})
public class StorageWriteAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(StorageWriteRepository.class)
    public StorageWriteRepository storageWriteRepository(JdbcTemplate jdbc) { return new JdbcStorageWriteRepository(jdbc); }

    @Bean
    @ConditionalOnMissingBean(StorageWriteLifecycle.class)
    public StorageWriteLifecycle storageWriteLifecycle(StorageWriteRepository repository, PlatformTransactionManager manager,
            FileRepository files, List<FileMutationGuard> guards, RetentionHoldLookup holds, Clock clock) {
        return new StorageWriteLifecycle(repository, manager, new FileStorageCleanupGuard(files, guards, holds, clock));
    }
}
