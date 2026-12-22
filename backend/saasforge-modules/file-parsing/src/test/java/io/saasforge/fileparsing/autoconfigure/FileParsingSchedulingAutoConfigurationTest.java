package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.concurrency.FileParseExecutionLane;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class FileParsingSchedulingAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FileParsingSchedulingAutoConfiguration.class));
    @Test void bothReservedLanesAreInstalledAndInvalidZeroReservationFailsStartup() {
        runner.run(context -> assertThat(context.getBeansOfType(FileParseExecutionLane.class)).hasSize(2));
        runner.withPropertyValues("saasforge.file-parsing.light-execution-capacity=0")
                .run(context -> assertThat(context).hasFailed());
    }
}
