package io.saasforge.app.sandbox.fileparsing;

import io.saasforge.fileparsing.autoconfigure.FileParsingRemoteToolAutoConfiguration;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolSources;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class FileParsingSandboxToolConfigurationTest {
    @Test void sourceAndReadOnlyInspectorAreAvailableWithoutAnExternalExecutionService() {
        var repository = mock(SandboxNativeExecutionRepository.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                FileParsingRemoteToolAutoConfiguration.class, FileParsingSandboxToolConfiguration.class))
                .withBean(SandboxNativeExecutionRepository.class, () -> repository)
                .withBean(FileParseResourceAdmission.class, () -> mock(FileParseResourceAdmission.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(FileParsingSandboxToolSource.class).hasSingleBean(FileParsingSandboxNativeInspection.class);
                    var source = context.getBean(FileParseRemoteToolSources.class);
                    assertThat(source.find(new VerifiedRemoteExecution(VerifiedRemoteExecution.Producer.SANDBOX,
                            new FileParseFlowScope(7L, 10L), 300L, "a".repeat(64)))).isEmpty();
                    verify(repository).find(new SandboxRuntimeScope(7L, 10L), 300L);
                });
    }
}
