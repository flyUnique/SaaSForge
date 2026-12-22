package io.saasforge.fileparsing.core.flow;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseUnitProcessorParametersTest {
    @Test void aFlowReceivesOnlyItsDeclaredNamespacesWhileTheNativeRoutingDecisionStaysFrozen() {
        var decision=Map.of("routeCode","route-1","profileContentHash","a".repeat(64),"evidenceDigest","b".repeat(64));
        var parameters=Map.<String,Object>of("flow",Map.of(),"contract",Map.of(),"_fileParseDecision",decision);
        var plan=new FileParseUnitPlan("root",77L,List.of(61L),600L,"handler","flow.extract","1",parameters,"c".repeat(64),null,FileParseUnitKind.ROOT,null);
        assertThat(plan.processorParameters()).containsOnlyKeys("flow","contract");
        assertThat(plan.parameters()).containsEntry("_fileParseDecision",decision);
    }
    @Test void anOrdinaryExtractorKeepsItsCompleteExistingParameters() {
        var parameters=Map.<String,Object>of("modelProfile","profile","_fileParseDecision",Map.of("routeCode","route-1"));
        var plan=new FileParseUnitPlan("root",77L,List.of(61L),600L,"handler","document.ocr-extract","1",parameters,"c".repeat(64),null,FileParseUnitKind.ROOT,null);
        assertThat(plan.processorParameters()).isEqualTo(plan.parameters());
    }
}
