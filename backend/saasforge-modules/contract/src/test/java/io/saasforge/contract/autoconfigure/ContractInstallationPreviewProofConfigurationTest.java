package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractInstallationPreviewProofConfigurationTest {
    @Test void actualPreviewProofRequiresIndependentTransactionAndNativeWitnesses() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractInstallationPreviewProofPersistenceAutoConfiguration.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewProofRepository.class));
        var qualified=runner.withBean(JdbcTemplate.class,()->mock(JdbcTemplate.class))
                .withBean(ContractTemplateInstallationRepository.class,()->mock(ContractTemplateInstallationRepository.class))
                .withBean(io.saasforge.contract.application.ContractTemplateInstallationService.class,()->mock(io.saasforge.contract.application.ContractTemplateInstallationService.class))
                .withBean(ContractInstallationPreviewRepository.class,()->mock(ContractInstallationPreviewRepository.class))
                .withBean(PlatformTransactionManager.class,()->mock(PlatformTransactionManager.class));
        qualified.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewProofRepository.class));
        qualified.withBean(Clock.class,Clock::systemUTC).run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewProofRepository.class));
        qualified.withBean(Clock.class,Clock::systemUTC)
                .withBean(ContractInstallationPreviewExecutionAccessPort.class,()->mock(ContractInstallationPreviewExecutionAccessPort.class))
                .run(context -> assertThat(context).hasSingleBean(ContractInstallationPreviewProofRepository.class));
    }
}
