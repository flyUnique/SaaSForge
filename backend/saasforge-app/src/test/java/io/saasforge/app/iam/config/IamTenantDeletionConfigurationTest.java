package io.saasforge.app.iam.config;

import io.saasforge.app.iam.adapter.persistence.PlatformTenantDeletionGuard;
import io.saasforge.iam.port.IamTenantDeletionGuard;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class IamTenantDeletionConfigurationTest {
    @Test
    void alwaysRegistersPlatformGuard() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        new ApplicationContextRunner().withUserConfiguration(IamTenantDeletionConfiguration.class)
                .withBean(JdbcTemplate.class, () -> jdbc).run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(IamTenantDeletionGuard.class);
                    assertThat(context.getBean(IamTenantDeletionGuard.class)).isInstanceOf(PlatformTenantDeletionGuard.class);
                });
    }
}
