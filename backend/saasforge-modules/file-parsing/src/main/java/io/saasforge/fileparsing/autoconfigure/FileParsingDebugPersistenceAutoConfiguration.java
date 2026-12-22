package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.file.FileParseDebugFileMutationGuard;
import io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;

@AutoConfiguration(after = FileParsingPersistenceAutoConfiguration.class)
@ConditionalOnBean({DataSource.class, PlatformTransactionManager.class})
public class FileParsingDebugPersistenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.adapter.retention.FileParseDebugJobRetentionGuard fileParseDebugJobRetentionGuard(DataSource source) {
        return new io.saasforge.fileparsing.adapter.retention.FileParseDebugJobRetentionGuard(new JdbcTemplate(source));
    }
    @Bean @ConditionalOnMissingBean(FileParseDebugRepository.class)
    FileParseDebugRepository fileParseDebugRepository(DataSource source, PlatformTransactionManager transactions, ObjectMapper json,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe> nativeRetention) {
        return new PostgresFileParseDebugRepository(new JdbcTemplate(source), new TransactionTemplate(transactions), json, nativeRetention::getIfUnique);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.port.FileParseDebugRetentionRepository fileParseDebugRetentionRepository(DataSource source) {
        return new io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRetentionRepository(new JdbcTemplate(source));
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.port.FileParseDebugStagingRepository fileParseDebugStagingRepository(DataSource source) {
        return new io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugStagingRepository(new JdbcTemplate(source));
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard fileParseDebugStagingHoldGuard(
            io.saasforge.fileparsing.port.FileParseDebugStagingRepository staging,io.saasforge.retention.port.RetentionHoldLookup holds,java.time.Clock clock) {
        return new io.saasforge.fileparsing.adapter.file.FileParseDebugStagingHoldGuard(staging,holds,clock);
    }
    @Bean @ConditionalOnMissingBean
    FileParseDebugFileMutationGuard fileParseDebugFileMutationGuard(FileParseDebugRepository repository) {
        return new FileParseDebugFileMutationGuard(repository);
    }
}
