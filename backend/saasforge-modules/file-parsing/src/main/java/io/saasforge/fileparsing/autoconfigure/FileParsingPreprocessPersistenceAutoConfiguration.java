package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.FileParsePreprocessMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.apache.ibatis.session.SqlSessionFactory;
import tools.jackson.databind.ObjectMapper;
import java.util.function.Supplier;

@AutoConfiguration(after = {FileParsingPersistenceAutoConfiguration.class, FileParsingFoundationAutoConfiguration.class}, before = FileParsingRuntimeAutoConfiguration.class)
@ConditionalOnBean(SqlSessionFactory.class)
public class FileParsingPreprocessPersistenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean(FileParsePreprocessUnitRepository.class)
    FileParsePreprocessUnitRepository fileParsePreprocessUnitRepository(FileParsePreprocessMapper mapper, ObjectMapper json,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> ids) {
        return new MybatisFileParsePreprocessUnitRepository(mapper, json, ids);
    }
}
