package io.saasforge.esign.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignCallbackRecordMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignFlowMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignProviderSealBindingMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignProviderSubjectBindingMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignSignFieldMapper;
import io.saasforge.esign.adapter.persistence.mybatis.EsignSignerMapper;
import io.saasforge.esign.port.EsignCallbackRecordRepository;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderSealBindingRepository;
import io.saasforge.esign.port.EsignProviderSubjectBindingRepository;
import io.saasforge.esign.port.EsignSignFieldRepository;
import io.saasforge.esign.port.EsignSignerRepository;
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

class EsignPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EsignPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, EsignPersistenceAutoConfigurationTest::sqlSessionFactory)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void scansEsignMappersAndRegistersRepositories() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(EsignFlowMapper.class);
            assertThat(context).hasSingleBean(EsignFlowRepository.class);
            assertThat(context).hasSingleBean(EsignCallbackRecordMapper.class);
            assertThat(context).hasSingleBean(EsignCallbackRecordRepository.class);
            assertThat(context).hasSingleBean(EsignSignerMapper.class);
            assertThat(context).hasSingleBean(EsignSignerRepository.class);
            assertThat(context).hasSingleBean(EsignSignFieldMapper.class);
            assertThat(context).hasSingleBean(EsignSignFieldRepository.class);
            assertThat(context).hasSingleBean(EsignProviderSubjectBindingMapper.class);
            assertThat(context).hasSingleBean(EsignProviderSubjectBindingRepository.class);
            assertThat(context).hasSingleBean(EsignProviderSealBindingMapper.class);
            assertThat(context).hasSingleBean(EsignProviderSealBindingRepository.class);
        });
    }

    @Test
    void doesNotRegisterRepositoriesWithoutSqlSessionFactory() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(EsignPersistenceAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(EsignFlowRepository.class);
                    assertThat(context).doesNotHaveBean(EsignCallbackRecordRepository.class);
                    assertThat(context).doesNotHaveBean(EsignSignerRepository.class);
                    assertThat(context).doesNotHaveBean(EsignSignFieldRepository.class);
                    assertThat(context).doesNotHaveBean(EsignProviderSubjectBindingRepository.class);
                    assertThat(context).doesNotHaveBean(EsignProviderSealBindingRepository.class);
                });
    }

    @Test
    void scansMissingCallbackMapperWhenFlowMapperIsOverridden() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(EsignPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, EsignPersistenceAutoConfigurationTest::sqlSessionFactory)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(EsignFlowMapper.class, () -> mock(EsignFlowMapper.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(EsignFlowMapper.class);
                    assertThat(context).hasSingleBean(EsignCallbackRecordMapper.class);
                    assertThat(context).hasSingleBean(EsignFlowRepository.class);
                    assertThat(context).hasSingleBean(EsignCallbackRecordRepository.class);
                    assertThat(context).hasSingleBean(EsignSignerMapper.class);
                    assertThat(context).hasSingleBean(EsignSignerRepository.class);
                    assertThat(context).hasSingleBean(EsignSignFieldMapper.class);
                    assertThat(context).hasSingleBean(EsignSignFieldRepository.class);
                    assertThat(context).hasSingleBean(EsignProviderSubjectBindingMapper.class);
                    assertThat(context).hasSingleBean(EsignProviderSubjectBindingRepository.class);
                    assertThat(context).hasSingleBean(EsignProviderSealBindingMapper.class);
                    assertThat(context).hasSingleBean(EsignProviderSealBindingRepository.class);
                });
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration(new Environment(
                "test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource()
        ));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
