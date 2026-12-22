package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractInstallationPreviewConfigurationTest {
    @Test void witnessRepositoryRequiresNativeDocumentCodec() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractInstallationPreviewPersistenceAutoConfiguration.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewRepository.class));
        runner.withBean(JdbcTemplate.class,()->mock(JdbcTemplate.class)).run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewRepository.class));
        runner.withBean(JdbcTemplate.class,()->mock(JdbcTemplate.class)).withBean(DocumentTemplateContentCodec.class,()->new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper()))
                .run(context -> assertThat(context).hasSingleBean(ContractInstallationPreviewRepository.class));
    }
    @Test void realScopedSubmissionRequiresAllExternalMechanisms() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractInstallationPreviewSubmissionAutoConfiguration.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewSubmissionService.class));
        var qualified=runner.withBean(ContractTemplateInstallationService.class,()->mock(ContractTemplateInstallationService.class))
                .withBean(ContractInstallationPreviewRepository.class,()->mock(ContractInstallationPreviewRepository.class))
                .withBean(AsyncJobService.class,()->mock(AsyncJobService.class)).withBean(AsyncJobRepository.class,()->mock(AsyncJobRepository.class))
                .withBean(PlatformTransactionManager.class,()->mock(PlatformTransactionManager.class));
        qualified.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewSubmissionService.class));
        qualified.withBean(Clock.class,Clock::systemUTC).run(context -> assertThat(context).hasSingleBean(ContractInstallationPreviewSubmissionService.class));
    }
}
