package io.saasforge.fileparsing.core.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.support.FileParseToolFlowFixtures;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseToolRegistryTest {
    @Test void retryAndPortGrantsArePartOfTheFrozenDescriptorIdentity() {
        var original=FileParseToolFlowFixtures.tool("test.echo","1").descriptor();
        var changed=new FileParseToolDescriptor(original.code(),original.version(),original.implementationDigest(),original.allowedStages(),original.supportedTargets(),
                original.inputSchema(),original.parameterSchema(),original.outputSchema(),original.effectClass(),original.resourceLimits(),original.supportedContentFailures(),
                original.replayContract(),original.debugSupport(),original.outputRoles(),original.provenanceContract(),
                new FileParseToolDescriptor.RetryContract(java.util.Set.of(),1,false,false),java.util.Set.of());
        assertThat(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler.descriptorDigest(changed))
                .isNotEqualTo(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler.descriptorDigest(original));
        assertThatThrownBy(() -> new FileParseToolDescriptor.RetryContract(java.util.Set.of(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.UNKNOWN),3,true,true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseToolDescriptor(original.code(),original.version(),original.implementationDigest(),original.allowedStages(),original.supportedTargets(),
                original.inputSchema(),original.parameterSchema(),original.outputSchema(),original.effectClass(),original.resourceLimits(),original.supportedContentFailures(),
                original.replayContract(),original.debugSupport(),original.outputRoles(),original.provenanceContract(),original.retryContract(),java.util.Set.of(FileParseToolDescriptor.PortGrant.ARTIFACT_WRITE)))
                .isInstanceOf(IllegalArgumentException.class);
        var nativeTool=FileParseToolFlowFixtures.descriptor("test.native","1",FileParseToolDescriptor.EffectClass.EXTERNAL_CALL,
                FileParseStageCode.EXTRACT,FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY);
        var ocr=new FileParseToolDescriptor(nativeTool.code(),nativeTool.version(),nativeTool.implementationDigest(),nativeTool.allowedStages(),nativeTool.supportedTargets(),
                nativeTool.inputSchema(),nativeTool.parameterSchema(),nativeTool.outputSchema(),nativeTool.effectClass(),nativeTool.resourceLimits(),nativeTool.supportedContentFailures(),
                nativeTool.replayContract(),nativeTool.debugSupport(),nativeTool.outputRoles(),nativeTool.provenanceContract(),nativeTool.retryContract(),java.util.Set.of(FileParseToolDescriptor.PortGrant.OCR));
        assertThat(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler.descriptorDigest(ocr))
                .isNotEqualTo(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler.descriptorDigest(nativeTool));
    }
    @Test void exactVersionsAreRequiredAndDuplicateRegistrationsFail() {
        var first = FileParseToolFlowFixtures.tool("test.echo", "1");
        var second = FileParseToolFlowFixtures.tool("test.echo", "2");
        var registry = new FileParseToolRegistry(List.of(first, second));
        assertThat(registry.require("test.echo", "1")).isSameAs(first);
        assertThatThrownBy(() -> registry.require("test.echo", "latest")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseToolRegistry(List.of(first, first))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void inputsFreezeNestedDataAndReturnIndependentJsonViews() {
        var rows = new ArrayList<Object>(List.of("original"));
        var inputs = new LinkedHashMap<String, Object>(); inputs.put("rows", rows);
        var input = new FileParseToolInput(inputs, Map.of(), List.of());
        rows.add("changed"); inputs.put("extra", true);
        assertThat(input.values()).isEqualTo(Map.of("rows", List.of("original")));
        assertThatThrownBy(() -> input.values().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void pureToolsCannotAcquireNativePortsAndNativeAccessAlwaysChecksTheFence() {
        var pure = new FileParseToolExecutionContext.Pure();
        assertThat(pure).isNotInstanceOf(FileParseToolExecutionContext.Native.class);
        var nativeContext = new FileParseToolExecutionContext.Native(Map.of(Runnable.class, (Runnable) () -> {}),
                () -> { throw new IllegalStateException("cancelled"); });
        assertThatThrownBy(() -> nativeContext.requirePort(Runnable.class)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new FileParseFlowScope(1L, 0L)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void nativeEffectsCannotClaimPureReplayOrRunInPureTransformationStages() {
        var descriptor = FileParseToolFlowFixtures.tool("test.echo", "1").descriptor();
        assertThatThrownBy(() -> FileParseToolFlowFixtures.descriptor("test.remote", "1",
                FileParseToolDescriptor.EffectClass.EXTERNAL_CALL, FileParseStageCode.EXTRACT,
                FileParseToolDescriptor.ReplayContract.PURE_RECOMPUTE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(descriptor.allowedStages()).contains(FileParseStageCode.EXTRACT);
        ((tools.jackson.databind.node.ObjectNode) descriptor.inputSchema()).put("type", "array");
        assertThat(descriptor.inputSchema().path("type").textValue()).isEqualTo("object");
        assertThatThrownBy(() -> FileParseToolFlowFixtures.descriptor("test.remote", "1",
                FileParseToolDescriptor.EffectClass.EXTERNAL_CALL, FileParseStageCode.CLEAN,
                FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY)).isInstanceOf(IllegalArgumentException.class);
    }
}
