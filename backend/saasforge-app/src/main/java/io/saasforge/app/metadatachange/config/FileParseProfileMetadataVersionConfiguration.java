package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.fileparse.FileParseProfileMetadataVersionProvider;
import io.saasforge.fileparsing.autoconfigure.FileParsingPersistenceAutoConfiguration;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileParsingPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({FileParseProfileRepository.class, MetadataRevisionRepository.class})
public class FileParseProfileMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseProfileMetadataVersionProvider.class)
    FileParseProfileMetadataVersionProvider fileParseProfileMetadataVersionProvider(FileParseProfileRepository p0, MetadataSnapshotCodec codec) {
        return new FileParseProfileMetadataVersionProvider(p0, codec);
    }
}
