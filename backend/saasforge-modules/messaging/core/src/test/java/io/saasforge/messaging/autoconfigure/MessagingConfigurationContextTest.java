package io.saasforge.messaging.autoconfigure;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import io.saasforge.messaging.adapter.persistence.mybatis.config.MessagingConnectionMapper;
import io.saasforge.messaging.adapter.runtime.MessagingClientRegistry;
import io.saasforge.scheduledtask.adapter.scheduler.spring.SpringNodeFixedDelayTask;
import io.saasforge.messaging.core.MessagingProbeRegistry;
import io.saasforge.messaging.core.config.service.MessagingConnectionService;
import io.saasforge.messaging.core.config.service.MessagingBindingService;
import io.saasforge.messaging.core.config.service.MessagingSubscriptionService;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.messaging.port.config.MessagingConfigurationActionWriter;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.TaskScheduler;
import java.time.Duration;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MessagingConfigurationContextTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withPropertyValues(
                    "saasforge.messaging.credentials.active-key-version=retired",
                    "saasforge.messaging.credentials.keys.retired=invalid-retired-configuration"
            )
            .withConfiguration(AutoConfigurations.of(MessagingConfigurationPersistenceAutoConfiguration.class,
                    MessagingConfigurationAutoConfiguration.class, MessagingClientMaintenanceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, MessagingConfigurationContextTest::factory);

    @Test
    void managementAndAllMappersAreAvailableWithoutBrokerCredentialsOrRuntimeSwitches() {
        runner.withPropertyValues("saasforge.messaging.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(MessagingConnectionService.class);
            assertThat(context).hasSingleBean(MessagingBindingService.class);
            assertThat(context).hasSingleBean(MessagingSubscriptionService.class);
            assertThat(context).hasSingleBean(MessagingConnectionMapper.class);
            assertThat(context).hasSingleBean(io.saasforge.messaging.port.config.MessagingBindingUseCatalog.class);
            assertThat(context).doesNotHaveBean("messagingCredentialCipher");
            assertThat(context).hasSingleBean(io.saasforge.messaging.core.MessagingTargetResolver.class);
            assertThat(context).doesNotHaveBean(MessagingProbeRegistry.class);
        });
    }

    @Test void scheduledProbeMaintenanceIsAvailableWithoutAProducerRegistry() {
        var scheduler = mock(TaskScheduler.class);
        org.mockito.Mockito.doReturn(mock(ScheduledFuture.class)).when(scheduler)
                .scheduleWithFixedDelay(org.mockito.ArgumentMatchers.any(Runnable.class), org.mockito.ArgumentMatchers.any(Duration.class));
        runner.withBean(TaskScheduler.class, () -> scheduler).withPropertyValues("saasforge.messaging.enabled=false").run(context -> {
            assertThat(context).hasSingleBean(MessagingProbeRegistry.class).hasSingleBean(SpringNodeFixedDelayTask.class);
            assertThat(context).doesNotHaveBean(MessagingClientRegistry.class);
            org.mockito.Mockito.verify(scheduler).scheduleWithFixedDelay(org.mockito.ArgumentMatchers.any(Runnable.class),
                    org.mockito.ArgumentMatchers.eq(Duration.ofSeconds(2)));
        });
    }

    @Test
    void aCustomRepositoryIsPreservedWithoutSuppressingOtherAggregateMappers() {
        var custom = mock(MessagingConnectionRepository.class);
        runner.withBean(MessagingConnectionRepository.class,() -> custom).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(MessagingConnectionRepository.class)).isSameAs(custom);
            assertThat(context).hasSingleBean(MessagingBindingRepository.class).hasSingleBean(MessagingSubscriptionRepository.class);
        });
    }

    @Test
    void missingCorePersistenceCannotSilentlyCreatePartialManagementServices() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MessagingConfigurationAutoConfiguration.class))
                .withBean(SqlSessionFactory.class,MessagingConfigurationContextTest::factory)
                .withBean(MessagingConfigurationActionWriter.class,() -> mock(MessagingConfigurationActionWriter.class))
                .run(context -> assertThat(context).hasFailed());
    }

    private static SqlSessionFactory factory() {
        var configuration = new MybatisConfiguration();
        configuration.setEnvironment(new Environment("test",new JdbcTransactionFactory(),
                new UnpooledDataSource("org.postgresql.Driver","jdbc:postgresql://localhost/not-used","test","test")));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
