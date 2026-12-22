package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseProfileContent;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseProfileVersionEntity;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = FileParsingPersistenceAutoConfiguration.class)
public class FileParsingContentCacheAutoConfiguration {
    @Bean
    NativeMetadataContentDefinition<FileParseProfileVersionEntity> fileParseProfileContentDefinition() { return FileParseProfileContent.DEFINITION; }
}
