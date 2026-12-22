package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowDependencyGuard;
import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowFileMutationGuard;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

/** Provenance guards are always installed when the platform database is present, without supplier credentials. */
@AutoConfiguration(after = FileParsingToolFlowPersistenceAutoConfiguration.class)
@ConditionalOnBean(DataSource.class)
public class FileParsingToolFlowRetentionAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    public FileParseFlowDependencyGuard fileParseFlowDependencyGuard(DataSource source) {
        return new FileParseFlowDependencyGuard(new JdbcTemplate(source));
    }
    @Bean @ConditionalOnMissingBean
    public FileParseFlowFileMutationGuard fileParseFlowFileMutationGuard(FileParseFlowDependencyGuard references) {
        return new FileParseFlowFileMutationGuard(references);
    }
}
