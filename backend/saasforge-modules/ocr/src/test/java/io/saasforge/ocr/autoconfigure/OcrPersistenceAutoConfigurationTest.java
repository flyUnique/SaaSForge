package io.saasforge.ocr.autoconfigure;

import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.ocr.adapter.persistence.mybatis.OcrRecognitionMapper;
import io.saasforge.ocr.adapter.retention.OcrAsyncJobRetentionGuard;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.ocr.port.OcrRecognitionRepository;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OcrPersistenceAutoConfigurationTest {

    @Test
    void assemblesWithoutCentralAuditWriter() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OcrPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, OcrPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(OcrRecognitionMapper.class, () -> mock(OcrRecognitionMapper.class))
                                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(OcrRecognitionRepository.class));
    }

    @Test
    void registersRecognitionRepositoryFromItsMapperScanner() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OcrPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, OcrPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(OcrRecognitionRepository.class, () -> mock(OcrRecognitionRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(MapperScannerConfigurer.class);
                });
    }

    @Test
    void registersRecognitionRepositoryWithCentralAuditWriter() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OcrPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, OcrPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))

                .withBean(OcrRecognitionMapper.class, () -> mock(OcrRecognitionMapper.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(OcrRecognitionRepository.class);
                    assertThat(context).doesNotHaveBean(RetentionCleanupContributor.class);
                    assertThat(context).hasSingleBean(OcrAsyncJobRetentionGuard.class);
                });
    }

    @Test
    void assemblesRecognitionRepositoryWithEventRuntimeAndCentralAuditWriter() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        EventRuntimeAutoConfiguration.class,
                        OcrPersistenceAutoConfiguration.class
                ))

                .withBean(SqlSessionFactory.class, OcrPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(OcrRecognitionMapper.class, () -> mock(OcrRecognitionMapper.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(EventPublisher.class);
                    assertThat(context).hasSingleBean(OcrRecognitionRepository.class);
                });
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
