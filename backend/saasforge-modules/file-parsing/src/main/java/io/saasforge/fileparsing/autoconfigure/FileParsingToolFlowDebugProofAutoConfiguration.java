package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowNativeExecutionAutoConfiguration.class,FileParsingDebugPersistenceAutoConfiguration.class,
        FileParsingToolFlowNativeInspectionAutoConfiguration.class})
@ConditionalOnBean({FileParseDebugRepository.class,FileParseDebugStagingRepository.class,FileParseFlowProofRepository.class,FileParseFlowNativeInspectionRegistry.class})
public class FileParsingToolFlowDebugProofAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(DebugNativeRawSources.class)
    public DebugNativeRawSources debugNativeRawSources(ObjectProvider<OcrNativeRecognitionRepository> ocr,ObjectProvider<AiNativeModelRepository> ai) {
        return new DebugNativeRawSources(Optional.ofNullable(ocr.getIfAvailable()),Optional.ofNullable(ai.getIfAvailable()));
    }
    @Bean
    @ConditionalOnMissingBean(DebugFlowRetainedFileProof.class)
    public DebugFlowRetainedFileProof debugFlowRetainedFileProof(FileParseDebugRepository debug,FileParseDebugStagingRepository staging,
            FileParseFlowProofRepository proofs,FileParseFlowNativeInspectionRegistry inspection,DebugNativeRawSources raw) {
        return new DebugFlowRetainedFileProof(debug,staging,proofs,inspection,raw);
    }
}
