package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.support.FileParsePureFlowFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ProjectionAggregateToolTest {
    @Test void collectAtUsesTheSamePerRootCollectionSemanticsAndProvenanceAsOrdinaryAggregation() {
        try(var installed=new FileParsePureFlowFixtures()) {
            var json=JsonContractSupport.strictMapper();
            var frame=json.valueToTree(Map.of("source",Map.of("groupId","21","rootCodes",List.of("p1","p2"),"artifacts",List.of(Map.of("artifactId","101","checksumSha256","a".repeat(64)),Map.of("artifactId","102","checksumSha256","b".repeat(64)))),
                    "candidates",List.of(Map.of("rootCode","p1","sourceRefs",List.of("artifact:101"),"value",Map.of("amount",10)),Map.of("rootCode","p2","sourceRefs",List.of("artifact:102"),"value",Map.of("amount",20))),
                    "retainedProblems",List.of(),"transformations",List.of(),"executions",List.of()));
            var result=installed.tools.require("projection.aggregate","1").execute(new FileParseToolInput(Map.of("projection",frame),Map.of("rules",Map.of("version","1","collectAt","/items","arrayPolicy","APPEND")),List.of()),new FileParseToolExecutionContext.Pure());
            assertThat(result.value().at("/projection/candidates/0/value/items")).extracting(value->value.path("amount").intValue()).containsExactly(10,20);
            assertThat(result.value().at("/projection/retainedProblems")).isEmpty();
            assertThat(result.value().at("/projection/transformations")).filteredOn(value->"COLLECT".equals(value.path("operation").asString())).extracting(value->value.path("rootCode").asString()).containsExactly("p1","p2");
            assertThat(result.value().at("/projection/executions/0/input/candidates/1/value/items/0/amount").intValue()).isEqualTo(20);
        }
    }
}
