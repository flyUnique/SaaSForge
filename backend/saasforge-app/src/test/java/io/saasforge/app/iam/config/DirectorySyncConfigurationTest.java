package io.saasforge.app.iam.config;
import io.saasforge.app.iam.directory.DirectorySyncAsyncJobHandler;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.application.directory.DirectoryIdentityManagementService;
import io.saasforge.iam.application.directory.DirectorySyncApplicationService;
import io.saasforge.iam.application.directory.DirectoryUserProvisioningService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.DirectorySyncRunRepository;
import io.saasforge.iam.port.directory.DirectorySyncSubmissionPort;
import io.saasforge.iam.port.directory.DirectoryUserCandidateRepository;
import io.saasforge.iam.port.directory.ExternalIdentityChangePublisher;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthorizationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
class DirectorySyncConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(DirectorySyncConfiguration.class, DingtalkDirectoryConfiguration.class)
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(AuthorizationPort.class, () -> mock(AuthorizationPort.class))
            .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
            .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
            .withBean(IamTenantService.class, () -> mock(IamTenantService.class))
            .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
            .withBean(DirectorySyncRunRepository.class, () -> mock(DirectorySyncRunRepository.class))
            .withBean(DirectoryUserProvisioningService.class, () -> mock(DirectoryUserProvisioningService.class))
            .withBean(ExternalIdentityRepository.class, () -> mock(ExternalIdentityRepository.class))
            .withBean(ExternalIdentityChangePublisher.class, () -> mock(ExternalIdentityChangePublisher.class))
            .withBean(IamAppClientRepository.class, () -> mock(IamAppClientRepository.class))
            .withBean(IamUserRepository.class, () -> mock(IamUserRepository.class))
            .withBean(DirectoryUserCandidateRepository.class, () -> mock(DirectoryUserCandidateRepository.class))

            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));
    @Test void assemblesEmptyDirectoryWithoutDisablingMechanisms() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(DirectorySyncApplicationService.class);
            assertThat(context).hasSingleBean(DirectoryIdentityManagementService.class);
            assertThat(context).hasSingleBean(DirectorySyncAsyncJobHandler.class);
            assertThat(context.getBeansOfType(io.saasforge.asynctask.port.AsyncJobReconciliationContributor.class))
                    .containsKey("directorySyncJobReconciler");
            verifyNoInteractions(context.getBean(IamAppClientRepository.class));
        });
    }
    @Test void backsOffForCustomSubmissionPort() {
        var port = mock(DirectorySyncSubmissionPort.class);
        runner.withBean(DirectorySyncSubmissionPort.class, () -> port).run(context -> {
            assertThat(context).hasNotFailed(); assertThat(context.getBean(DirectorySyncSubmissionPort.class)).isSameAs(port);
            verifyNoInteractions(context.getBean(IamAppClientRepository.class));
        });
    }
}
