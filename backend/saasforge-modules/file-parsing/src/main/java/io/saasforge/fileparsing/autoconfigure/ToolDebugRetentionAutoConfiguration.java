package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.adapter.file.ToolDebugFileMutationGuard;
import io.saasforge.fileparsing.adapter.file.ToolDebugStagingCleanup;
import io.saasforge.fileparsing.adapter.retention.ToolDebugJobRetentionGuard;
import io.saasforge.fileparsing.adapter.retention.ToolDebugRetentionContributor;
import io.saasforge.fileparsing.application.tooldebug.ToolDebugRetentionService;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.time.Clock;

@AutoConfiguration(after={ToolDebugPersistenceAutoConfiguration.class,io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration.class},afterName="io.saasforge.retention.autoconfigure.DataRetentionPhysicalCleanupAutoConfiguration")
@ConditionalOnBean({ToolDebugRepository.class,AsyncJobRepository.class,RetentionHoldLookup.class,RetentionPhysicalCleanupGuard.class,FileApplicationService.class})
public class ToolDebugRetentionAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    ToolDebugRetentionService toolDebugRetentionService(ToolDebugRepository repository,AsyncJobRepository jobs,RetentionHoldLookup holds,PlatformTransactionManager transactions,Clock clock){return new ToolDebugRetentionService(repository,jobs,holds,new TransactionTemplate(transactions),clock);}
    @Bean @ConditionalOnMissingBean
    ToolDebugFileMutationGuard toolDebugFileMutationGuard(ToolDebugRepository repository,ObjectProvider<ToolDebugRetentionService> retention){return new ToolDebugFileMutationGuard(repository,retention::getObject);}
    @Bean @ConditionalOnMissingBean
    ToolDebugStagingCleanup toolDebugStagingCleanup(ToolDebugRepository repository,FileApplicationService files,ToolDebugRetentionService retention,PlatformTransactionManager transactions,RetentionPhysicalCleanupGuard physical,Clock clock){return new ToolDebugStagingCleanup(repository,files,retention,new TransactionTemplate(transactions),physical,clock);}
    @Bean @ConditionalOnMissingBean(name="toolDebugRunRetentionContributor")
    ToolDebugRetentionContributor toolDebugRunRetentionContributor(ToolDebugRepository repository,ToolDebugRetentionService retention,ToolDebugStagingCleanup cleanup){return new ToolDebugRetentionContributor(true,repository,retention,cleanup);}
    @Bean @ConditionalOnMissingBean(name="toolDebugFileRetentionContributor")
    ToolDebugRetentionContributor toolDebugFileRetentionContributor(ToolDebugRepository repository,ToolDebugRetentionService retention,ToolDebugStagingCleanup cleanup){return new ToolDebugRetentionContributor(false,repository,retention,cleanup);}
    @Bean @ConditionalOnMissingBean
    ToolDebugJobRetentionGuard toolDebugJobRetentionGuard(DataSource source){return new ToolDebugJobRetentionGuard(new JdbcTemplate(source));}
}
