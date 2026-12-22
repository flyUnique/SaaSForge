package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.toolflow.proof.PreparedNativeArtifact;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import org.junit.jupiter.api.Test;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;

class FileParsePreprocessToolTest {
    private static final String HASH="a".repeat(64);
    private static PreparedNativeArtifact prepared(Long attempt,String checksum,FileParseAffineGeometry geometry) {
        var source=new FlowNodeRef(new FileParseFlowRunRef(new FileParseFlowScope(7L,10L),11L),12L);
        var nativeRef=new FileParseFlowRuntimeRecords.NativeReference("PREPROCESS_UNIT",21L,FileParseFlowRuntimeRecords.NativeUse.DISPATCH,"preprocess:1",HASH);
        return new PreparedNativeArtifact(source,attempt,nativeRef,HASH,31L,HASH,FileParseArtifactRole.PREPROCESS_PAGE,
                "stored-page","page.png","image/png",123,checksum,0,0,geometry,Map.of());
    }
    @Test void aStoredTransformedImageRequiresItsActualGeometryBeforePublication() {
        assertThatThrownBy(() -> prepared(13L,HASH,null)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void storedOutputNeverAcceptsAnUnboundAttemptOrAnUncheckedDigest() {
        var geometry=new FileParseAffineGeometry(100,100,50,50,2,0,0,2,0,0);
        assertThatThrownBy(() -> prepared(null,HASH,geometry)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> prepared(13L,"unchecked",geometry)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void theCatalogExposesSixExactAtomicToolsWithNoImplicitNativePorts() {
        var tools=io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessTools.defaults();
        assertThat(tools).extracting(tool -> tool.getClass().getSimpleName()).containsExactly(
                "PdfInspectTool","PdfNativeTextTool","PdfRenderTool","ImageNormalizeTool","RegionCropTool","ZipMemberTool");
        var input=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of(),Map.of(),java.util.List.of());
        for(var tool:tools) {
            assertThat(tool.descriptor().effectClass()).isEqualTo(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.LOCAL_ARTIFACT);
            assertThatThrownBy(() -> tool.execute(input,new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure())).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> tool.execute(input,new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Native(Map.of(),() -> {}))).isInstanceOf(IllegalStateException.class);
        }
    }
    @Test void eachToolCallsOnlyItsBoundAtomicPortOnce() {
        var tools=io.saasforge.fileparsing.adapter.toolflow.preprocess.FileParsePreprocessTools.defaults();assertThat(tools).hasSize(6);
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var input=new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of(),Map.of(),java.util.List.of());
        var result=io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(JsonMapper.builder().build().readTree("{}"));
        io.saasforge.fileparsing.port.toolflow.FileParsePreprocessToolPort bound=received -> {assertThat(received).isSameAs(input);calls.incrementAndGet();return result;};
        var context=new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Native(Map.of(io.saasforge.fileparsing.port.toolflow.FileParsePreprocessToolPort.class,bound),() -> {});
        for(var tool:tools)assertThat(tool.execute(input,context)).isSameAs(result);
        assertThat(calls).hasValue(6);
    }
}
