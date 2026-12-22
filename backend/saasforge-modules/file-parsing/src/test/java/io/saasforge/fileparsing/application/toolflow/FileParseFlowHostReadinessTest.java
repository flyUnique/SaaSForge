package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowHostReadiness;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseStageContractRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParseStageContract;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseFlowHostReadinessTest {
    @Test void aPublishedExtractorRequiresItsActualUnitOwnershipAndEveryActualToolFactory() {
        var tool=FileParseToolFlowTestRuntime.tool("inspect",FileParseToolFlowTestRuntime.EMPTY,FileParseToolFlowTestRuntime.NUMERIC_OUTPUT);
        var schemas=new FileParseFlowStageSchemas();var contract=mock(FileParseStageContract.class);when(contract.stageCode()).thenReturn(FileParseStageCode.EXTRACT);
        var invocations=mock(FileParseFlowToolInvocationPort.class);var metadata=mock(FileParseFlowProofMetadataPort.class);
        var readiness=new FileParseFlowHostReadiness(new FileParseStageContractRegistry(List.of(contract)),schemas,new FileParseToolRegistry(List.of(tool)),
                invocations,metadata,mock(FileParseFlowProofVerifier.class),stage->true);
        var plan=mock(FileParseFlowPlan.class);when(plan.stageCode()).thenReturn(FileParseStageCode.EXTRACT);when(plan.inputSchema()).thenReturn(schemas.require(FileParseStageCode.EXTRACT).input());
        var descriptor=tool.descriptor();when(plan.tools()).thenReturn(List.of(new FileParseFlowPlan.ToolDependency(descriptor.code(),descriptor.version(),descriptor.implementationDigest(),io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler.descriptorDigest(descriptor))));
        var coordinate=new ToolRef(descriptor.code(),descriptor.version());
        assertThatThrownBy(()->readiness.requireReady(FileParseStageCode.EXTRACT,FileParseExecutionTarget.IN_PROCESS,plan)).hasMessage("FLOW_HOST_NOT_READY");
        when(metadata.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT)).thenReturn(true);
        assertThatThrownBy(()->readiness.requireReady(FileParseStageCode.EXTRACT,FileParseExecutionTarget.IN_PROCESS,plan)).hasMessage("FLOW_HOST_NOT_READY");
        when(invocations.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,coordinate)).thenReturn(true);
        assertThatCode(()->readiness.requireReady(FileParseStageCode.EXTRACT,FileParseExecutionTarget.IN_PROCESS,plan)).doesNotThrowAnyException();
        assertThatThrownBy(()->readiness.requireReady(FileParseStageCode.EXTRACT,FileParseExecutionTarget.SANDBOX,plan)).hasMessage("FLOW_HOST_NOT_READY");
    }
}
