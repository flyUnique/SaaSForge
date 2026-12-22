package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowCollectionProofTest {
    @Test void collectionRequiresTheActualAcceptedLoopOutputAndItsOwnFrozenManifest() {
        var json = JsonContractSupport.strictMapper(); var now = Instant.parse("2026-10-31T00:00:00Z"); var scope = new FileParseFlowScope(7L, 1L);
        JsonNode page = json.valueToTree(Map.of("itemKey", "image-1", "order", 0, "source", Map.of("artifactId", "11", "checksumSha256", "b".repeat(64))));
        JsonNode collection = json.valueToTree(Map.of("collectionDigest", "c".repeat(64), "items", List.of(Map.of("itemKey", "image-1", "order", 0,
                "outcome", "SUCCEEDED", "value", Map.of("page", page, "candidate", Map.of("amount", 10))))));
        String key = "a".repeat(64);
        var node = new FileParseFlowRuntimeRecords.NodeSnapshot(101L, scope, 100L, "body", key, null, null, null,
                FileParseFlowNodeDefinition.Kind.FOREACH, FileParseFlowNodeState.SUCCEEDED, 0, 1, null, null, null,
                CanonicalJson.sha256Hex(collection), null, null, null, "test:collection", now, now, 1);
        var fact = new FileParseFlowRuntimeRecords.NodeFact(node, new FileParseFlowRuntimeRecords.Payload(collection, 262144), null, null, null, false, null);
        var item = new FileParseFlowRuntimeRecords.ManifestItem(111L, scope, 100L, 101L, "image-1", 0, FileParseFlowRuntimeRecords.SourceKind.ARTIFACT,
                11L, "b".repeat(64), "c".repeat(64), new FileParseFlowRuntimeRecords.Payload(page, 262144), now, "test:collection");
        var accepted = new FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(1, now, Map.of(key, fact), Map.of(key, List.of(item)), Map.of(), Map.of(), false, false, Set.of());
        assertThatCode(() -> FileParseFlowCollectionProofs.requireQualified(accepted, collection)).doesNotThrowAnyException();
        var empty = new FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(0, now, Map.of(), Map.of(), Map.of(), Map.of(), false, false, Set.of());
        assertThatThrownBy(() -> FileParseFlowCollectionProofs.requireQualified(empty, collection)).isInstanceOf(IllegalArgumentException.class);
        var missing = new FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(1, now, Map.of(key, fact), Map.of(), Map.of(), Map.of(), false, false, Set.of());
        assertThatThrownBy(() -> FileParseFlowCollectionProofs.requireQualified(missing, collection)).isInstanceOf(IllegalArgumentException.class);
        var changed = collection.deepCopy(); ((tools.jackson.databind.node.ObjectNode) changed.at("/items/0/value/candidate")).put("amount", 99);
        assertThatThrownBy(() -> FileParseFlowCollectionProofs.requireQualified(accepted, changed)).isInstanceOf(IllegalArgumentException.class);
        var foreign = new FileParseFlowRuntimeRecords.ManifestItem(112L, new FileParseFlowScope(7L, 2L), 100L, 101L, "image-1", 0,
                item.sourceKind(), 11L, item.sourceDigest(), item.collectionDigest(), item.inputPayload(), now, "test:collection");
        var bad = new FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(1, now, Map.of(key, fact), Map.of(key, List.of(foreign)), Map.of(), Map.of(), false, false, Set.of());
        assertThatThrownBy(() -> FileParseFlowCollectionProofs.requireQualified(bad, collection)).isInstanceOf(IllegalArgumentException.class);
    }
}
