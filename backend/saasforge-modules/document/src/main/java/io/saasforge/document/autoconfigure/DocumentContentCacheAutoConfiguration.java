package io.saasforge.document.autoconfigure;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.document.adapter.persistence.mybatis.DocumentRevisionContent;
import io.saasforge.document.adapter.persistence.mybatis.DocumentRevisionReadRow;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = DocumentPersistenceAutoConfiguration.class)
public class DocumentContentCacheAutoConfiguration {
    @Bean
    NativeMetadataContentDefinition<DocumentRevisionReadRow> documentRevisionContentDefinition() { return DocumentRevisionContent.DEFINITION; }
}
