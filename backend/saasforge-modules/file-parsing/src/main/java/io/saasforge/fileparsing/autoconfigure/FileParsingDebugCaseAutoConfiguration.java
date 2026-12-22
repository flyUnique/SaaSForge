package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.fileparsing.adapter.file.FileParseDebugFileAdapter;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;

@AutoConfiguration(after = {FileParsingDebugSourceAutoConfiguration.class,FileParsingDebugPersistenceAutoConfiguration.class})
@ConditionalOnBean({FileParseDebugSourceService.class,FileParseDebugRepository.class,FileApplicationService.class,PlatformTransactionManager.class})
public class FileParsingDebugCaseAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugRetentionService fileParseDebugRetentionService(
            io.saasforge.fileparsing.port.FileParseDebugRetentionRepository retention,FileParseDebugRepository owners,
            io.saasforge.fileparsing.port.FileParseDebugStagingRepository ledger,
            io.saasforge.fileparsing.application.debug.FileParseDebugStagingService staging,FileApplicationService files,
            io.saasforge.asynctask.port.AsyncJobRepository jobs,io.saasforge.retention.port.RetentionHoldLookup holds,
            io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup calls,Clock clock) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugRetentionService(retention,owners,ledger,staging,files,jobs,holds,calls,clock);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.adapter.retention.FileParseDebugRunRetentionContributor fileParseDebugRunRetentionContributor(
            io.saasforge.fileparsing.port.FileParseDebugRetentionRepository retention,
            io.saasforge.fileparsing.application.debug.FileParseDebugRetentionService service) {
        return new io.saasforge.fileparsing.adapter.retention.FileParseDebugRunRetentionContributor(retention,service);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.adapter.retention.FileParseDebugExpectedRetentionContributor fileParseDebugExpectedRetentionContributor(
            io.saasforge.fileparsing.port.FileParseDebugRetentionRepository retention,
            io.saasforge.fileparsing.application.debug.FileParseDebugRetentionService service) {
        return new io.saasforge.fileparsing.adapter.retention.FileParseDebugExpectedRetentionContributor(retention,service);
    }
    @Bean @ConditionalOnMissingBean(FileParseDebugFilePort.class)
    FileParseDebugFileAdapter fileParseDebugFilePort(FileApplicationService files,PlatformTransactionManager transactions,Clock clock,io.saasforge.fileparsing.application.debug.FileParseDebugStagingService staging) {
        return new FileParseDebugFileAdapter(files,new TransactionTemplate(transactions),clock,staging);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugStagingService fileParseDebugStagingService(
            io.saasforge.fileparsing.port.FileParseDebugStagingRepository staging,FileParseDebugRepository owners,
            FileApplicationService files,io.saasforge.retention.port.RetentionHoldLookup holds,PlatformTransactionManager transactions,Clock clock,io.saasforge.asynctask.port.AsyncJobRepository jobs,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort> flowAuthority) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugStagingService(staging,owners,files,holds,new TransactionTemplate(transactions),clock,jobs,flowAuthority.getIfAvailable());
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.adapter.retention.FileParseDebugStagingRetentionContributor fileParseDebugStagingRetentionContributor(
            io.saasforge.fileparsing.port.FileParseDebugStagingRepository repository,io.saasforge.fileparsing.application.debug.FileParseDebugStagingService service) {
        return new io.saasforge.fileparsing.adapter.retention.FileParseDebugStagingRetentionContributor(repository,service);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService fileParseDebugReferenceService(
            FileParseDebugRepository repository,io.saasforge.asynctask.port.AsyncJobRepository jobs,
            FileParseDebugCaseService cases,FileParseDebugSourceService sources,FileParseDebugFilePort files,Clock clock) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService(repository,jobs,cases,sources,files,clock);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugOutputService fileParseDebugOutputService(
            FileParseDebugRepository repository,io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner owners,
            FileParseDebugCaseService cases,FileParseDebugSourceService sources,
            io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization authorization,
            FileParseDebugFilePort references,io.saasforge.fileparsing.port.FileParseDebugOutputFilePort files,
            PlatformTransactionManager transactions,Clock clock) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugOutputService(repository,owners,cases,sources,
                authorization,references,files,new TransactionTemplate(transactions),clock);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugReuseService fileParseDebugReuseService(
            FileParseDebugRepository repository,io.saasforge.asynctask.port.AsyncJobRepository jobs,
            io.saasforge.fileparsing.application.debug.FileParseDebugOutputService outputs,FileParseDebugSourceService sources,
            FileParseDebugFilePort references,io.saasforge.fileparsing.port.FileParseDebugOutputFilePort files,Clock clock,
            io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup calls) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugReuseService(repository,jobs,outputs,sources,references,files,clock,calls);
    }
    @Bean @ConditionalOnMissingBean
    FileParseGoldenComparator fileParseGoldenComparator() { return new FileParseGoldenComparator(); }
    @Bean @ConditionalOnMissingBean
    FileParseDebugCaseService fileParseDebugCaseService(FileParseDebugRepository repository,FileParseDebugSourceService source,
            FileParseDebugFilePort files,FileParseGoldenComparator comparator,PlatformTransactionManager transactions,ObjectMapper json,Clock clock) {
        return new FileParseDebugCaseService(repository,source,files,comparator,new TransactionTemplate(transactions),json,clock,MybatisPlusIdGenerator::nextId);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalFiles fileParseDebugTechnicalFiles(
            FileParseDebugRepository repository,io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner owners,
            io.saasforge.fileparsing.application.debug.FileParseDebugOutputService outputs,FileParseDebugSourceService sources,
            io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization authorization,FileParseDebugFilePort references,
            io.saasforge.fileparsing.port.FileParseDebugOutputFilePort files,PlatformTransactionManager transactions,Clock clock) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalFiles(repository,owners,outputs,sources,authorization,references,files,new TransactionTemplate(transactions),clock);
    }
}
