package io.saasforge.metadatarelease.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisReleaseInstallationRepository;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.EnvironmentBindingMapper;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.ReleaseInstallationMapper;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

class MetadataReleasePersistenceAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MetadataReleasePersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, MetadataReleasePersistenceAutoConfigurationTest::sqlSessionFactory)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS))
            .withBean(Clock.class, Clock::systemUTC)
            .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                    () -> org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class));

    @Test
    void registersScopedRepositoriesWithoutCentralAudit() {
        runner.withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class,
                () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ReleaseInstallationMapper.class);
            assertThat(context).hasSingleBean(EnvironmentBindingMapper.class);
            assertThat(context).hasSingleBean(io.saasforge.metadatarelease.port.InstallationMaterialRepository.class);
            assertThat(context).hasSingleBean(io.saasforge.metadatarelease.adapter.persistence.mybatis.InstallationMaterialMapper.class);
            assertThat(context).hasSingleBean(ReleaseInstallationRepository.class);
            assertThat(context).hasSingleBean(EnvironmentBindingRepository.class);
            assertThat(context).hasSingleBean(EnvironmentBindingService.class);
            assertThat(context).hasSingleBean(io.saasforge.metadatarelease.core.EnvironmentBindingRegistry.class);
            assertThat(context).hasSingleBean(io.saasforge.metadatarelease.core.InstallationOwnerResolver.class);

            assertThat(context.getBean(ReleaseInstallationRepository.class))
                    .isInstanceOf(MybatisReleaseInstallationRepository.class);

        });
    }

    @Test
    void doesNotAdvertiseNativeBindingOrOwnerResolutionWithoutNativeAuthorization() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ReleaseInstallationRepository.class);
            assertThat(context).doesNotHaveBean(EnvironmentBindingService.class);
            assertThat(context).doesNotHaveBean(io.saasforge.metadatarelease.core.EnvironmentBindingRegistry.class);
            assertThat(context).doesNotHaveBean(io.saasforge.metadatarelease.core.InstallationOwnerResolver.class);
            assertThat(context).doesNotHaveBean(io.saasforge.metadatarelease.port.PreparationExecutionPort.class);
        });
    }

    @Test
    void nativeTaskRepositoryRegistersThePreparationExecutionFence() {
        runner.withBean(io.saasforge.asynctask.port.AsyncJobRepository.class,
                () -> org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobRepository.class)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(io.saasforge.metadatarelease.port.PreparationExecutionPort.class);
        });
    }

    @Test
    void doesNotRegisterPersistenceWithoutSqlSessionFactory() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withConfiguration(AutoConfigurations.of(MetadataReleasePersistenceAutoConfiguration.class))
                .withBean(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadatarelease.port.LiveReleaseAuthorizationPort.class, org.mockito.Mockito.CALLS_REAL_METHODS))
            .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(ReleaseInstallationMapper.class);
                    assertThat(context).doesNotHaveBean(EnvironmentBindingMapper.class);
                    assertThat(context).doesNotHaveBean(ReleaseInstallationRepository.class);
                    assertThat(context).doesNotHaveBean(EnvironmentBindingRepository.class);
                    assertThat(context).doesNotHaveBean(EnvironmentBindingService.class);
                });
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration(new Environment(
                "test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource()
        ));
        configuration.setMapUnderscoreToCamelCase(true);
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
