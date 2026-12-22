package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.toolflow.FileParseAtomicPreprocessTool;
import io.saasforge.fileparsing.port.toolflow.FileParsePreprocessToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import tools.jackson.databind.JsonNode;
import java.util.Objects;
import java.util.Set;

/** One pre-authorized native operation; source validation, resources and publication belong to its bound port. */
abstract class NativePreprocessTool implements FileParseAtomicPreprocessTool {
    private final FileParsePreprocessIdentity operation;
    private final FileParseArtifactRole outputRole;
    private final FileParseToolDescriptor descriptor;
    NativePreprocessTool(String code,FileParsePreprocessIdentity operation,FileParseArtifactRole outputRole,
            Set<FileParseStageCode> stages,JsonNode inputs,JsonNode parameters,JsonNode output) {
        this.operation=Objects.requireNonNull(operation);this.outputRole=Objects.requireNonNull(outputRole);
        new FileParseFlowPortSchema(inputs);new FileParseFlowPortSchema(parameters);new FileParseFlowPortSchema(output);
        var implementation=Sha256Digests.framed(FileParseImplementationDigests.of(getClass(),NativePreprocessTool.class,
                FileParsePreprocessToolSchemas.class,io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.class,
                FileParsePreprocessToolPort.class,NativePreprocessCall.class,FileParsePreprocessInvocation.class,
                io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter.class,
                io.saasforge.fileparsing.application.preprocess.FileParsePreprocessPublication.class,
                io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService.class,
                io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class,
                io.saasforge.fileparsing.adapter.persistence.mybatis.preprocess.MybatisFileParseFlowPreprocessRepository.class,
                io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowNativeReuseVerifier.class),operation.code(),operation.version(),operation.digest());
        descriptor=new FileParseToolDescriptor(code,"1",io.saasforge.fileparsing.adapter.toolflow.FileParseBuiltinToolDigests.bind(implementation),stages,Set.of(FileParseExecutionTarget.IN_PROCESS),inputs,parameters,output,
                FileParseToolDescriptor.EffectClass.LOCAL_ARTIFACT,FileParseToolDescriptor.ResourceLimits.defaults(),Set.of(),
                FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY,Set.of(FileParseDebugRecords.Mode.PARSE_COMPARE),Set.of(outputRole),
                "native-preprocess-artifact/v1",new FileParseToolDescriptor.RetryContract(Set.of(FileParseToolResult.FailureKind.TEMPORARY),3,true,true),
                Set.of(FileParseToolDescriptor.PortGrant.PREPROCESS,FileParseToolDescriptor.PortGrant.ARTIFACT_READ,FileParseToolDescriptor.PortGrant.ARTIFACT_WRITE));
    }
    @Override public final FileParsePreprocessIdentity operation() {return operation;}
    @Override public final FileParseArtifactRole outputRole() {return outputRole;}
    @Override public final FileParseToolDescriptor descriptor() {return descriptor;}
    @Override public final FileParseToolResult execute(FileParseToolInput input,FileParseToolExecutionContext context) {
        if(!(context instanceof FileParseToolExecutionContext.Native nativeContext))throw new IllegalArgumentException("preprocessing requires its bound native port");
        return nativeContext.requirePort(FileParsePreprocessToolPort.class).execute(input);
    }
}
