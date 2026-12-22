package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BuiltinNormalizeProcessorTest {
    final JsonMapper json=new JsonMapper();
    final BuiltinNormalizeProcessor processor=new BuiltinNormalizeProcessor(json);
    @Test void nativeRootViewsNormalizeOnlyValuesAndPreserveIdentityAndRetainedFacts() {
        for(Long app:List.of(21L,22L)) {
            var row=Map.of("unitCode","actual-root","groupId","31","candidate",Map.of("name"," A ","nested",List.of(" B ")));
            var context=new FileParseProcessorContext(7L,app,10L,FileParseStageCode.NORMALIZE,Map.of("extractedUnitCandidates",List.of(row),"_fileParsePendingQuality",List.of("actual-retained-fact")));
            var output=processor.execute(context).safePayload();var rows=json.<tools.jackson.databind.JsonNode>valueToTree(output.get("extractedUnitCandidates"));
            assertThat(rows.at("/0/candidate/name").asString()).isEqualTo("A");assertThat(rows.at("/0/candidate/nested/0").asString()).isEqualTo("B");
            assertThat(rows.at("/0/unitCode").asString()).isEqualTo("actual-root");assertThat(rows.at("/0/groupId").asString()).isEqualTo("31");
            assertThat(output).containsEntry("_fileParsePendingQuality",context.safeInputs().get("_fileParsePendingQuality")).doesNotContainKey("normalizedCandidateGroups");
            assertThat(json.<tools.jackson.databind.JsonNode>valueToTree(context.safeInputs().get("extractedUnitCandidates")).at("/0/candidate/name").asString()).isEqualTo(" A ");
        }
    }
    @Test void cleanedUnitViewHasPriorityAndCannotLoseOrDuplicateRoots() {
        var original=List.of(Map.of("unitCode","actual-root","groupId","31","candidate",Map.of("name"," raw ")));
        var cleaned=List.of(Map.of("unitCode","actual-root","groupId","31","candidate",Map.of("name"," cleaned ")));
        var context=new FileParseProcessorContext(7L,21L,10L,FileParseStageCode.NORMALIZE,Map.of("extractedUnitCandidates",original,"cleanedUnitCandidates",cleaned));
        var output=processor.execute(context).safePayload();assertThat(output.get("extractedUnitCandidates")).isEqualTo(original);
        assertThat(json.<tools.jackson.databind.JsonNode>valueToTree(output.get("cleanedUnitCandidates")).at("/0/candidate/name").asString()).isEqualTo("cleaned");
        var invalid=new FileParseProcessorContext(7L,21L,10L,FileParseStageCode.NORMALIZE,Map.of("extractedUnitCandidates",List.of(original.getFirst(),original.getFirst())));
        assertThatThrownBy(()->processor.execute(invalid)).isInstanceOf(IllegalArgumentException.class);
    }
}
