package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.graph.WorkflowValueShape.ListShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowValueShapeTest {
    private static final Protection NORMAL = new Protection(WorkflowDataClassification.NORMAL, true, true);

    @Test
    void canonicalGrammarRetainsEveryClosedShapeAndPropertyAttribute() {
        for (WorkflowDataType type : List.of(WorkflowDataType.BOOLEAN, WorkflowDataType.NUMBER, WorkflowDataType.STRING)) {
            assertThat(WorkflowValueShape.canonicalValue(new Scalar(type, true, NORMAL, List.of())))
                    .isEqualTo(Map.of("kind", "SCALAR", "type", type.name(), "nullable", true,
                            "protection", Map.of("classification", "NORMAL", "exposable", true, "writable", true),
                            "sourceFactIds", List.of()));
        }
        var object = object(Map.of("amount", new Property(false, scalar())));
        var list = new ListShape(true, NORMAL, List.of(), 0, 512, object);
        var nested = new ListShape(false, NORMAL, List.of(), 1, 1, list);
        assertThat(WorkflowValueShape.canonicalValue(object)).containsOnlyKeys(
                "kind", "nullable", "protection", "sourceFactIds", "properties");
        assertThat(WorkflowValueShape.canonicalValue(list)).containsOnlyKeys(
                "kind", "nullable", "protection", "sourceFactIds", "minItems", "maxItems", "items");
        assertThat(WorkflowValueShape.canonicalValue(nested)).containsEntry("items", WorkflowValueShape.canonicalValue(list));
        assertThat(canonicalProperties(object).get("amount")).isEqualTo(Map.of(
                "required", false, "shape", WorkflowValueShape.canonicalValue(scalar())));
        assertThat(new ListShape(false, NORMAL, List.of(), 0, 0,
                new Scalar(WorkflowDataType.STRING, true, NORMAL, List.of())).items().nullable()).isTrue();
        assertThat(WorkflowValueShape.requireContractRoot(object)).isSameAs(object);
        for (WorkflowValueShape invalidRoot : List.of(scalar(), list, new ObjectShape(true, NORMAL, List.of(), Map.of()))) {
            assertThatThrownBy(() -> WorkflowValueShape.requireContractRoot(invalidRoot)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> WorkflowValueShape.requireContractRoot(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WorkflowValueShape.canonicalValue(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBadTypedStructureWithoutEchoingMetadata() {
        for (WorkflowDataType invalid : new WorkflowDataType[]{null, WorkflowDataType.OBJECT, WorkflowDataType.LIST}) {
            invalid(() -> new Scalar(invalid, false, NORMAL, List.of()));
        }
        invalid(() -> new Protection(null, true, true));
        invalid(() -> new Property(true, null));
        invalid(() -> new Scalar(WorkflowDataType.NUMBER, false, null, List.of()));
        invalid(() -> new Scalar(WorkflowDataType.NUMBER, false, NORMAL, null));
        invalid(() -> new ObjectShape(false, NORMAL, List.of(), null));
        invalid(() -> new ObjectShape(false, null, List.of(), Map.of()));
        invalid(() -> new ObjectShape(false, NORMAL, null, Map.of()));
        invalid(() -> new ListShape(false, NORMAL, List.of(), 0, 1, null));
        invalid(() -> new ListShape(false, null, List.of(), 0, 1, scalar()));
        invalid(() -> new ListShape(false, NORMAL, null, 0, 1, scalar()));
        for (int[] bounds : List.of(new int[]{-1, 1}, new int[]{2, 1}, new int[]{0, 513})) {
            invalid(() -> new ListShape(false, NORMAL, List.of(), bounds[0], bounds[1], scalar()));
        }
        for (String key : new String[]{null, "", "\uD800", "\uDC00", "x".repeat(257), "中".repeat(86)}) {
            Map<String, Property> properties = new LinkedHashMap<>();
            properties.put(key, new Property(true, scalar()));
            invalid(() -> object(properties));
        }
        Map<String, Property> nullChild = new LinkedHashMap<>();
        nullChild.put("raw-secret", null);
        invalid(() -> object(nullChild));
        for (String fact : new String[]{null, "raw-secret", "sha256:" + "A".repeat(64), "sha256:" + "a".repeat(63)}) {
            invalid(() -> new Scalar(WorkflowDataType.NUMBER, false, NORMAL, java.util.Arrays.asList(fact)));
        }
        assertThat(object(Map.of("中".repeat(85) + "x", new Property(true, scalar()))).properties()).hasSize(1);
    }

    @Test
    void copiesSortsAndDeduplicatesMetadataAndDeeplyFreezesCanonicalOutput() {
        List<String> facts = new ArrayList<>(List.of(fact(2), fact(1), fact(2)));
        var scalar = new Scalar(WorkflowDataType.NUMBER, false, NORMAL, facts);
        Map<String, Property> properties = new LinkedHashMap<>();
        properties.put("z", new Property(true, scalar));
        properties.put("a", new Property(false, scalar));
        var root = new ObjectShape(false, NORMAL, facts, properties);
        facts.clear();
        properties.clear();
        assertThat(root.properties().keySet()).containsExactly("a", "z");
        assertThat(root.sourceFactIds()).containsExactly(fact(1), fact(2));
        assertThat(scalar.sourceFactIds()).containsExactly(fact(1), fact(2));
        assertThatThrownBy(() -> root.properties().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> root.sourceFactIds().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> WorkflowValueShape.canonicalValue(root).clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> canonicalProperties(root).clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((Map<?, ?>) canonicalProperties(root).get("a")).clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void exportedCanonicalMetadataHasStableSortedObjectKeysAtEveryLevel() {
        var root = object(Map.of("amount", new Property(true, scalar())));
        var canonical = WorkflowValueShape.canonicalValue(root);
        assertThat(canonical.keySet()).containsExactly("kind", "nullable", "properties", "protection", "sourceFactIds");
        assertThat(((Map<?, ?>) canonical.get("protection")).keySet()).extracting(Object::toString)
                .containsExactly("classification", "exposable", "writable");
        assertThat(((Map<?, ?>) canonicalProperties(root).get("amount")).keySet()).extracting(Object::toString)
                .containsExactly("required", "shape");
    }

    @Test
    void boundsStructuralOccurrencesIncludingRepeatedImmutableChildren() {
        Map<String, Property> properties = new LinkedHashMap<>();
        var shared = new Property(true, scalar());
        IntStream.range(0, 255).forEach(index -> properties.put("graph:" + index, shared));
        var exact = object(properties);
        assertThat(WorkflowValueShape.requireContractRoot(exact).properties()).hasSize(255);
        properties.put("graph:extra", shared);
        limit(() -> object(properties));
        WorkflowValueShape depth16 = scalar();
        for (int depth = 0; depth < 16; depth++) {
            depth16 = new ListShape(false, NORMAL, List.of(), 0, 1, depth16);
        }
        WorkflowValueShape exactDepth = depth16;
        assertThat(WorkflowValueShape.canonicalValue(exactDepth)).containsEntry("kind", "LIST");
        limit(() -> new ListShape(false, NORMAL, List.of(), 0, 1, exactDepth));
        limit(() -> object(Map.of("child", new Property(true, exactDepth))));
    }

    @Test
    void rootLeafLimitCountsProtectedLeavesBeforeFilteringButNotInvalidGraphPaths() {
        Map<String, Property> fields = new LinkedHashMap<>();
        var protectedLeaf = new Scalar(WorkflowDataType.NUMBER, false,
                new Protection(WorkflowDataClassification.RESTRICTED, false, false), List.of());
        IntStream.range(0, 64).forEach(index -> fields.put("field" + index, new Property(true, protectedLeaf)));
        fields.put("body:check", new Property(true, scalar()));
        assertThat(WorkflowValueShapeProjection.scalarFields(object(fields))).hasSize(64);
        fields.put("extra", new Property(true, scalar()));
        var excessive = object(fields);
        limit(() -> WorkflowValueShape.requireContractRoot(excessive));
        limit(() -> WorkflowValueShapeProjection.scalarFields(excessive));
    }

    @Test
    void factBudgetCountsDistinctUnionAcrossTheEntireTree() {
        List<String> facts = IntStream.range(0, 1024).mapToObj(WorkflowValueShapeTest::fact).toList();
        var left = new Scalar(WorkflowDataType.NUMBER, false, NORMAL, facts.subList(0, 512));
        var right = new Scalar(WorkflowDataType.NUMBER, false, NORMAL, facts.subList(512, 1024));
        var exact = new ObjectShape(false, NORMAL, List.of(fact(0)), Map.of(
                "left", new Property(true, left), "right", new Property(true, right)));
        assertThat(WorkflowValueShape.requireContractRoot(exact).properties()).hasSize(2);
        limit(() -> new ObjectShape(false, NORMAL, List.of(fact(1024)), exact.properties()));
        assertThat(new Scalar(WorkflowDataType.NUMBER, false, NORMAL, facts).sourceFactIds()).hasSize(1024);
        var excess = new ArrayList<>(facts);
        excess.add(fact(1024));
        limit(() -> new Scalar(WorkflowDataType.NUMBER, false, NORMAL, excess));
    }

    @Test
    void mechanismExceptionsHaveOnlyFixedSafeCodesWithoutCauseOrStack() {
        Map<WorkflowDataContractException.Code, String> messages = Map.of(
                WorkflowDataContractException.Code.WORKFLOW_START_INPUT_CONTRACT_REQUIRED, "Workflow START input contract is required",
                WorkflowDataContractException.Code.WORKFLOW_START_INPUT_CONTRACT_INVALID, "Workflow START input contract is invalid",
                WorkflowDataContractException.Code.WORKFLOW_DATA_CONTRACT_LIMIT, "Workflow data contract limit exceeded");
        messages.forEach((code, message) -> {
            var exception = new WorkflowDataContractException(code);
            assertThat(exception.code()).isEqualTo(code.name());
            assertThat(exception.getMessage()).isEqualTo(message);
            assertThat(exception.getCause()).isNull();
            assertThat(exception.getStackTrace()).isEmpty();
            exception.addSuppressed(new IllegalArgumentException("not retained"));
            assertThat(exception.getSuppressed()).isEmpty();
        });
        assertThatThrownBy(() -> new WorkflowDataContractException(null)).isInstanceOf(NullPointerException.class);
    }

    private static Scalar scalar() {
        return new Scalar(WorkflowDataType.NUMBER, false, NORMAL, List.of());
    }

    private static ObjectShape object(Map<String, Property> properties) {
        return new ObjectShape(false, NORMAL, List.of(), properties);
    }

    private static String fact(int number) {
        return "sha256:" + String.format("%064x", number);
    }

    private static Map<?, ?> canonicalProperties(ObjectShape shape) {
        return (Map<?, ?>) WorkflowValueShape.canonicalValue(shape).get("properties");
    }

    private static void invalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("raw-secret");
    }

    private static void limit(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(WorkflowDataContractException.class,
                error -> assertThat(error.code()).isEqualTo("WORKFLOW_DATA_CONTRACT_LIMIT"));
    }
}
