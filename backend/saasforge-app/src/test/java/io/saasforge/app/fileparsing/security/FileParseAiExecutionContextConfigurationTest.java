package io.saasforge.app.fileparsing.security;

import io.saasforge.app.security.AppContextResolverConfiguration;
import io.saasforge.fileparsing.autoconfigure.FileParsingPersistenceAutoConfiguration;
import io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParseAiExecutionContextConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FileParseAiExecutionContextConfiguration.class))
            .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
            .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
            .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class));

    @Test
    void fileParseAiExecutionContextConfigurationIsImportedAfterFileParsingAndIamContext() {
        ImportCandidates imports = ImportCandidates.load(
                AutoConfiguration.class,
                FileParseAiExecutionContextConfigurationTest.class.getClassLoader()
        );

        assertThat(imports).contains(FileParseAiExecutionContextConfiguration.class.getName());
        assertThat(FileParseAiExecutionContextConfiguration.class.getAnnotation(AutoConfiguration.class).after())
                .containsExactlyInAnyOrder(
                        FileParsingPersistenceAutoConfiguration.class,
                        IamPersistenceAutoConfiguration.class,
                        AppContextResolverConfiguration.class
                );
    }

    @Test
    void registersRequestedByResolverWhenDependenciesExist() {
        contextRunner.run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(FileParseAiExecutionContextResolver.class)
                .hasSingleBean(RequestedByFileParseAiExecutionContextResolver.class));
    }

    @Test
    void backsOffWithoutFileParseRequestRepository() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(FileParseAiExecutionContextConfiguration.class))
                .withBean(AppContextResolver.class, () -> mock(AppContextResolver.class))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(FileParseAiExecutionContextResolver.class));
    }
}
