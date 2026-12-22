package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowAuthoringService;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.support.FileParseToolFlowFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowAuthoringAutoConfigurationTest {
    @Test void usesActualRegisteredSoftwareToolsWithoutAnExternalProviderOrSwitch() {
        var tool = FileParseToolFlowFixtures.tool("test.inspect", "1");
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowAuthoringAutoConfiguration.class))
                .withBean(FileParseTool.class, () -> tool)
                .withBean(FileParseProfileManagementApplicationService.class, () -> mock(FileParseProfileManagementApplicationService.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(FileParseToolRegistry.class).hasSingleBean(FileParseFlowAuthoringService.class);
                    assertThat(context.getBean(FileParseToolRegistry.class).list()).containsExactly(tool);
                });
    }
    @Test void anExplicitRegistryIsNotReplacedAndMissingProfilesCannotCreateAnAuthoringService() {
        var registry = new FileParseToolRegistry(java.util.List.of());
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowAuthoringAutoConfiguration.class))
                .withBean(FileParseToolRegistry.class, () -> registry).run(context -> {
                    assertThat(context.getBean(FileParseToolRegistry.class)).isSameAs(registry);
                    assertThat(context).doesNotHaveBean(FileParseFlowAuthoringService.class);
                });
    }
}
