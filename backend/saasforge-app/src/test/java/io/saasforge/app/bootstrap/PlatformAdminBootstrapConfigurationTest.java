package io.saasforge.app.bootstrap;

import io.saasforge.iam.port.PasswordHasher;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class PlatformAdminBootstrapConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PlatformAdminBootstrapConfiguration.class)
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
            .withBean(PasswordHasher.class, () -> mock(PasswordHasher.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void defaultsToDisabled() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(PlatformAdminInitializer.class)
                .doesNotHaveBean(ApplicationRunner.class));
    }

    @Test
    void assemblesTheExplicitInitializerWhenEnabled() {
        runner.withPropertyValues("saasforge.bootstrap.admin.enabled=true").run(context ->
                assertThat(context).hasNotFailed().hasSingleBean(PlatformAdminInitializer.class)
                        .hasSingleBean(ApplicationRunner.class));
    }
}
