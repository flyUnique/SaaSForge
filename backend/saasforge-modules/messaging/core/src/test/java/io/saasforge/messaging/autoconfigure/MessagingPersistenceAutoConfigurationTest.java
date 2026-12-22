package io.saasforge.messaging.autoconfigure;

import io.saasforge.messaging.adapter.persistence.mybatis.consume.MessageConsumeLogMapper;
import io.saasforge.messaging.adapter.persistence.mybatis.outbox.MessageOutboxMapper;
import io.saasforge.messaging.port.MessageConsumeLogRepository;
import io.saasforge.messaging.port.MessageOutboxRepository;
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
import static org.mockito.Mockito.mock;

class MessagingPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MessagingPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
            .withBean(MessageOutboxMapper.class, () -> mock(MessageOutboxMapper.class))
            .withBean(MessageConsumeLogMapper.class, () -> mock(MessageConsumeLogMapper.class));

    @Test
    void registersMessagingRepositoriesWhenMappersExist() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(MessageOutboxRepository.class);
            assertThat(context).hasSingleBean(MessageConsumeLogRepository.class);
            assertThat(context).hasSingleBean(Clock.class);
        });
    }

    @Test
    void scansConsumeMapperWhenOnlyOutboxMapperIsCustomized() {
        MessageOutboxMapper customOutboxMapper = mock(MessageOutboxMapper.class);

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(MessagingPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, MessagingPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(MessageOutboxMapper.class, () -> customOutboxMapper)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(MessageOutboxMapper.class);
                    assertThat(context).hasSingleBean(MessageConsumeLogMapper.class);
                    assertThat(context).hasSingleBean(MessageOutboxRepository.class);
                    assertThat(context).hasSingleBean(MessageConsumeLogRepository.class);
                });
    }

    @Test
    void backsOffWhenOutboxRepositoryAlreadyExists() {
        MessageOutboxRepository customRepository = mock(MessageOutboxRepository.class);

        contextRunner
                .withBean(MessageOutboxRepository.class, () -> customRepository)
                .run(context -> assertThat(context).getBean(MessageOutboxRepository.class).isSameAs(customRepository));
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment(
                "test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource("org.postgresql.Driver", "jdbc:postgresql://localhost/not-used", "test", "test")
        ));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
