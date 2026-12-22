package io.saasforge.iam.autoconfigure;

import io.saasforge.iam.port.IamOwnedReferenceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class IamOwnedReferenceAutoConfigurationTest {
    @Test void registersBoundedReadPortWithoutDatabaseIoOnlyWhenJdbcIsPresent() {
        var jdbc = mock(JdbcTemplate.class);
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(IamOwnedReferenceAutoConfiguration.class));
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(IamOwnedReferenceRepository.class));
        runner.withBean(JdbcTemplate.class, () -> jdbc).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(IamOwnedReferenceRepository.class); verify(jdbc).afterPropertiesSet(); verifyNoMoreInteractions(jdbc);
        });
    }
}
