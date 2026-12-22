package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseProfileMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseProfileVersionMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseProfileInstallationRepository;
import io.saasforge.fileparsing.port.FileParseProfileInstallationRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = FileParsingPersistenceAutoConfiguration.class)
@ConditionalOnBean({FileParsingEntityConverter.class, FileParseProfileRepository.class})
public class FileParsingInstallationPersistenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    FileParseProfileInstallationRepository fileParseProfileInstallationRepository(FileParseProfileMapper profiles,
            FileParseProfileVersionMapper versions, FileParsingEntityConverter converter, FileParseProfileRepository nativeRepository) {
        return new MybatisFileParseProfileInstallationRepository(profiles, versions, converter, nativeRepository);
    }
}
