package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.debug.FileParseDebugSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseArchiveExpansionService;
import io.saasforge.fileparsing.application.request.FileParseBatchBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseBusinessSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.request.FileParseSubmissionBatchService;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseSubmissionBatchRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingBusinessSubmissionAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    FileParsingFoundationAutoConfiguration.class,
                    FileParsingRuntimeAutoConfiguration.class, io.saasforge.fileparsing.autoconfigure.FileParsingAiProcessorsAutoConfiguration.class,
                    FileParsingBusinessSubmissionAutoConfiguration.class
            ));

    @Test
    void registersBusinessSubmissionServiceWhenEnabledAndDependenciesExist() {
        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileParseProfileRepository.class, () -> mock(FileParseProfileRepository.class))
                .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
                .withBean(FileParseRequestSubmissionService.class, () -> mock(FileParseRequestSubmissionService.class))
                .withBean(FileParseInputBindingPort.class, () -> mock(FileParseInputBindingPort.class))
                .withBean(FileParseSubmissionBatchRepository.class, () -> mock(FileParseSubmissionBatchRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseArchiveExpansionService.class);
                    assertThat(context).hasSingleBean(FileParseBatchBusinessSubmissionService.class);
                    assertThat(context).hasSingleBean(FileParseSubmissionBatchService.class);
                    assertThat(context).hasSingleBean(FileParseBusinessSubmissionService.class);
                    assertThat(context).hasSingleBean(FileParseDebugSubmissionService.class);
                });
    }

    @Test
    void backsOffForUserProvidedBusinessSubmissionService() {
        FileParseBusinessSubmissionService custom = mock(FileParseBusinessSubmissionService.class);

        runner.withPropertyValues(validEnabledProperties())
                .withBean(FileParseBusinessSubmissionService.class, () -> custom)
                .withBean(FileParseProfileRepository.class, () -> mock(FileParseProfileRepository.class))
                .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
                .withBean(FileParseRequestSubmissionService.class, () -> mock(FileParseRequestSubmissionService.class))
                .withBean(FileParseInputBindingPort.class, () -> mock(FileParseInputBindingPort.class))
                .withBean(FileParseSubmissionBatchRepository.class, () -> mock(FileParseSubmissionBatchRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseBusinessSubmissionService.class);
                    assertThat(context.getBean(FileParseBusinessSubmissionService.class)).isSameAs(custom);
                    assertThat(context).hasSingleBean(FileParseDebugSubmissionService.class);
                });
    }

    private static String[] validEnabledProperties() {
        return new String[]{
                };
    }
}
