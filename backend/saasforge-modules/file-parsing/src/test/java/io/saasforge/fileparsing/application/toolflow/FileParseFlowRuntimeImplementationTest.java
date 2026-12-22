package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.expression.model.ExpressionCapabilities;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowImplementationManifest;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowRuntimeImplementationTest {
    private static ExpressionProviderDescriptor provider(String code,String hash) {
        var manifest=new ExpressionImplementationManifest(Map.of("engine","sha256:"+hash),Map.of("sdk","sha256:"+hash),Map.of("policy","sha256:"+hash));
        return new ExpressionProviderDescriptor(new ExpressionProviderCoordinates(code,"1","SAFE_V1"),"1","1",Optional.empty(),
                new ExpressionCapabilities(Set.of(ExpectedResultType.BOOLEAN),true,Set.of(),manifest));
    }
    @Test void registeredProvidersKeepSeparateComponentsAndAnOrderIndependentCompleteRuntimeIdentity() {
        var first=provider("ONE","a".repeat(64));var second=provider("TWO","b".repeat(64));
        var result=FileParseFlowImplementationManifest.registeredProviders(List.of(first,second));
        assertThat(result).isEqualTo(FileParseFlowImplementationManifest.registeredProviders(List.of(second,first)));
        assertThat(result.codeArtifacts()).containsKeys("file-parsing","saasforge-common","async-task","file","ocr","ai");
        assertThat(result.algorithmDependencies()).containsKey("java-runtime");
        assertThat(result.configuration().values()).contains("sha256:"+"a".repeat(64),"sha256:"+"b".repeat(64));
        assertThat(result).isNotEqualTo(FileParseFlowImplementationManifest.registeredProviders(List.of(first,provider("TWO","c".repeat(64)))));
        assertThatThrownBy(()->FileParseFlowImplementationManifest.registeredProviders(List.of(first,first))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void aRuntimeWithoutExpressionProvidersStillFingerprintsItsActualLocalMechanisms() {
        var result=FileParseFlowImplementationManifest.registeredProviders(List.of());
        assertThat(result.codeArtifacts()).containsKey("file-parsing");assertThat(result.algorithmDependencies()).containsKey("java-runtime");
    }
}
