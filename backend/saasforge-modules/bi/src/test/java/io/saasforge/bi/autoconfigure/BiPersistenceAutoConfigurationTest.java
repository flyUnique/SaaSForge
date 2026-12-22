package io.saasforge.bi.autoconfigure;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartMapper;
import io.saasforge.bi.adapter.persistence.mybatis.chart.MybatisBiChartRepository;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.BiDashboardMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dashboard.MybatisBiDashboardRepository;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.BiDatasetVersionMapper;
import io.saasforge.bi.adapter.persistence.mybatis.dataset.MybatisBiDatasetRepository;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.BiSemanticMapper;
import io.saasforge.bi.adapter.persistence.mybatis.semantic.MybatisBiSemanticRepository;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class BiPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(BiPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, BiPersistenceAutoConfigurationTest::sqlSessionFactory)
            .withBean(ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());

    @Test
    void registersAllMappersAndExactlyOneConcreteRepositoryForEachPort() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(BiDatasetMapper.class);
            assertThat(context).hasSingleBean(BiDatasetVersionMapper.class);
            assertThat(context).hasSingleBean(BiSemanticMapper.class);
            assertThat(context).hasSingleBean(BiChartMapper.class);
            assertThat(context).hasSingleBean(BiDashboardMapper.class);
            assertThat(context.getBeansOfType(BaseMapper.class)).hasSize(15);

            assertThat(context).hasSingleBean(io.saasforge.bi.application.port.BiNativePublicationRepository.class);
            assertThat(context).hasSingleBean(io.saasforge.bi.adapter.persistence.mybatis.release.BiNativePublicationMapper.class);
            assertThat(context).hasSingleBean(BiDatasetRepository.class);
            assertThat(context.getBean(BiDatasetRepository.class))
                    .isExactlyInstanceOf(MybatisBiDatasetRepository.class);
            assertThat(context).hasSingleBean(BiSemanticRepository.class);
            assertThat(context.getBean(BiSemanticRepository.class))
                    .isExactlyInstanceOf(MybatisBiSemanticRepository.class);
            assertThat(context).hasSingleBean(BiChartRepository.class);
            assertThat(context.getBean(BiChartRepository.class))
                    .isExactlyInstanceOf(MybatisBiChartRepository.class);
            assertThat(context).hasSingleBean(BiDashboardRepository.class);
            assertThat(context.getBean(BiDashboardRepository.class))
                    .isExactlyInstanceOf(MybatisBiDashboardRepository.class);

            assertThat(context).doesNotHaveBean(BiDatasetQueryPort.class);
        });
    }

    @Test
    void missingMybatisBacksOffWithoutHalfAssembledRepositoriesOrContextFailure() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(BiPersistenceAutoConfiguration.class))
                .withBean(ObjectMapper.class, () -> new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(BiDatasetMapper.class);
                    assertThat(context).doesNotHaveBean(BiDatasetVersionMapper.class);
                    assertThat(context).doesNotHaveBean(BiSemanticMapper.class);
                    assertThat(context).doesNotHaveBean(BiChartMapper.class);
                    assertThat(context).doesNotHaveBean(BiDashboardMapper.class);
                    assertThat(context.getBeansOfType(BaseMapper.class)).isEmpty();
                    assertThat(context).doesNotHaveBean(BiDatasetRepository.class);
                    assertThat(context).doesNotHaveBean(BiSemanticRepository.class);
                    assertThat(context).doesNotHaveBean(BiChartRepository.class);
                    assertThat(context).doesNotHaveBean(BiDashboardRepository.class);
                });
    }

    @Test
    void autoConfigurationImportDiscoveryIncludesBiPersistence() {
        assertThat(ImportCandidates.load(
                org.springframework.boot.autoconfigure.AutoConfiguration.class,
                getClass().getClassLoader()))
                .contains(BiPersistenceAutoConfiguration.class.getName());
    }

    private static SqlSessionFactory sqlSessionFactory() {
        Configuration configuration = new Configuration();
        configuration.setEnvironment(new Environment(
                "test",
                new JdbcTransactionFactory(),
                new UnpooledDataSource(
                        "org.postgresql.Driver",
                        "jdbc:postgresql://localhost/not-used",
                        "test",
                        "test")
        ));
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
