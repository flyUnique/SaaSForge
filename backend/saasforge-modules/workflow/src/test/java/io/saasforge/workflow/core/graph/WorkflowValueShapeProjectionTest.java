package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.graph.WorkflowValueShape.ListShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowValueShapeProjectionTest {
    private static final Protection NORMAL = new Protection(WorkflowDataClassification.NORMAL, true, true);

    @Test
    void intermediateNullableProtectedObjectPreservesRestrictionsOnItsPublicLeaf() {
        Protection restricted = new Protection(WorkflowDataClassification.RESTRICTED, false, false);
        var details = object(true, restricted, Map.of("amount", new Property(true, scalar(false, NORMAL))));
        var root = object(false, NORMAL, Map.of("details", new Property(true, details)));
        assertThat(WorkflowValueShapeProjection.scalarFields(root)).containsExactly(
                field("details.amount", WorkflowDataType.NUMBER, null, false, true, restricted));
        assertThat(WorkflowValueShapeProjection.mappingField(root, "details")).contains(
                field("details", WorkflowDataType.OBJECT, null, true, true, restricted));
        assertThat(WorkflowValueShapeProjection.mappingField(root, "details.amount.value")).isEmpty();
    }

    @Test
    void independentlyFoldsOptionalAncestorsNullableAncestorsAndNullableLeaves() {
        var leaf = scalar(false, NORMAL);
        var root = object(false, NORMAL, Map.of(
                "optional", new Property(false, object(false, NORMAL, Map.of("amount", new Property(true, leaf)))),
                "nullable", new Property(true, object(true, NORMAL, Map.of("amount", new Property(true, leaf)))),
                "leaf", new Property(true, scalar(true, NORMAL))));
        assertThat(WorkflowValueShapeProjection.scalarFields(root)).containsExactly(
                field("leaf", WorkflowDataType.NUMBER, null, true, true, NORMAL),
                field("nullable.amount", WorkflowDataType.NUMBER, null, false, true, NORMAL),
                field("optional.amount", WorkflowDataType.NUMBER, null, false, false, NORMAL));
        assertThat(WorkflowValueShapeProjection.mappingField(root, "nullable.amount")).contains(
                field("nullable.amount", WorkflowDataType.NUMBER, null, false, true, NORMAL));
        assertThat(root.properties().get("nullable").shape().nullable()).isTrue();
        assertThat(((ObjectShape) root.properties().get("nullable").shape()).properties().get("amount").required()).isTrue();
        assertThat(leaf.nullable()).isFalse();
        assertThatThrownBy(() -> WorkflowValueShapeProjection.scalarFields(root).clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void combinesEveryClassificationRankAtAncestorLeafAndListItemWithoutFiltering() {
        for (WorkflowDataClassification ancestor : WorkflowDataClassification.values()) {
            for (WorkflowDataClassification child : WorkflowDataClassification.values()) {
                Protection a = new Protection(ancestor, false, true);
                Protection b = new Protection(child, true, false);
                WorkflowDataClassification maximum = ancestor.ordinal() >= child.ordinal() ? ancestor : child;
                var root = object(false, a, Map.of(
                        "scalar", new Property(true, scalar(false, b)),
                        "list", new Property(true, new ListShape(true, NORMAL, List.of(), 0, 4, scalar(false, b)))));
                Protection expected = new Protection(maximum, false, false);
                assertThat(WorkflowValueShapeProjection.scalarFields(root)).containsExactly(
                        field("list", WorkflowDataType.LIST, WorkflowDataType.NUMBER, true, true, expected),
                        field("scalar", WorkflowDataType.NUMBER, null, true, false, expected));
                assertThat(WorkflowValueShapeProjection.mappingField(root, "list")).contains(
                        field("list", WorkflowDataType.LIST, WorkflowDataType.NUMBER, true, true, expected));
            }
        }
    }

    @Test
    void selectedObjectFoldsProtectedDescendantsButUnselectedSiblingsDoNotTaintLeaves() {
        Protection restricted = new Protection(WorkflowDataClassification.RESTRICTED, false, false);
        var details = object(true, NORMAL, Map.of(
                "publicAmount", new Property(true, scalar(false, NORMAL)),
                "hidden", new Property(true, new ListShape(false, NORMAL, List.of(), 0, 1,
                        object(false, restricted, Map.of())))));
        var root = object(false, NORMAL, Map.of("details", new Property(true, details)));
        assertThat(WorkflowValueShapeProjection.scalarFields(root)).containsExactly(
                field("details.publicAmount", WorkflowDataType.NUMBER, null, false, true, NORMAL));
        assertThat(WorkflowValueShapeProjection.mappingField(root, "details")).contains(
                field("details", WorkflowDataType.OBJECT, null, true, true, restricted));
        assertThat(WorkflowValueShapeProjection.mappingField(root, "details.publicAmount")).contains(
                field("details.publicAmount", WorkflowDataType.NUMBER, null, false, true, NORMAL));
    }

    @Test
    void listAndGraphKeyBranchesRemainInTheTreeWithoutGuessedExpressionPaths() {
        var body = object(false, NORMAL, Map.of("amount", new Property(true, scalar(false, NORMAL))));
        var root = object(false, NORMAL, Map.of(
                "scalars", new Property(true, new ListShape(false, NORMAL, List.of(), 0, 2, scalar(false, NORMAL))),
                "nullableItems", new Property(true, new ListShape(false, NORMAL, List.of(), 0, 2, scalar(true, NORMAL))),
                "objects", new Property(true, new ListShape(false, NORMAL, List.of(), 0, 2, body)),
                "lists", new Property(true, new ListShape(false, NORMAL, List.of(), 0, 2,
                        new ListShape(false, NORMAL, List.of(), 0, 2, scalar(false, NORMAL)))),
                "nodeOutputs", new Property(true, object(false, NORMAL, Map.of("body:check", new Property(true, body))))));
        assertThat(WorkflowValueShapeProjection.scalarFields(root)).containsExactly(
                field("scalars", WorkflowDataType.LIST, WorkflowDataType.NUMBER, true, false, NORMAL));
        assertThat(root.properties()).hasSize(5);
        assertThat(WorkflowValueShapeProjection.mappingField(root, "objects").orElseThrow().elementType())
                .isEqualTo(WorkflowDataType.OBJECT);
        assertThat(WorkflowValueShapeProjection.mappingField(root, "lists").orElseThrow().elementType())
                .isEqualTo(WorkflowDataType.LIST);
        assertThat(WorkflowValueShapeProjection.mappingField(root, "nullableItems").orElseThrow().elementType())
                .isEqualTo(WorkflowDataType.NUMBER);
        for (String absent : List.of("missing", "objects.amount", "scalars.amount")) {
            assertThat(WorkflowValueShapeProjection.mappingField(root, absent)).isEmpty();
        }
        for (String malformed : new String[]{null, "$", "nodeOutputs.body:check.amount", "scalars[0]", "a..b", "__proto__", " x"}) {
            assertThatThrownBy(() -> WorkflowValueShapeProjection.mappingField(root, malformed))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("body:check");
        }
    }

    @Test
    void objectAndChildMappingDescriptorsRemainSeparateFromTheOldNonoverlappingSchema() {
        var root = object(false, NORMAL, Map.of("details", new Property(true,
                object(false, NORMAL, Map.of("amount", new Property(true, scalar(false, NORMAL)))))));
        var parent = WorkflowValueShapeProjection.mappingField(root, "details").orElseThrow();
        var child = WorkflowValueShapeProjection.mappingField(root, "details.amount").orElseThrow();
        assertThat(parent.type()).isEqualTo(WorkflowDataType.OBJECT);
        assertThat(child.type()).isEqualTo(WorkflowDataType.NUMBER);
        assertThat(WorkflowValueShapeProjection.scalarFields(root)).containsExactly(child);
        assertThatThrownBy(() -> new WorkflowDataSchema("contract", "v1", WorkflowDataClassification.NORMAL,
                true, List.of(parent, child)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Scalar scalar(boolean nullable, Protection protection) {
        return new Scalar(WorkflowDataType.NUMBER, nullable, protection, List.of());
    }

    private static ObjectShape object(boolean nullable, Protection protection, Map<String, Property> properties) {
        return new ObjectShape(nullable, protection, List.of(), properties);
    }

    private static WorkflowDataField field(String path, WorkflowDataType type, WorkflowDataType elementType,
            boolean required, boolean nullable, Protection protection) {
        return new WorkflowDataField(path, type, elementType, required, nullable,
                protection.classification(), protection.exposable(), protection.writable());
    }
}
