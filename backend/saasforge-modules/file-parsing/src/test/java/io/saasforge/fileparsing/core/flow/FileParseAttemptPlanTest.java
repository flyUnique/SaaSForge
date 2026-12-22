package io.saasforge.fileparsing.core.flow;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseAttemptPlanTest {
    @Test
    void latestPlanRequiresExplicitKindAndRepairSourceContract() {
        assertThat(java.util.Arrays.stream(FileParseUnitPlan.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName)).contains("kind", "repairSource");
    }

    @Test
    void oldSerializedPlanIsRejectedWithoutInferringItsKind() {
        String legacy = "{\"unitCode\":\"old\",\"groupId\":3,\"artifactIds\":[4],\"profileVersionId\":5,"
                + "\"businessHandlerCode\":\"handler\",\"processorCode\":\"extract\",\"processorVersion\":\"1\","
                + "\"parameters\":{},\"inputDigest\":\"digest\"}";
        assertThatThrownBy(() -> new JsonMapper().readValue(legacy, FileParseUnitPlan.class))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void kindCannotBeInferredOrImpersonateAnotherExecutionRole() {
        var source = new FileParseRepairSource(0, 1, "a".repeat(64));
        for (FileParseUnitKind kind : FileParseUnitKind.values()) {
            for (String parent : new String[] {null, "root"}) {
                for (FileParseRepairSource repair : new FileParseRepairSource[] {null, source}) {
                    boolean valid = kind == FileParseUnitKind.ROOT && parent == null && repair == null
                            || kind == FileParseUnitKind.STRATEGY && parent != null && repair == null
                            || kind == FileParseUnitKind.REPAIR && parent != null && repair != null;
                    if (valid) {
                        var plan = typed(kind, parent, repair);
                        assertThat(new JsonMapper().readValue(new JsonMapper().writeValueAsBytes(plan), FileParseUnitPlan.class))
                                .isEqualTo(plan);
                    } else {
                        assertThatThrownBy(() -> typed(kind, parent, repair)).isInstanceOf(IllegalArgumentException.class);
                    }
                }
            }
        }
        assertThatThrownBy(() -> typed(null, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(FileParseUnitPlan.class.getConstructors()).allSatisfy(constructor ->
                assertThat(constructor.getParameterTypes()).contains(FileParseUnitKind.class, FileParseRepairSource.class));
    }

    @Test
    void repairSourceRequiresExplicitSafeGenerationAttemptAndDigest() {
        assertThatThrownBy(() -> new FileParseRepairSource(-1, 1, "a".repeat(64))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FileParseRepairSource(0, 0, "a".repeat(64))).isInstanceOf(IllegalArgumentException.class);
        for (String digest : new String[] {null, "", "x".repeat(64), "a".repeat(63), "A".repeat(64)}) {
            assertThatThrownBy(() -> new FileParseRepairSource(0, 1, digest)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new JsonMapper().readValue(
                "{\"parentAttempt\":1,\"parentResultDigest\":\"" + "a".repeat(64) + "\"}", FileParseRepairSource.class))
                .isInstanceOf(RuntimeException.class);
    }

    private static FileParseUnitPlan typed(FileParseUnitKind kind, String parent, FileParseRepairSource source) {
        return new FileParseUnitPlan("child", 3L, List.of(4L), 5L, "handler", "extract", "1", Map.of(), "digest", parent, kind, source);
    }

    @Test
    void rootPlanKeepsItsCanonicalShapeWhileAttemptHasAnExplicitParent() {
        var root = new FileParseUnitPlan("root", 3L, List.of(4L), 5L, "handler", "extract", "1", Map.of(), "digest", null, FileParseUnitKind.ROOT, null);
        var attempt = new FileParseUnitPlan("attempt-1", 3L, List.of(4L), 5L, "handler", "extract", "1", Map.of(), "digest", "root", FileParseUnitKind.STRATEGY, null);
        var mapper = new JsonMapper();
        assertThat(root.parentUnitCode()).isNull();
        assertThat(CanonicalJson.toCanonicalString(mapper.valueToTree(root))).doesNotContain("parentUnitCode");
        assertThat(attempt.parentUnitCode()).isEqualTo("root");
        assertThat(mapper.readValue(mapper.writeValueAsBytes(attempt), FileParseUnitPlan.class)).isEqualTo(attempt);
    }

    @Test
    void attemptCannotReferenceItselfOrAnInvalidParentCode() {
        for (String parent : List.of("attempt-1", "", " parent", "x".repeat(161))) {
            assertThatThrownBy(() -> new FileParseUnitPlan("attempt-1", 3L, List.of(4L), 5L,
                    "handler", "extract", "1", Map.of(), "digest", parent, FileParseUnitKind.STRATEGY, null)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
