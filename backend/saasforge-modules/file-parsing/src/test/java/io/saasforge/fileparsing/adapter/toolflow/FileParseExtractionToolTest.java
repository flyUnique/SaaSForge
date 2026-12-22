package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionTools;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseExtractionToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseExtractionToolTest {
    @Test void theCatalogSeparatesObservationFourAtomicExtractorsAndManifestCollection() {
        assertThat(FileParseExtractionTools.defaults()).extracting(tool -> tool.descriptor().code()).containsExactly(
                "document.inspect-page","document.native-extract","document.ocr-extract","document.layout-extract","document.ai-extract","candidate.collect-pages");
    }
    @Test void nativeExtractorsRequireTheirBoundCapabilityAndInvokeItOnlyOnce() {
        var calls=new AtomicInteger();var input=new FileParseToolInput(Map.of(),Map.of(),List.of());
        var expected=FileParseToolResult.success(new JsonMapper().readTree("{}"));
        FileParseExtractionToolPort port=received -> {assertThat(received).isSameAs(input);calls.incrementAndGet();return expected;};
        var context=new FileParseToolExecutionContext.Native(Map.of(FileParseExtractionToolPort.class,port),() -> {});
        for(var tool:FileParseExtractionTools.defaults().subList(1,5)) {
            assertThatThrownBy(() -> tool.execute(input,new FileParseToolExecutionContext.Pure())).isInstanceOf(IllegalArgumentException.class);
            assertThat(tool.execute(input,context)).isSameAs(expected);
        }
        assertThat(calls).hasValue(4);
    }
    @Test void missingOrMalformedNativeTextObservationNeverBecomesZero() {
        var inspect=FileParseExtractionTools.defaults().getFirst();
        assertThatThrownBy(() -> inspect.execute(new FileParseToolInput(Map.of("page",Map.of()),Map.of(),List.of()),new FileParseToolExecutionContext.Pure()))
                .isInstanceOf(IllegalArgumentException.class);
        var result=inspect.execute(new FileParseToolInput(Map.of("page",Map.of("nativeTextLength",0)),Map.of(),List.of()),new FileParseToolExecutionContext.Pure());
        assertThat(result.value().path("nativeTextLength").asInt()).isZero();
    }
}
