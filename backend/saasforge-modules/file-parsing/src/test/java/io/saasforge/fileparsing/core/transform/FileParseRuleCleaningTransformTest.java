package io.saasforge.fileparsing.core.transform;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseBusinessRouteBinding;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseRepairSource;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseRuleCleaningTransformTest {
    private final JsonMapper json = new JsonMapper();
    private final FileParseProjectionTransformRegistry transforms = new FileParseProjectionTransformRegistry(
            List.of(new FileParseRuleCleaningTransform(json)), json);
    private final StageDefinition published = transforms.freeze(new StageDefinition(FileParseStageCode.CLEAN,
            "document.rule-clean", "1", "local-only-v1", 1, false, Map.of()));
    private final FileParseExecutionScope scope = new FileParseExecutionScope(1L, 2L, 3L);

    @Test
    void firstLiteralMatchOnEachSelectedPathWinsAndRecordsVerifiedSources() {
        var value = json.readTree("""
                {"memo":"NOTE:Order","outside":"NOTE:Order","details":[{"ccy":"US.D.US.D"}],"c/c":"RMB","qty":7}
                """);
        var recipe = snapshot("r12", """
                [
                  {"id":"miss","path":"/memo","match":"EXACT","text":"missing","replacement":"unused"},
                  {"id":"strip","path":"/memo","match":"PREFIX","text":"NOTE:","replacement":""},
                  {"id":"later","path":"/memo","match":"EXACT","text":"Order","replacement":"unused"},
                  {"id":"currency","path":"/details/0/ccy","match":"CONTAINS","text":"US.D","replacement":"USD"},
                  {"id":"escaped","path":"/c~1c","match":"EXACT","text":"RMB","replacement":"CNY"},
                  {"id":"untouched-number","path":"/qty","match":"EXACT","text":"7","replacement":"0"}
                ]
                """);
        var root = unit(scope, recipe, 7L, null);
        var output = clean(root, root, value);
        assertThat(output.value()).isEqualTo(json.readTree("""
                {"memo":"Order","outside":"NOTE:Order","details":[{"ccy":"USD.USD"}],"c/c":"CNY","qty":7}
                """));
        assertThat(value.path("memo").asString()).isEqualTo("NOTE:Order");
        assertThat(output.transformations()).extracting(FileParseTransformEngine.Trace::ruleId)
                .containsExactly("strip", "currency", "escaped");
        assertThat(output.transformations()).allSatisfy(trace -> {
            assertThat(trace.before()).isEqualTo(value.at(trace.sourcePointer()));
            assertThat(trace.after()).isEqualTo(output.value().at(trace.targetPointer()));
            assertThat(trace.sourceRefs()).containsExactly("artifact:9");
            assertThat(trace.ruleVersion()).isEqualTo("r12");
        });
        assertThat(published.safeParameters()).isEmpty();
    }

    @Test
    void repairsUseTheOriginalRootRulesAndRejectAnotherScope() {
        var r1 = snapshot("r1", """
                [{"id":"versioned","path":"/v","match":"EXACT","text":"start","replacement":"first"}]
                """);
        var r2 = snapshot("r2", """
                [{"id":"versioned","path":"/v","match":"EXACT","text":"start","replacement":"second"}]
                """);
        var root = unit(scope, r1, 7L, null);
        var repair = unit(scope, null, 8L, root);
        var newer = unit(scope, r2, 9L, null);
        var source = json.readTree("{\"v\":\"start\"}");
        assertThat(clean(newer, newer, source).value().path("v").asString()).isEqualTo("second");
        assertThat(clean(repair, root, source).value().path("v").asString()).isEqualTo("first");
        for (var wrong : List.of(new FileParseExecutionScope(9L, 2L, 3L), new FileParseExecutionScope(1L, 9L, 3L))) {
            assertThatThrownBy(() -> clean(repair, unit(wrong, r1, 7L, null), source))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("verified route root");
        }
    }

    @Test
    void rejectsMissingTamperedAndOversizedRules() {
        var valid = snapshot("r1", """
                [{"id":"bounded","path":"/v","match":"CONTAINS","text":"x","replacement":"xxxxxx"}]
                """);
        var value = json.createObjectNode().put("v", "x".repeat(4000));
        var root = unit(scope, valid, 7L, null);
        assertThatThrownBy(() -> clean(root, root, value))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("length budget");

        var bad = valid.deepCopy();
        bad.put("digest", "0".repeat(64));
        var tampered = unit(scope, bad, 8L, null);
        assertThatThrownBy(() -> clean(tampered, tampered, value))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("digest");
        var absent = unit(scope, null, 9L, null);
        assertThatThrownBy(() -> clean(absent, absent, value)).isInstanceOf(IllegalArgumentException.class);
    }

    private FileParseTransformEngine.Result clean(FileParseUnitSnapshot selected, FileParseUnitSnapshot root, JsonNode value) {
        var stage = FileParseCleaningRules.bind(published, selected, root, json, transforms);
        var input = new FileParseProjectionInput(List.of(new FileParseProjectionInput.Candidate(
                root.plan().unitCode(), List.of("artifact:9"), value)), json.valueToTree(stage.safeParameters()), List.of());
        return transforms.execute(stage, input);
    }

    private tools.jackson.databind.node.ObjectNode snapshot(String version, String rules) {
        var tree = json.readTree(rules);
        return json.createObjectNode().put("version", version).put("digest", CanonicalJson.sha256Hex(tree)).set("rules", tree);
    }

    private FileParseUnitSnapshot unit(FileParseExecutionScope owner, JsonNode recipe, long id, FileParseUnitSnapshot parent) {
        var binding = recipe == null ? null : new FileParseBusinessRouteBinding("release", "b".repeat(64),
                "c".repeat(64), null, recipe);
        boolean isRoot = parent == null;
        var plan = new FileParseUnitPlan(isRoot ? "root" : "repair", 4L, List.of(9L), 5L, "test.handler", "native", "1",
                Map.of(), "a".repeat(64), isRoot ? null : parent.plan().unitCode(),
                isRoot ? FileParseUnitKind.ROOT : FileParseUnitKind.REPAIR,
                isRoot ? null : new FileParseRepairSource(parent.generation(), parent.attempt(), parent.resultDigest()), null, binding);
        var result = json.createObjectNode();
        return new FileParseUnitSnapshot(id, owner, plan, FileParseUnitSnapshot.State.SUCCEEDED,
                1L, 1, null, result, CanonicalJson.sha256Hex(result), List.of(), null, false,
                isRoot ? null : parent.attempt(), null);
    }
}
