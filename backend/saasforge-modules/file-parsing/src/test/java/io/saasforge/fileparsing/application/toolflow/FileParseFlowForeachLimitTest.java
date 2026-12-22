package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowForeachLimitTest {
    private static String body(int maximum) {return FileParseFlowManifestTest.body("REQUIRE_ALL").replace("\"parallelism\":2","\"parallelism\":2,\"maximumItems\":"+maximum);}
    @Test void anExplicitTighteningCapChangesStaticCostAndIsRetainedInTheFrozenDefinition() {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var original=runtime.compiler.compile(FileParseToolFlowTestRuntime.request(FileParseFlowManifestTest.body("REQUIRE_ALL"),FileParseFlowManifestTest.schema(false)));
            var capped=runtime.compiler.compile(FileParseToolFlowTestRuntime.request(body(1),FileParseFlowManifestTest.schema(false)));
            assertThat(capped.cost().toolAttempts()).isEqualTo(1);assertThat(original.cost().toolAttempts()).isEqualTo(3);
            assertThat(capped.definition().toJson().at("/body/maximumItems").asInt()).isEqualTo(1);
            assertThat(capped.nodeSchemas().get("pages").properties().get("items").maximumItems()).isEqualTo(1);
            assertThat(capped.digest()).isNotEqualTo(original.digest());
        }
    }
    @Test void tooManyActualItemsFailBeforeManifestExpansionOrChildClaims() {
        try(var f=new FileParseFlowControlHarness(body(1),FileParseFlowManifestTest.schema(false),"{\"pages\":[{\"label\":\"a\"},{\"label\":\"b\"}]}")) {
            var result=f.tick();assertThat(result.status()).isEqualTo(FlowDelta.Status.FAILED);
            assertThat(result.failure().code()).isEqualTo("FLOW_ITEMS_LIMIT_EXCEEDED");assertThat(result.manifests()).isEmpty();assertThat(f.activeTools()).isEmpty();
        }
    }
    @Test void theTighteningBoundCannotBeZeroNegativeOrAboveTheGlobalContract() {
        for(int maximum:new int[]{0,-1,10001})assertThatThrownBy(()->FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":"+body(maximum)+"}"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
