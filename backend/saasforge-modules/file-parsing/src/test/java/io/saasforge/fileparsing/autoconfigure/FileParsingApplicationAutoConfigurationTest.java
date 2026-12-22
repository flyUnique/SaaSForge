package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingApplicationAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    FileParsingFoundationAutoConfiguration.class,
                    FileParsingApplicationAutoConfiguration.class
            ));

    @Test
    void registersRequestSubmissionServiceWhenEnabledAndDependenciesExist() {
        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileParseProfileRepository.class, () -> mock(FileParseProfileRepository.class))
                .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
                .withBean(FileParseInputItemRepository.class, () -> mock(FileParseInputItemRepository.class))
                .withBean(FileParseArtifactRepository.class, () -> mock(FileParseArtifactRepository.class))
                .withBean(FileParseInputBindingPort.class, () -> mock(FileParseInputBindingPort.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseRequestSubmissionService.class);
                });
    }

    @Test
    void backsOffForUserProvidedRequestSubmissionService() {
        FileParseRequestSubmissionService custom = mock(FileParseRequestSubmissionService.class);

        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileParseRequestSubmissionService.class, () -> custom)
                .withBean(FileParseProfileRepository.class, () -> mock(FileParseProfileRepository.class))
                .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
                .withBean(FileParseInputItemRepository.class, () -> mock(FileParseInputItemRepository.class))
                .withBean(FileParseArtifactRepository.class, () -> mock(FileParseArtifactRepository.class))
                .withBean(FileParseInputBindingPort.class, () -> mock(FileParseInputBindingPort.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseRequestSubmissionService.class);
                    assertThat(context.getBean(FileParseRequestSubmissionService.class)).isSameAs(custom);
                });
    }

    private static String[] validEnabledProperties() {
        return new String[]{
                };
    }
}
