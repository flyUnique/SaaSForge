package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeManifestResolver;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowManifestPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import java.time.Clock;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowDebugProofAutoConfiguration.class,FileParsingToolFlowNativeExecutionAutoConfiguration.class,
        FileParsingPersistenceAutoConfiguration.class,FileParsingFoundationAutoConfiguration.class})
@ConditionalOnBean({FileParseArtifactRepository.class,FileParseGroupRepository.class,FileParseDebugRepository.class,FileParseFlowPlanResolver.class,
        FileParseFlowProofRepository.class,DebugFlowRetainedFileProof.class})
public class FileParsingToolFlowManifestAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(FileParseFlowManifestPort.class)
    public FileParseFlowManifestPort fileParseFlowManifest(FileParseFlowPlanResolver plans,FileParseFlowProofRepository proofs,
            FileParseArtifactRepository artifacts,FileParseGroupRepository groups,FileParseDebugRepository debug,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> ids,Clock clock,DebugFlowRetainedFileProof retained) {
        return new FileParseFlowNativeManifestResolver(plans,proofs,artifacts,groups,debug,ids,clock,retained::verify);
    }
}
