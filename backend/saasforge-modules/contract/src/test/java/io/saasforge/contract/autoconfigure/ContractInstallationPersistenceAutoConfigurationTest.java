package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.contract.port.ContractTemplatePublicationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractInstallationPersistenceAutoConfigurationTest {
    @Test void qualifiedExternalDependenciesRegisterBothExactNativeRepositories() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractInstallationPersistenceAutoConfiguration.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(ContractTemplateInstallationRepository.class));
        runner.withBean(JdbcTemplate.class,()->mock(JdbcTemplate.class)).run(context -> assertThat(context).doesNotHaveBean(ContractTemplateInstallationRepository.class));
        runner.withBean(JdbcTemplate.class,()->mock(JdbcTemplate.class)).withBean(ObjectMapper.class,()->new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .run(context -> { assertThat(context).hasSingleBean(ContractTemplateInstallationRepository.class);assertThat(context).hasSingleBean(ContractTemplatePublicationRepository.class); });
    }
}
