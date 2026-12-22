package io.saasforge.metadatarelease.autoconfigure;

import io.saasforge.metadatarelease.adapter.publication.mybatis.MetadataPublicationHeadMapper;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MetadataPublicationPersistenceAutoConfigurationTest {
    @Test void installsRepositoryWithOwnMapperAndNoNativeModuleDependency() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataPublicationPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean("metadataPublicationHeadMapper", MetadataPublicationHeadMapper.class, () -> mock(MetadataPublicationHeadMapper.class))
                .run(c -> assertThat(c).hasNotFailed().hasSingleBean(MetadataPublicationHeadRepository.class));
    }
    @Test void missingPersistenceDoesNotInstallRepository() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataPublicationPersistenceAutoConfiguration.class))
                .run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(MetadataPublicationHeadRepository.class));
    }
}
