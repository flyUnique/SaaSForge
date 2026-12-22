package io.saasforge.metadatachange.autoconfigure;

import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataResourceHeadMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataRevisionMapper;
import io.saasforge.metadatachange.port.MetadataChangeRecorder;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetadataChangeAutoConfigurationTest {
    @Test void persistenceThenRuntimeRegistersWithoutSelfConditionCycle() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(MetadataChangePersistenceAutoConfiguration.class, MetadataChangeRuntimeAutoConfiguration.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean("metadataResourceHeadMapper", MetadataResourceHeadMapper.class, () -> mock(MetadataResourceHeadMapper.class))
                .withBean("metadataRevisionMapper", MetadataRevisionMapper.class, () -> mock(MetadataRevisionMapper.class))
                .run(c -> {
                    assertThat(c).hasNotFailed().hasSingleBean(MetadataRevisionRepository.class)
                            .hasSingleBean(MetadataChangeRecorder.class).hasSingleBean(MetadataRevisionReader.class);
                });
    }
    @Test void nativeProviderIsIncludedInUniqueSourceRegistry() {
        var provider = mock(MetadataVersionProvider.class);
        when(provider.resourceType()).thenReturn("NATIVE");
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(MetadataChangeRuntimeAutoConfiguration.class))
                .withBean(MetadataRevisionRepository.class, () -> mock(MetadataRevisionRepository.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(MetadataVersionProvider.class, () -> provider)
                .run(c -> {
                    assertThat(c).hasNotFailed().hasSingleBean(MetadataRevisionReader.class);
                    assertThat(c.getBean(MetadataResourceRegistry.class).nativeProvider("NATIVE")).contains(provider);
                });
    }
    @Test void missingPersistenceDoesNotInstallUnprotectedRecorder() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MetadataChangePersistenceAutoConfiguration.class, MetadataChangeRuntimeAutoConfiguration.class))
                .run(c -> assertThat(c).hasNotFailed().doesNotHaveBean(MetadataChangeRecorder.class));
    }
}
