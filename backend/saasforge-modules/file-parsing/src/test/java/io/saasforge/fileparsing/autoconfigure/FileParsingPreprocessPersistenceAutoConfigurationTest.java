package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.FileParsePreprocessMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingPreprocessPersistenceAutoConfigurationTest {
    @Test void assemblesPersistentUnitsWithSharedMapperJsonAndIds() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingFoundationAutoConfiguration.class,
                FileParsingPreprocessPersistenceAutoConfiguration.class))
                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean(FileParsePreprocessMapper.class, () -> mock(FileParsePreprocessMapper.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParsePreprocessUnitRepository.class);
                    assertThat(context.getBean(FileParsePreprocessUnitRepository.class)).isInstanceOf(MybatisFileParsePreprocessUnitRepository.class);
                });
    }
}
