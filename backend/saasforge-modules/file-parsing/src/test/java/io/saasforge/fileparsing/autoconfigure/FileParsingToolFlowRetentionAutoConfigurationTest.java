package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowDependencyGuard;
import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowFileMutationGuard;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowRetentionAutoConfigurationTest {
    @Test void defaultReferenceProtectionRequiresNoFeatureSwitchOrExternalProvider() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowRetentionAutoConfiguration.class))
                .withBean(DataSource.class,()->mock(DataSource.class))
                .run(context->{assertThat(context).hasSingleBean(FileParseFlowDependencyGuard.class);assertThat(context).hasSingleBean(FileParseFlowFileMutationGuard.class);});
    }
}
