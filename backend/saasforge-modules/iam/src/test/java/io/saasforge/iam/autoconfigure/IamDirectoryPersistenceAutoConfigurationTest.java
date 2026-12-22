package io.saasforge.iam.autoconfigure;

import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.iam.adapter.persistence.mybatis.directory.IamExternalIdentityMapper;
import io.saasforge.iam.application.directory.DirectoryUserProvisioningService;
import io.saasforge.iam.port.IamUserRepository;
import io.saasforge.iam.port.directory.ExternalIdentityChangePublisher;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class IamDirectoryPersistenceAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(IamDirectoryPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
            .withBean(IamExternalIdentityMapper.class, () -> mock(IamExternalIdentityMapper.class))
            .withBean(io.saasforge.iam.adapter.persistence.mybatis.directory.DirectorySyncRunMapper.class,
                    () -> mock(io.saasforge.iam.adapter.persistence.mybatis.directory.DirectorySyncRunMapper.class))
            .withBean(io.saasforge.iam.adapter.persistence.mybatis.directory.DirectorySyncItemMapper.class,
                    () -> mock(io.saasforge.iam.adapter.persistence.mybatis.directory.DirectorySyncItemMapper.class))
            .withBean(io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper.class,
                    () -> mock(io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper.class))
            .withBean(IamUserRepository.class, () -> mock(IamUserRepository.class))
            .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void registersDirectoryMechanismsWithoutSourceConfiguration() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ExternalIdentityRepository.class);
            assertThat(context).hasSingleBean(ExternalIdentityChangePublisher.class);
            assertThat(context).hasSingleBean(DirectoryUserProvisioningService.class);
        });
    }

    @Test
    void usesCustomRepositoryAndPublisher() {
        var repository = mock(ExternalIdentityRepository.class);
        var publisher = mock(ExternalIdentityChangePublisher.class);
        runner.withBean(ExternalIdentityRepository.class, () -> repository)
                .withBean(ExternalIdentityChangePublisher.class, () -> publisher)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ExternalIdentityRepository.class)).isSameAs(repository);
                    assertThat(context.getBean(ExternalIdentityChangePublisher.class)).isSameAs(publisher);
                });
    }
}
