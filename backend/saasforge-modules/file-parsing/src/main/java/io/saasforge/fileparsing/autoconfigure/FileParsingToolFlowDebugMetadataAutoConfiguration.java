package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowProofMetadata;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileReuse;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeFileCall;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={FileParsingToolFlowDebugAdaptersAutoConfiguration.class,FileParsingToolFlowImplementationAutoConfiguration.class},
        before=FileParsingToolFlowProofAutoConfiguration.class)
@ConditionalOnBean(value={DebugFlowOwnerAdapter.class,DebugFlowSourceAccess.class,FileParseDebugRepository.class,DebugFlowRetainedFileProof.class,
        DebugFlowRetainedFileReuse.class,FileParseFlowNativeInspectionRegistry.class,FileParseFlowTargetBindingPort.class,FileParseToolRegistry.class},name="fileParseFlowRuntimeImplementation")
public class FileParsingToolFlowDebugMetadataAutoConfiguration {
    @Bean("fileParseDebugProofMetadata") @ConditionalOnMissingBean(name="fileParseDebugProofMetadata")
    public FileParseFlowProofMetadataPort.Registration fileParseDebugProofMetadata(DebugFlowOwnerAdapter owners,ObjectProvider<DebugFlowSourceAccess> access,FileParseDebugRepository repository,
            DebugFlowRetainedFileProof retained,ObjectProvider<DebugFlowRetainedFileReuse> reuse,FileParseFlowNativeInspectionRegistry inspection,FileParseFlowTargetBindingPort targets,FileParseToolRegistry tools,
            ObjectProvider<OcrNativeRecognitionRepository> ocr,ObjectProvider<AiNativeModelRepository> ai,
            @Qualifier("fileParseFlowRuntimeImplementation") ExpressionImplementationManifest implementation) {
        var source=new DebugFlowProofMetadata(owners,access::getObject,repository,retained,reuse::getObject,inspection,targets,tools,Optional.ofNullable(ocr.getIfAvailable()),Optional.ofNullable(ai.getIfAvailable()),DebugNativeFileCall.bindingDigest(implementation));
        return new FileParseFlowProofMetadataPort.Registration(Set.of(FileParseFlowOwner.Kind.DEBUG_CASE),source);
    }
}
