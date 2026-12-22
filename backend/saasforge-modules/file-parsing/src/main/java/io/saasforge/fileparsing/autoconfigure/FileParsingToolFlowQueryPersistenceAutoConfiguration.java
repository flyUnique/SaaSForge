package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowReadRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = FileParsingToolFlowPersistenceAutoConfiguration.class)
@ConditionalOnBean(FileParseFlowPersistenceSupport.class)
public class FileParsingToolFlowQueryPersistenceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowReadRepository.class)
    public FileParseFlowReadRepository fileParseFlowReadRepository(FileParseFlowPersistenceSupport support) {
        return new MybatisFileParseFlowReadRepository(support);
    }
}
