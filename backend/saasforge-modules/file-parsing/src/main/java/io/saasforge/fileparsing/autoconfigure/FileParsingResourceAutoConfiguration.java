package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.resource.PostgresFileParseResourceAdmission;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceRegistration;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = {FileParsingPersistenceAutoConfiguration.class, FileParsingFoundationAutoConfiguration.class, FileParsingDebugPersistenceAutoConfiguration.class},
        before = FileParsingRuntimeAutoConfiguration.class)
@ConditionalOnBean({DataSource.class, PlatformTransactionManager.class, FileParseRequestRepository.class})
public class FileParsingResourceAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner fileParseDebugExecutionOwner(
            io.saasforge.fileparsing.port.FileParseDebugRepository runs,
            io.saasforge.asynctask.port.AsyncJobRepository jobs, Clock clock,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization> authorization) {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner(runs, jobs, clock, authorization::getObject);
    }
    @Bean @ConditionalOnMissingBean
    io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance fileParseMediaIdentityAcceptance(
            FileParseRequestRepository requests, io.saasforge.asynctask.port.AsyncJobRepository jobs,
            io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner owners) {
        return new io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance(requests,jobs,owners);
    }
    @Bean @ConditionalOnMissingBean(FileParseResourceAdmission.class)
    FileParseResourceAdmission fileParseResourceAdmission(DataSource source, PlatformTransactionManager transactions, Clock clock) {
        return new PostgresFileParseResourceAdmission(new JdbcTemplate(source), new TransactionTemplate(transactions), clock);
    }
    @Bean(destroyMethod = "close") @ConditionalOnMissingBean
    FileParseResourceCalls fileParseResourceCalls(FileParseResourceAdmission admission, FileParseRequestRepository requests,
            FileParsingProperties properties, Clock clock, List<FileParseResourceRegistration> registrations,
            io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner owners,
            io.saasforge.asynctask.port.AsyncJobRepository jobs) {
        return new FileParseResourceCalls(admission, requests, properties, clock, registrations, owners)
                .withExecutionDeadline(new io.saasforge.fileparsing.application.scheduling.FileParseExecutionDeadline(jobs));
    }
}
