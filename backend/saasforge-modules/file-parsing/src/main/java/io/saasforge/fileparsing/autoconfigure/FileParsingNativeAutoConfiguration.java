package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.capability.NativeFileParseInputAdapter;
import io.saasforge.fileparsing.adapter.capability.NativeDocumentPreparseProcessor;
import io.saasforge.fileparsing.adapter.capability.NativeDocumentExtractProcessor;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileParsingRuntimeAutoConfiguration.class, FileParsingPreprocessAutoConfiguration.class})
public class FileParsingNativeAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    NativeFileParseInputAdapter nativeFileParseInputAdapter() { return new NativeFileParseInputAdapter(); }
    @Bean @ConditionalOnBean(FileParseArtifactPort.class) @ConditionalOnMissingBean
    NativeDocumentPreparseProcessor nativeDocumentPreparseProcessor(FileParseArtifactPort artifacts) { return new NativeDocumentPreparseProcessor(artifacts); }
    @Bean @ConditionalOnBean(FileParseArtifactPort.class) @ConditionalOnMissingBean
    NativeDocumentExtractProcessor nativeDocumentExtractProcessor(FileParseArtifactPort artifacts) { return new NativeDocumentExtractProcessor(artifacts); }
}
