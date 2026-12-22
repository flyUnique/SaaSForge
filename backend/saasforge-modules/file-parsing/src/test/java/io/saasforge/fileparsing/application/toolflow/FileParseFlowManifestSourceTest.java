package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowToolPreparation;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowManifestSourceTest {
    private static final String ARRAY="{\"type\":\"array\",\"maxItems\":3,\"x-flow-port\":\"PAGE_MANIFEST\",\"items\":{\"type\":\"object\",\"properties\":{\"pageIndex\":{\"type\":\"integer\"}},\"required\":[\"pageIndex\"],\"additionalProperties\":false}}";
    private static final String INPUT="{\"type\":\"object\",\"properties\":{\"pages\":"+ARRAY+"},\"required\":[\"pages\"],\"additionalProperties\":false}";
    private static String loop(String binding) {return "{\"type\":\"FOREACH\",\"id\":\"pages\",\"parallelism\":2,\"failurePolicy\":\"REQUIRE_ALL\",\"items\":"+binding+",\"body\":"+FileParseToolFlowTestRuntime.node("page-tool","inspect","{}")+"}";}
    @Test void manifestCarriesItsExactLexicalStageSource() {
        try(var f=new FileParseFlowControlHarness(loop("{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/pages\"}"),INPUT,"{\"pages\":[{\"pageIndex\":0}]}")) {
            f.manifest("pages",List.of("file-a/0"),List.of("{\"pageIndex\":0}"));f.tick();var node=f.nodes.values().iterator().next().node();
            var source=new FileParseFlowToolPreparation().manifestSource(f.run,f.plan,f.facts(),node);
            assertThat(source.values()).isEqualTo(f.run.inputPayload().json().path("pages"));
            assertThat(source.origin()).isEqualTo(f.run.inputPayload().json());
            assertThat(source.pointer()).isEqualTo("/pages");
            assertThatThrownBy(()->new FileParseFlowToolPreparation().manifestSource(f.run,f.plan,f.facts(),
                    org.mockito.Mockito.mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NodeSnapshot.class)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void barePdfPagesKeepTheirOwnProducerEvenWhenAnotherVisibleFileHasTheSamePageZero() {
        String output="{\"type\":\"object\",\"properties\":{\"source\":{\"type\":\"string\"},\"pages\":"+ARRAY+"},\"required\":[\"source\",\"pages\"],\"additionalProperties\":false}";
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var compiler=new FileParseFlowCompiler(new FileParseToolRegistry(List.of(FileParseToolFlowTestRuntime.tool("inspect",FileParseToolFlowTestRuntime.EMPTY,output))),runtime.expressions);
            String body="{\"type\":\"SEQUENCE\",\"id\":\"root\",\"steps\":["+FileParseToolFlowTestRuntime.node("first","inspect","{}")+","+FileParseToolFlowTestRuntime.node("second","inspect","{}")+","+
                    loop("{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"second\",\"pointer\":\"/pages\"}")+"],\"yield\":{\"type\":\"CONSTANT\",\"value\":true}}";
            var plan=compiler.compile(FileParseToolFlowTestRuntime.request(body));
            try(var f=new FileParseFlowControlHarness(plan,"{}")) {
                f.settle();f.succeed("first","{\"source\":\"file-a\",\"pages\":[{\"pageIndex\":0}]}");f.settle();
                f.succeed("second","{\"source\":\"file-b\",\"pages\":[{\"pageIndex\":0}]}");
                f.manifest("pages",List.of("file-b/0"),List.of("{\"pageIndex\":0}"));f.settle();
                var node=f.nodes.values().stream().map(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NodeFact::node)
                        .filter(value->value.kind()==io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.FOREACH).findFirst().orElseThrow();
                var source=new FileParseFlowToolPreparation().manifestSource(f.run,plan,f.facts(),node);
                assertThat(source.origin().path("source").asString()).isEqualTo("file-b");
                assertThat(source.values()).hasSize(1);assertThat(source.values().get(0).path("pageIndex").asInt()).isZero();
            }
        }
    }
}
