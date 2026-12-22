package io.saasforge.app.sandbox.fileparsing;

import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.autoconfigure.FileParsingRemoteToolAutoConfiguration;
import io.saasforge.fileparsing.autoconfigure.FileParsingSchedulingAutoConfiguration;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.sandbox.autoconfigure.SandboxNativePersistenceAutoConfiguration;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Default read/proof mechanisms do not imply that any external Sandbox target is ready for publication. */
@AutoConfiguration(after = {SandboxNativePersistenceAutoConfiguration.class, FileParsingRemoteToolAutoConfiguration.class,
        FileParsingSchedulingAutoConfiguration.class})
public class FileParsingSandboxToolConfiguration {
    @Bean
    @ConditionalOnBean(SandboxNativeExecutionRepository.class)
    @ConditionalOnMissingBean(FileParsingSandboxToolSource.class)
    public FileParsingSandboxToolSource fileParsingSandboxToolSource(SandboxNativeExecutionRepository repository,
            FileParseToolEnvelopeCodec codec) {
        return new FileParsingSandboxToolSource(repository, codec);
    }

    @Bean
    @ConditionalOnBean({SandboxNativeExecutionRepository.class, FileParseResourceAdmission.class})
    @ConditionalOnMissingBean(FileParsingSandboxNativeInspection.class)
    public FileParsingSandboxNativeInspection fileParsingSandboxNativeInspection(SandboxNativeExecutionRepository repository,
            FileParseToolEnvelopeCodec codec, FileParseResourceAdmission resources) {
        return new FileParsingSandboxNativeInspection(repository, codec, resources);
    }
}
