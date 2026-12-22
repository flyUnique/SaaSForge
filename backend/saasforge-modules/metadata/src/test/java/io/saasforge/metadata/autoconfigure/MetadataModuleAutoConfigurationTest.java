package io.saasforge.metadata.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataResourceHeadMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataRevisionMapper;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.port.MetadataChangeRecorder;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.ReleaseInstallationMapper;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.autoconfigure.MetadataPublicationPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.autoconfigure.MetadataRoutingPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.routing.RouteStore;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.util.ClassUtils;

import javax.sql.DataSource;
import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

class MetadataModuleAutoConfigurationTest {

    @Test
    void discoversHistoryReleaseAndRoutingFromTheSameModule() {
        Class<?>[] configurations = discoveredConfigurations();
        assertThat(configurations).containsExactlyInAnyOrder(
                MetadataChangePersistenceAutoConfiguration.class,
                MetadataChangeRuntimeAutoConfiguration.class,
                io.saasforge.metadatachange.autoconfigure.OwnedMetadataChangeAutoConfiguration.class,
                MetadataReleasePersistenceAutoConfiguration.class,
                MetadataRoutingPersistenceAutoConfiguration.class,
                MetadataPublicationPersistenceAutoConfiguration.class,
                io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration.class
        );
        var moduleLocation = MetadataChangePersistenceAutoConfiguration.class
                .getProtectionDomain().getCodeSource().getLocation();
        for (Class<?> configuration : configurations) {
            assertThat(configuration.getProtectionDomain().getCodeSource().getLocation())
                    .isEqualTo(moduleLocation);
        }

        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withConfiguration(AutoConfigurations.of(configurations))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                        () -> org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(DataSource.class, DriverManagerDataSource::new)
                .withBean(SqlSessionFactory.class, MetadataModuleAutoConfigurationTest::sqlSessionFactory)
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(MetadataResourceHeadMapper.class)
                        .hasSingleBean(MetadataRevisionMapper.class)
                        .hasSingleBean(MetadataChangeRecorder.class)
                        .hasSingleBean(MetadataRevisionReader.class)
                        .hasSingleBean(ReleaseInstallationMapper.class)
                        .hasSingleBean(ReleaseInstallationRepository.class)
                        .hasSingleBean(RouteStore.class));
    }

    @Test
    void mergedModuleDoesNotActivatePersistenceWithoutInfrastructure() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withConfiguration(AutoConfigurations.of(discoveredConfigurations()))
                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(MetadataChangeRecorder.class)
                        .doesNotHaveBean(MetadataRevisionReader.class)
                        .doesNotHaveBean(ReleaseInstallationRepository.class)
                        .doesNotHaveBean(RouteStore.class));
    }

    private static Class<?>[] discoveredConfigurations() {
        ClassLoader loader = MetadataModuleAutoConfigurationTest.class.getClassLoader();
        return ImportCandidates.load(AutoConfiguration.class, loader).getCandidates().stream()
                .filter(name -> name.startsWith("io.saasforge.metadatachange.")
                        || name.startsWith("io.saasforge.metadatarelease."))
                .map(name -> ClassUtils.resolveClassName(name, loader))
                .toArray(Class<?>[]::new);
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration(new Environment(
                "test", new JdbcTransactionFactory(), new DriverManagerDataSource()
        ));
        configuration.setMapUnderscoreToCamelCase(true);
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
