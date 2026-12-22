package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.port.AiModelDeploymentRevisionPort;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.app.metadatarelease.adapter.AiPromptMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AiPromptPortableArtifactExporter;
import io.saasforge.app.metadatarelease.config.AiPromptContributorConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisInstallationMaterialRepository;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import java.time.Clock;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiPromptContributorProductionOrderingTest {
    @Test
    void contributorAssemblesAfterTheActualInstallationMaterialPersistence() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AiPromptContributorConfiguration.class,
                        MetadataReleasePersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, AiPromptContributorProductionOrderingTest::sqlSessionFactory)
                .withBean(AiPromptInstallationService.class, () -> mock(AiPromptInstallationService.class))
                .withBean(AiPromptPortableArtifactExporter.class, () -> mock(AiPromptPortableArtifactExporter.class))
                .withBean(AiModelProfileRegistry.class, () -> mock(AiModelProfileRegistry.class))
                .withBean(AiModelProfileCapabilityResolver.class, () -> mock(AiModelProfileCapabilityResolver.class))
                .withBean(AiModelDeploymentRevisionPort.class, () -> mock(AiModelDeploymentRevisionPort.class))
                .withBean(io.saasforge.ai.port.AiModelProfileCatalogRepository.class, () -> mock(io.saasforge.ai.port.AiModelProfileCatalogRepository.class))
                .withBean(IamPermissionBindingCatalog.class, () -> mock(IamPermissionBindingCatalog.class))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(IamAppRepository.class, () -> mock(IamAppRepository.class))
                .withBean(PortableArtifactJson.class, PortableArtifactJson::new)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(InstallationMaterialRepository.class);
                    assertThat(context.getBean(InstallationMaterialRepository.class))
                            .isInstanceOf(MybatisInstallationMaterialRepository.class);
                    assertThat(context).hasSingleBean(AiPromptMetadataContributor.class);
                    assertThat(context.getBean(MetadataContributor.class))
                            .isSameAs(context.getBean(MetadataApplicationContributor.class));
                });
    }

    private static SqlSessionFactory sqlSessionFactory() {
        var configuration = new Configuration(new Environment("native-material-assembly",
                new JdbcTransactionFactory(), new UnpooledDataSource()));
        configuration.setMapUnderscoreToCamelCase(true);
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
