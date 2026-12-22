package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicExtractionTool;
import io.saasforge.fileparsing.port.toolflow.FileParseExtractionToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import java.util.Set;

abstract class AtomicExtractionTool implements FileParseAtomicExtractionTool {
    private final Kind kind;
    private final FileParseToolDescriptor descriptor;
    AtomicExtractionTool(String code,Kind kind,Set<FileParseContentFailureReason> failures,Set<FileParseArtifactRole> roles) {
        this.kind=kind;
        var grant=kind==Kind.NATIVE?FileParseToolDescriptor.PortGrant.PREPROCESS:kind==Kind.MULTIMODAL?FileParseToolDescriptor.PortGrant.AI:FileParseToolDescriptor.PortGrant.OCR;
        descriptor=new FileParseToolDescriptor(code,"1",io.saasforge.fileparsing.adapter.toolflow.FileParseBuiltinToolDigests.bind(io.saasforge.common.crypto.Sha256Digests.framed(FileParseImplementationDigests.of(getClass(),AtomicExtractionTool.class,FileParseExtractionToolSchemas.class,
                io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.class,FileParseExtractionToolPort.class,
                FileParseExtractionInvocation.class,FileParseExtractionArtifacts.class,FileParseAtomicPageProjection.class,NativeOcrCall.class,NativeAiCall.class,
                io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowExtractionInvocation.class,io.saasforge.fileparsing.adapter.toolflow.debug.DebugPageProjection.class,
                io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowDerivedSources.class,
                io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowExtractionBindings.class,
                io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.class,
                io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileReuse.class,
                io.saasforge.ocr.application.NativeOcrRecognitionService.class,io.saasforge.ocr.adapter.persistence.mybatis.JdbcOcrNativeRecognitionRepository.class,
                io.saasforge.ai.application.NativeAiModelTurnService.class,io.saasforge.ai.adapter.persistence.mybatis.JdbcAiNativeModelRepository.class,
                io.saasforge.fileparsing.adapter.toolflow.preprocess.NativePreprocessCall.class,
                io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowNativeReuseVerifier.class,
                io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDerivedSourceProof.class,
                io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParseFlowPreprocessRepository.class,
                io.saasforge.fileparsing.application.preprocess.FileParsePreprocessPublication.class,
                io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter.class,
                io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService.class,
                io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class,
                io.saasforge.ocr.application.SynchronousOcrRecognitionService.class,
                io.saasforge.ocr.port.OcrNativeRecognitionRepository.class,io.saasforge.ocr.domain.OcrNativeRecognitionCall.class,
                io.saasforge.ai.port.AiNativeModelRepository.class,io.saasforge.ai.core.AiNativeModelCall.class),FileParseAtomicPageProjection.implementationDigest())),
                Set.of(FileParseStageCode.EXTRACT),Set.of(FileParseExecutionTarget.IN_PROCESS),(kind==Kind.NATIVE?FileParseExtractionToolSchemas.input():FileParseExtractionToolSchemas.nativeInput()),
                FileParseExtractionToolSchemas.parameters(kind!=Kind.NATIVE,kind==Kind.LAYOUT),FileParseExtractionToolSchemas.result(),
                kind==Kind.NATIVE?FileParseToolDescriptor.EffectClass.LOCAL_ARTIFACT:FileParseToolDescriptor.EffectClass.EXTERNAL_CALL,
                FileParseToolDescriptor.ResourceLimits.defaults(),failures,FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY,
                Set.of(FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.Mode.RULE_REPLAY),roles,"native-extraction-page/v1",
                new FileParseToolDescriptor.RetryContract(Set.of(FileParseToolResult.FailureKind.TEMPORARY),3,true,true),
                grants(grant));
    }
    private static Set<FileParseToolDescriptor.PortGrant> grants(FileParseToolDescriptor.PortGrant grant) {
        var grants=java.util.EnumSet.of(FileParseToolDescriptor.PortGrant.PREPROCESS,FileParseToolDescriptor.PortGrant.ARTIFACT_READ,FileParseToolDescriptor.PortGrant.ARTIFACT_WRITE);grants.add(grant);return Set.copyOf(grants);
    }
    @Override public final Kind extractionKind() {return kind;}
    @Override public final FileParseToolDescriptor descriptor() {return descriptor;}
    @Override public final FileParseToolResult execute(FileParseToolInput input,FileParseToolExecutionContext context) {
        if(!(context instanceof FileParseToolExecutionContext.Native nativeContext))throw new IllegalArgumentException("atomic extraction requires its bound native capability");
        return nativeContext.requirePort(FileParseExtractionToolPort.class).execute(input);
    }
}
