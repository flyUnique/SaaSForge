package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.adapter.file.FileParseDebugFileMutationGuard;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingDebugPersistenceAutoConfigurationTest {
    @Test void debugRepositoryAndFilePinGuardAreInstalledTogether() {
        var dataSource = mock(DataSource.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingDebugPersistenceAutoConfiguration.class))
                .withBean(java.time.Clock.class,java.time.Clock::systemUTC)
                .withBean(io.saasforge.retention.port.RetentionHoldLookup.class,() -> mock(io.saasforge.retention.port.RetentionHoldLookup.class))
                .withBean(DataSource.class, () -> dataSource)
                .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(dataSource))
                .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(FileParseDebugRepository.class)
                        .hasSingleBean(io.saasforge.fileparsing.port.FileParseDebugRetentionRepository.class)
                        .hasSingleBean(io.saasforge.fileparsing.adapter.retention.FileParseDebugJobRetentionGuard.class)
                        .hasSingleBean(FileParseDebugFileMutationGuard.class));
    }
}
