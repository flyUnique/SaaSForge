package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.contract.port.ContractTemplatePublicationRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractInstallationServicesAutoConfigurationTest {
    @Test void nativeServiceRequiresEveryQualifiedExternalPort() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractInstallationServicesAutoConfiguration.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(ContractTemplateInstallationService.class));
        var qualified=runner.withBean(ContractTemplateInstallationRepository.class,()->mock(ContractTemplateInstallationRepository.class))
                .withBean(ContractTemplatePublicationRepository.class,()->mock(ContractTemplatePublicationRepository.class))
                .withBean(io.saasforge.contract.port.ContractTemplateVersionRepository.class,()->mock(io.saasforge.contract.port.ContractTemplateVersionRepository.class))
                .withBean(NativeInstallationJournal.class,()->mock(NativeInstallationJournal.class)).withBean(PlatformTransactionManager.class,()->mock(PlatformTransactionManager.class))
                .withBean(Clock.class,Clock::systemUTC);
        qualified.run(context -> assertThat(context).doesNotHaveBean(ContractTemplateInstallationService.class));
        qualified.withBean(MetadataOwnerAuthorizationPort.class,()->mock(MetadataOwnerAuthorizationPort.class))
                .run(context -> assertThat(context).hasSingleBean(ContractTemplateInstallationService.class));
    }
}
