package io.saasforge.app.iam.config;
import io.saasforge.app.iam.directory.DirectorySyncAsyncJobHandler;
import io.saasforge.app.iam.directory.DirectorySyncAsyncSubmitter;
import io.saasforge.app.iam.directory.DirectorySyncJobAuthority;
import io.saasforge.app.iam.directory.DirectorySyncJobReconciler;
import io.saasforge.app.iam.directory.DirectorySyncScheduledTaskHandler;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.application.directory.DirectoryIdentityManagementService;
import io.saasforge.iam.application.directory.DirectoryIdentityQueryService;
import io.saasforge.iam.application.directory.DirectoryManagementAuthorization;
import io.saasforge.iam.application.directory.DirectorySyncApplicationService;
import io.saasforge.iam.application.directory.DirectoryUserProvisioningService;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.DirectoryExecutionAuthority;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.port.directory.DirectorySyncRunRepository;
import io.saasforge.iam.port.directory.DirectorySyncSubmissionPort;
import io.saasforge.iam.port.directory.DirectoryUserCandidateRepository;
import io.saasforge.iam.port.directory.ExternalIdentityChangePublisher;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthorizationPort;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class DirectorySyncConfiguration {
    @Bean
    DirectoryManagementAuthorization directoryManagementAuthorization(DirectorySourceRegistry sources, AuthorizationPort authorization) {
        return new DirectoryManagementAuthorization(sources, authorization);
    }
    @Bean
    @ConditionalOnMissingBean(DirectorySyncSubmissionPort.class)
    DirectorySyncSubmissionPort directorySyncSubmissionPort(AsyncJobService jobs) { return new DirectorySyncAsyncSubmitter(jobs); }
    @Bean
    @ConditionalOnMissingBean(DirectoryExecutionAuthority.class)
    DirectoryExecutionAuthority directoryExecutionAuthority(AsyncJobRepository jobs, IamTenantService tenants) {
        return new DirectorySyncJobAuthority(jobs, tenants);
    }
    @Bean
    DirectorySyncApplicationService directorySyncApplicationService(DirectorySourceRegistry sources, DirectorySyncRunRepository runs,
            DirectoryUserProvisioningService provisioning, DirectorySyncSubmissionPort submissions, DirectoryManagementAuthorization authorization,
            DirectoryExecutionAuthority authority, Clock clock, PlatformTransactionManager transactions) {
        return new DirectorySyncApplicationService(sources, runs, provisioning, submissions, authorization, authority,
                MybatisPlusIdGenerator::nextId, clock, transactions);
    }
    @Bean
    DirectoryIdentityManagementService directoryIdentityManagementService(IamUserRepository users, ExternalIdentityRepository identities,
            ExternalIdentityChangePublisher publisher, DirectoryManagementAuthorization authorization, Clock clock) {
        return new DirectoryIdentityManagementService(users, identities, publisher, authorization, clock);
    }
    @Bean
    DirectoryIdentityQueryService directoryIdentityQueryService(DirectoryManagementAuthorization authorization, ExternalIdentityRepository identities,
            IamUserRepository users, DirectoryUserCandidateRepository candidates) {
        return new DirectoryIdentityQueryService(authorization, identities, users, candidates);
    }
    @Bean
    DirectorySyncAsyncJobHandler directorySyncAsyncJobHandler(DirectorySyncApplicationService sync, AppContextResolver apps) {
        return new DirectorySyncAsyncJobHandler(sync, apps);
    }
    @Bean
    DirectorySyncScheduledTaskHandler directorySyncScheduledTaskHandler(DirectorySyncApplicationService sync, AppContextResolver apps, IamTenantService tenants) {
        return new DirectorySyncScheduledTaskHandler(sync, apps, tenants);
    }
    @Bean
    DirectorySyncJobReconciler directorySyncJobReconciler(JdbcTemplate jdbc, DirectorySyncRunRepository runs,
            AsyncJobRepository jobs, DirectorySyncApplicationService sync) {
        return new DirectorySyncJobReconciler(jdbc, runs, jobs, sync);
    }
}
