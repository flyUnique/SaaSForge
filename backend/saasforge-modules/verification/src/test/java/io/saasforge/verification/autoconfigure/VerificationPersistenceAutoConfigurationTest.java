package io.saasforge.verification.autoconfigure;

import io.saasforge.verification.adapter.persistence.mybatis.VerificationChallengeMapper;
import io.saasforge.verification.adapter.persistence.mybatis.VerificationGrantMapper;
import io.saasforge.verification.port.VerificationRepository;
import io.saasforge.retention.port.RetentionCleanupContributor;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class VerificationPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(VerificationPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
            .withBean(VerificationGrantMapper.class, () -> mock(VerificationGrantMapper.class))
            .withBean(VerificationChallengeMapper.class, () -> mock(VerificationChallengeMapper.class));

    @Test
    void assemblesWithoutCentralAuditWriter() {
        contextRunner.run(context -> assertThat(context).hasNotFailed().hasSingleBean(VerificationRepository.class));
    }

    @Test
    void registersRepositoryWhenMappersExist() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(VerificationRepository.class);
            assertThat(context).getBeans(RetentionCleanupContributor.class).hasSize(0);
        });
    }

    @Test
    void registersIndependentSecretMaintenanceWithoutRetentionTargets() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(io.saasforge.verification.application.VerificationSecretCleanupService.class);
            assertThat(context.getBeansOfType(RetentionCleanupContributor.class).values())
                    .allMatch(contributor -> contributor.policy().action() == io.saasforge.retention.core.RetentionAction.DELETE);
        });
    }

    @Test
    void backsOffWhenRepositoryAlreadyExists() {
        VerificationRepository customRepository = mock(VerificationRepository.class);

        contextRunner
                .withBean(VerificationRepository.class, () -> customRepository)
                .run(context -> assertThat(context).getBean(VerificationRepository.class).isSameAs(customRepository));
    }
}
