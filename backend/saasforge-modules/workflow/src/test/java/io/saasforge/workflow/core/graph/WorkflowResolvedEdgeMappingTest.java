package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.graph.WorkflowDataContractDerivation.Kind;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.port.graph.WorkflowNodeDataContractProvider;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowResolvedEdgeMappingTest {
    private static final String AUTHOR = "sha256:" + "a".repeat(64);
    private static final String FACT = "sha256:" + "b".repeat(64);
    private static final WorkflowTemplateContentHasher HASHER = new WorkflowTemplateContentHasher();
    private static final WorkflowDataContractOwner OWNER = new WorkflowDataContractOwner(11L, null, "flow", 1, null);
    private static final Protection NORMAL = new Protection(WorkflowDataClassification.NORMAL, true, true);
    private static final Protection PERSONAL = new Protection(WorkflowDataClassification.PERSONAL, true, true);
    private static final Protection SECRET = new Protection(WorkflowDataClassification.RESTRICTED, false, false);

    @Test
    void everyAuthorRequiredSourceRequiredNullableCombinationPreservesSourceAndDerivesOnlyAliasRoot() {
        for (boolean authorRequired : List.of(false, true)) for (boolean sourceRequired : List.of(false, true)) for (boolean sourceNullable : List.of(false, true)) {
            ObjectShape source = object(Map.of("x", new Property(sourceRequired, new Scalar(WorkflowDataType.NUMBER, sourceNullable, NORMAL, List.of()))));
            var authors = WorkflowInputMappingRules.parseAuthorEntries(mapping("copy", "$.x", authorRequired));
            ObjectShape target = WorkflowInputMappingRules.aliasShape(source, authors);
            assertThat(target.properties().get("copy").required()).isEqualTo(authorRequired);
            assertThat(target.properties().get("copy").shape().nullable()).isEqualTo(!(authorRequired && sourceRequired && !sourceNullable));
            var compiled = WorkflowInputMappingRules.compileSchemas(authors, WorkflowInputMappingRules.tree(source, target, authors));
            assertThat(compiled.entries()).hasSize(1);
            assertThat(compiled.entries().getFirst().sourceNullable()).isEqualTo(sourceNullable);
            assertThat(compiled.entries().getFirst().targetNullable()).isEqualTo(!(authorRequired && sourceRequired && !sourceNullable));
        }
    }

    @Test
    void objectAndChildSelectorsAreIndependentAndDoNotRequireMappingsForCopiedRequiredDescendants() {
        Scalar amount = new Scalar(WorkflowDataType.NUMBER, false, NORMAL, List.of());
        ObjectShape details = new ObjectShape(false, PERSONAL, List.of(FACT), Map.of("amount", new Property(true, amount),
                "items", new Property(false, new WorkflowValueShape.ListShape(true, NORMAL, List.of(), 1, 7, amount))));
        ObjectShape source = new ObjectShape(false, NORMAL, List.of(AUTHOR), Map.of("details", new Property(true, details)));
        var authors = WorkflowInputMappingRules.parseAuthorEntries(Map.of("whole", Map.of("source", "$.details", "required", true),
                "nested.amount", Map.of("source", "$.details.amount", "required", false)));
        ObjectShape target = WorkflowInputMappingRules.aliasShape(source, authors);
        ObjectShape whole = (ObjectShape) target.properties().get("whole").shape();
        assertThat(whole.properties()).isEqualTo(details.properties());
        assertThat(whole.protection()).isEqualTo(PERSONAL);
        assertThat(whole.sourceFactIds()).containsExactly(AUTHOR, FACT);
        ObjectShape parent = (ObjectShape) target.properties().get("nested").shape();
        assertThat(parent.protection()).isEqualTo(NORMAL);
        assertThat(parent.sourceFactIds()).isEmpty();
        assertThat(target.properties().get("nested").required()).isFalse();
        assertThat(parent.properties().get("amount").shape().sourceFactIds()).containsExactly(AUTHOR, FACT);
        assertThat(WorkflowInputMappingRules.compileSchemas(authors, WorkflowInputMappingRules.tree(source, target, authors)).entries()).hasSize(2);
        assertThatThrownBy(() -> WorkflowInputMappingRules.tree(source, object(Map.of()), authors)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullableAncestorMaterializesDetachedProtectionOriginsAndNullableWithoutChangingChildren() {
        ObjectShape nested = new ObjectShape(true, PERSONAL, List.of(FACT), Map.of("value", new Property(true,
                new Scalar(WorkflowDataType.STRING, false, NORMAL, List.of()))));
        ObjectShape root = object(Map.of("parent", new Property(true, nested)));
        var authors = WorkflowInputMappingRules.parseAuthorEntries(mapping("copy", "$.parent.value", true));
        ObjectShape target = WorkflowInputMappingRules.aliasShape(root, authors);
        var copied = target.properties().get("copy");
        assertThat(copied.required()).isTrue(); assertThat(copied.shape().nullable()).isTrue();
        assertThat(copied.shape().protection()).isEqualTo(PERSONAL);
        assertThat(copied.shape().sourceFactIds()).containsExactly(FACT);
        assertThat(WorkflowInputMappingRules.compileSchemas(authors, WorkflowInputMappingRules.tree(root, target, authors)).entries().getFirst().sourceNullable()).isTrue();
    }

    @Test
    void rootAndWholeSubtreeSelectionsFoldHiddenPropertiesAndListItemsButNotUnrelatedSiblings() {
        ObjectShape hidden = object(Map.of("body:check", new Property(true, new Scalar(WorkflowDataType.STRING, false, SECRET, List.of()))));
        assertThat(WorkflowValueShapeProjection.scalarFields(hidden)).isEmpty();
        assertThat(WorkflowValueShapeProjection.subtreeProtection(hidden)).isEqualTo(SECRET);
        assertThatThrownBy(() -> WorkflowValueShapeProjection.mappingField(hidden, "$" )).isInstanceOf(IllegalArgumentException.class);
        for (WorkflowValueShape protectedValue : List.of(hidden, new WorkflowValueShape.ListShape(false, NORMAL, List.of(), 0, 4,
                new Scalar(WorkflowDataType.STRING, false, SECRET, List.of())))) {
            ObjectShape source = object(Map.of("safe", new Property(true, new Scalar(WorkflowDataType.NUMBER, false, NORMAL, List.of())),
                    "protected", new Property(true, protectedValue)));
            for (String selector : List.of("$", "$.protected")) {
                var authors = WorkflowInputMappingRules.parseAuthorEntries(mapping("copy", selector, true));
                ObjectShape target = WorkflowInputMappingRules.aliasShape(source, authors);
                assertThatThrownBy(() -> WorkflowInputMappingRules.compileSchemas(authors, WorkflowInputMappingRules.tree(source, target, authors)))
                        .isInstanceOf(WorkflowEdgeInputMappingValidationException.class).satisfies(error -> assertThat(
                                ((WorkflowEdgeInputMappingValidationException) error).problems()).extracting("code").contains("WORKFLOW_INPUT_MAPPING_SOURCE_NOT_EXPOSABLE"));
            }
            var safe = WorkflowInputMappingRules.parseAuthorEntries(mapping("copy", "$.safe", true));
            assertThat(WorkflowInputMappingRules.compileSchemas(safe, WorkflowInputMappingRules.tree(source, WorkflowInputMappingRules.aliasShape(source, safe), safe)).entries()).hasSize(1);
        }
        ObjectShape readOnly = object(Map.of("x", new Property(true, new Scalar(WorkflowDataType.NUMBER, false,
                new Protection(WorkflowDataClassification.NORMAL, true, false), List.of()))));
        var rootAuthors = WorkflowInputMappingRules.parseAuthorEntries(mapping("copy", "$", true));
        assertThatThrownBy(() -> WorkflowInputMappingRules.compileSchemas(rootAuthors,
                WorkflowInputMappingRules.tree(readOnly, WorkflowInputMappingRules.aliasShape(readOnly, rootAuthors), rootAuthors)))
                .isInstanceOf(WorkflowEdgeInputMappingValidationException.class).satisfies(error -> assertThat(
                        ((WorkflowEdgeInputMappingValidationException) error).problems()).extracting("code").contains("WORKFLOW_INPUT_MAPPING_TARGET_NOT_WRITABLE"));
        assertThat(WorkflowInputMappingRules.compileSchemas(rootAuthors,
                WorkflowInputMappingRules.tree(object(Map.of()), WorkflowInputMappingRules.aliasShape(object(Map.of()), rootAuthors), rootAuthors)).entries().getFirst().sourceType())
                .isEqualTo(WorkflowDataType.OBJECT);
    }

    @Test
    void unknownSourcesAndOverlappingAliasesUseTheExistingDiagnostics() {
        var authors = WorkflowInputMappingRules.parseAuthorEntries(mapping("copy", "$.missing", true));
        assertThatThrownBy(() -> WorkflowInputMappingRules.aliasShape(object(Map.of()), authors))
                .isInstanceOf(WorkflowEdgeInputMappingValidationException.class).satisfies(error -> assertThat(
                        ((WorkflowEdgeInputMappingValidationException) error).problems()).extracting("code").containsExactly("WORKFLOW_INPUT_MAPPING_SOURCE_PATH_UNKNOWN"));
        assertThatThrownBy(() -> WorkflowInputMappingRules.parseAuthorEntries(Map.of("a", Map.of("source", "$", "required", true),
                "a.b", Map.of("source", "$", "required", true)))).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
    }

    @Test
    void newGraphBoundPathChecksExactMappingDerivationAndPassthroughWithoutAnyProviderLookup() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowNodeDataContractProvider provider = request -> { calls.incrementAndGet(); return Optional.empty(); };
        var compiler = new WorkflowEdgeInputMappingCompiler(List.of(provider));
        ObjectShape source = object(Map.of("x", new Property(true, new Scalar(WorkflowDataType.NUMBER, false, NORMAL, List.of()))));
        WorkflowGraphEdge edge = new WorkflowGraphEdge("e", "source", "success", "target", mapping("copy", "$.x", true));
        var authors = WorkflowInputMappingRules.parseAuthorEntries(edge.inputMapping());
        ObjectShape target = WorkflowInputMappingRules.aliasShape(source, authors);
        var from = snapshot("port:6:source:7:success", source, WorkflowDataLimits.startInput(), Kind.PRODUCER, List.of(), null, null);
        var to = snapshot("arrival:1:e", target, WorkflowDataLimits.nativeMaximums(), Kind.MAPPING, List.of(from.contractKey()), "e", edge.inputMapping());
        var view = new WorkflowResolvedEdgeContracts(OWNER, AUTHOR, edge, from, to);
        assertThat(compiler.compile(edge, view).entries()).hasSize(1);
        var changed = new WorkflowGraphEdge("e", "source", "success", "target", mapping("copy", "$.x", false));
        assertThatThrownBy(() -> compiler.compile(changed, view)).isInstanceOf(IllegalArgumentException.class);
        var wrong = snapshot("arrival:1:e", target, WorkflowDataLimits.nativeMaximums(), Kind.MAPPING, List.of("in:6:source"), "e", edge.inputMapping());
        assertThatThrownBy(() -> compiler.compile(edge, new WorkflowResolvedEdgeContracts(OWNER, AUTHOR, edge, from, wrong))).isInstanceOf(IllegalArgumentException.class);
        WorkflowGraphEdge empty = new WorkflowGraphEdge("e", "source", "success", "target", Map.of());
        var pass = snapshot("arrival:1:e", source, from.limits(), Kind.PASSTHROUGH, List.of(from.contractKey()), null, null);
        assertThat(compiler.compile(empty, new WorkflowResolvedEdgeContracts(OWNER, AUTHOR, empty, from, pass)).mode()).isEqualTo(WorkflowEdgeInputMapping.Mode.PASSTHROUGH);
        assertThatThrownBy(() -> compiler.compile(empty, new WorkflowResolvedEdgeContracts(OWNER, AUTHOR, empty, from, to))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowResolvedEdgeContracts(OWNER, AUTHOR, edge, from,
                snapshot("in:6:target", source, from.limits(), Kind.PASSTHROUGH, List.of(), null, null))).isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).hasValue(0);
    }

    private static WorkflowDataContractSnapshot snapshot(String key, ObjectShape shape, WorkflowDataLimits limits, Kind kind,
            List<String> references, String edge, Map<String, Object> mapping) {
        return new WorkflowDataContractSnapshot(new WorkflowDataContractSnapshot.VersionInput(AUTHOR, key, shape, limits,
                new WorkflowDataContractSources.Catalog(Map.of(), Map.of(), Map.of()),
                new WorkflowDataContractDerivation(kind, references, List.of(), edge), mapping), HASHER);
    }

    private static ObjectShape object(Map<String, Property> properties) { return new ObjectShape(false, NORMAL, List.of(), properties); }
    private static Map<String, Object> mapping(String target, String source, boolean required) {
        return Map.of(target, Map.of("source", source, "required", required));
    }
}
