package io.saasforge.fileparsing.core.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowRuntimeRecordsTest {
    @Test void repairOwnersNeedTheirRealSourceDigestAndBusinessMatchOwnership() {
        var scope = new FileParseFlowScope(9L, 21L);
        assertThatThrownBy(() -> new FileParseFlowOwner.UnitOwner(scope, 1L, 3L, 2L,
                FileParseFlowOwner.Purpose.REPAIR, "round1", null, FileParseStageCode.BUSINESS_MATCH)).isInstanceOf(IllegalArgumentException.class);
        var owner = new FileParseFlowOwner.UnitOwner(scope, 1L, 3L, 2L,
                FileParseFlowOwner.Purpose.REPAIR, "round1", "a".repeat(64), FileParseStageCode.BUSINESS_MATCH);
        assertThat(owner.toolStage()).isEqualTo(FileParseStageCode.EXTRACT);
        assertThat(owner.ownerId()).isEqualTo(3L);
        assertThat(owner.slot()).isEqualTo("unit/3/REPAIR/round1");
    }

    @Test void actualProjectionGroupsHaveSeparateStageSlotsWithoutChangingTheRequestOrReceiptOwnerKind() {
        var scope=new FileParseFlowScope(9L,21L);
        var first=new FileParseFlowOwner.StageOwner(scope,1L,FileParseStageCode.CLEAN,31L);
        var second=new FileParseFlowOwner.StageOwner(scope,1L,FileParseStageCode.CLEAN,32L);
        assertThat(first.ownerId()).isEqualTo(1L);assertThat(first.kind()).isEqualTo(FileParseFlowOwner.Kind.PRODUCTION_STAGE);
        assertThat(first.slot()).isEqualTo("stage/CLEAN/group/31").isNotEqualTo(second.slot());
        var mapper=JsonContractSupport.strictMapper();
        assertThat(mapper.treeToValue(mapper.valueToTree(first),FileParseFlowOwner.class)).isEqualTo(first);
        assertThatThrownBy(()->new FileParseFlowOwner.StageOwner(scope,1L,FileParseStageCode.BUSINESS_MATCH,31L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->new FileParseFlowOwner.StageOwner(scope,1L,FileParseStageCode.CLEAN,0L)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new FileParseFlowOwner.StageOwner(scope,1L,FileParseStageCode.BUSINESS_MATCH).slot()).isEqualTo("stage/BUSINESS_MATCH");
    }
    @Test void debugSidePlansAndRoundsRemainSeparateWithoutProductionOwners() {
        var scope = new FileParseFlowScope(9L, 21L);
        var owner = new FileParseFlowOwner.DebugOwner(scope, 1L, 2L, FileParseFlowOwner.Side.CANDIDATE, "root-a",
                FileParseStageCode.BUSINESS_MATCH, FileParseFlowOwner.Purpose.REPAIR, "round2", "a".repeat(64), "b".repeat(64));
        assertThat(owner.sidePlanDigest()).isEqualTo("a".repeat(64));
        assertThat(owner.repairSourceDigest()).isEqualTo("b".repeat(64));
        assertThat(owner.slot()).contains("CANDIDATE/root/root-a", "round/round2");
    }

    @Test void technicalPayloadsAreImmutableAndSystemIdentityNeverUsesAJobId() {
        var json = JsonContractSupport.strictMapper().createObjectNode().put("value", "original");
        var payload = new FileParseFlowRuntimeRecords.Payload(json, 262144);
        json.put("value", "changed"); ((ObjectNode) payload.json()).put("value", "also-changed");
        assertThat(payload.json().path("value").stringValue()).isEqualTo("original");
        assertThatThrownBy(() -> new FileParseFlowRuntimeRecords.Requester("SYSTEM", 1L, "job:1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new FileParseFlowRuntimeRecords.Requester("SYSTEM", null, "junit:actual-execution").actorId()).isNull();
        assertThatThrownBy(() -> new FileParseFlowRuntimeRecords.Budget(0, 0, 100001)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void selectingOneFrozenInputSubtreePreservesDefensiveIsolation() {
        var payload=new FileParseFlowRuntimeRecords.Payload(JsonContractSupport.strictMapper().readTree("{\"pages\":[{\"order\":0},{\"order\":1}]}"),262144);
        var selected=payload.select("/pages/1");((ObjectNode)selected).put("order",99);
        assertThat(payload.select("/pages/1").path("order").intValue()).isEqualTo(1);
        assertThat(payload.select("/pages/2").isMissingNode()).isTrue();
    }
    @Test void ownerWireTypesRemainExplicitWhenProofsAreLoaded() {
        var mapper = JsonContractSupport.strictMapper();
        var scope = new FileParseFlowScope(9L, 21L);
        for (FileParseFlowOwner owner : java.util.List.of(new FileParseFlowOwner.StageOwner(scope, 1L, FileParseStageCode.EXTRACT),
                new FileParseFlowOwner.UnitOwner(scope, 1L, 3L, 2L, FileParseFlowOwner.Purpose.REPAIR, "round1", "a".repeat(64), FileParseStageCode.BUSINESS_MATCH),
                new FileParseFlowOwner.DebugOwner(scope, 4L, 5L, FileParseFlowOwner.Side.BASELINE, "root-a", FileParseStageCode.CLEAN, FileParseFlowOwner.Purpose.RULE_REPLAY, null, "b".repeat(64), null))) {
            var json = mapper.valueToTree(owner);
            assertThat(json.path("ownerKind").stringValue()).isEqualTo(owner.kind().name());
            assertThat(mapper.treeToValue(json, FileParseFlowOwner.class)).isEqualTo(owner);
        }
    }
}
