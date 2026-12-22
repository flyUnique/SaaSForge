package io.saasforge.fileparsing.core.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowStageSchemasTest {
    @Test void everyNativeStageHasOneClosedInputAndItsExactImplementationIdentity() {
        var schemas=new FileParseFlowStageSchemas();
        assertThat(schemas.all()).hasSize(FileParseStageCode.values().length);
        for(var stage:FileParseStageCode.values()) {
            var schema=schemas.require(stage);
            assertThat(schema.stage()).isEqualTo(stage);
            assertThat(schema.code()).isEqualTo("native."+stage.name().toLowerCase(java.util.Locale.ROOT).replace('_','-'));
            assertThat(schema.implementationDigest()).matches("[a-f0-9]{64}");
            assertThat(schema.input().schema().path("additionalProperties").asBoolean(true)).isFalse();
            assertThat(schema.input().schema().path("properties").has("appId")).isFalse();
            assertThat(schema.input().schema().path("properties").has("tenantId")).isFalse();
        }
    }
    @Test void extractionRequiresActualPageAndTargetPortsAndAStandardCollectedCandidate() {
        var schema=new FileParseFlowStageSchemas().require(FileParseStageCode.EXTRACT);
        assertThat(schema.input().at("/pages").schema().port()).isEqualTo("PAGE_MANIFEST");
        assertThat(schema.input().at("/target").schema().port()).isEqualTo("GROUP_REF");
        assertThat(schema.input().collectOutcomesAllowed()).isTrue();
        assertThat(schema.output().schema()).isEqualTo(new CollectPagesTool().descriptor().outputSchema());
        assertThatThrownBy(()->schema.output().validateValue(JsonContractSupport.strictMapper().readTree("{}")))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void pureStagesShareTheExactSourcePreservingProjectionFrameWithoutNativeInputs() {
        var schemas=new FileParseFlowStageSchemas();
        for(var stage:Set.of(FileParseStageCode.CLEAN,FileParseStageCode.MAP,FileParseStageCode.AGGREGATE)) {
            var schema=schemas.require(stage);
            assertThat(schema.input()).isEqualTo(schema.output());
            assertThat(schema.input().properties()).containsOnlyKeys("projection");
            assertThat(schema.input().at("/projection/source").schema().port()).isEqualTo("GROUP_REF");
            assertThat(schema.input().collectOutcomesAllowed()).isFalse();
        }
    }
}
