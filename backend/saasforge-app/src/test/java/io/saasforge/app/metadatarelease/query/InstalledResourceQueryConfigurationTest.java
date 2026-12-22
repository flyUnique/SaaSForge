package io.saasforge.app.metadatarelease.query;

import io.saasforge.app.metadatarelease.config.InstalledResourceQueryConfiguration;
import io.saasforge.app.metadatarelease.web.InstalledResourceController;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class InstalledResourceQueryConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(InstalledResourceQueryConfiguration.class))
            .withBean(DataSource.class, () -> mock(DataSource.class))
            .withBean(InstalledResourceController.class);

    @Test
    void registersQueryAndControllerWithoutRequiringReleaseManagementPermissionBeans() {
        runner.withPropertyValues("saasforge.env=target-test")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(InstalledResourceQueryService.class);
                    assertThat(context).hasSingleBean(InstalledResourceController.class);
                });
    }

    @Test
    void defaultQueryAndControllerRequireNoModuleSwitch() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(InstalledResourceQueryService.class);
            assertThat(context).hasSingleBean(InstalledResourceController.class);
        });
    }
}
