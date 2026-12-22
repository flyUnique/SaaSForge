package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.graph.WorkflowDataClassification;
import io.saasforge.workflow.core.graph.WorkflowDataContractException;
import io.saasforge.workflow.core.graph.WorkflowDataLimits;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.graph.WorkflowValueShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ListShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowLoopReducerContractTest {
    private static final Protection NORMAL = new Protection(WorkflowDataClassification.NORMAL, true, true);
    private static final String HASH = "sha256:" + "a".repeat(64);

    @Test
    void acceptsIndependentExactDeclarationsIncludingEmptyNodeOutputsAndStaticGraphKeys() {
        ObjectShape output = object(Map.of("amount", new Property(true, scalar(false))));
        var first = contract(" first ", "版本:1", HASH, output, iteration(Map.of()), WorkflowDataLimits.startInput());
        ObjectShape accepted = iteration(Map.of(
                "body:核对", new Property(false, object(Map.of("amount", new Property(true, scalar(false))))),
                "other-node", new Property(false, object(Map.of()))));
        var second = contract("second", "v2", "sha256:" + "b".repeat(64), object(Map.of()), accepted,
                WorkflowDataLimits.nativeMaximums());
        assertThat(first.reducerKey()).isEqualTo(" first ");
        assertThat(first.declarationVersion()).isEqualTo("版本:1");
        assertThat(first.contentHash()).isEqualTo(HASH);
        assertThat(first.outputShape()).isSameAs(output);
        assertThat(first.limits()).isEqualTo(new WorkflowDataLimits(32768, 8, 512, 4096, 128));
        assertThat(second).isNotEqualTo(first);
        assertThat(second.acceptedIterationShape()).isSameAs(accepted);
        assertThat(((ObjectShape) accepted.properties().get("nodeOutputs").shape()).properties())
                .containsOnlyKeys("body:核对", "other-node");
    }

    @Test
    void rejectsEveryNullComponentWithoutEchoingAuthoredMetadata() {
        ObjectShape output = object(Map.of());
        ObjectShape accepted = iteration(Map.of());
        invalid(() -> contract(null, "v1", HASH, output, accepted, WorkflowDataLimits.startInput()));
        invalid(() -> contract("raw-secret", null, HASH, output, accepted, WorkflowDataLimits.startInput()));
        invalid(() -> contract("raw-secret", "v1", null, output, accepted, WorkflowDataLimits.startInput()));
        invalid(() -> contract("raw-secret", "v1", HASH, null, accepted, WorkflowDataLimits.startInput()));
        invalid(() -> contract("raw-secret", "v1", HASH, output, null, WorkflowDataLimits.startInput()));
        invalid(() -> contract("raw-secret", "v1", HASH, output, accepted, null));
    }

    @Test
    void textUsesExactUtf8BoundariesAndHashUsesOnlyLowercaseSha256() {
        ObjectShape output = object(Map.of());
        ObjectShape accepted = iteration(Map.of());
        for (String text : List.of("x".repeat(256), "中".repeat(85) + "x", " v1 ")) {
            var declaration = contract(text, text, HASH, output, accepted, WorkflowDataLimits.startInput());
            assertThat(declaration.reducerKey()).isEqualTo(text);
            assertThat(declaration.declarationVersion()).isEqualTo(text);
        }
        for (String text : List.of("", " \t\n", "x".repeat(257), "中".repeat(86), "\uD800", "\uDC00")) {
            invalid(() -> contract(text, "v1", HASH, output, accepted, WorkflowDataLimits.startInput()));
            invalid(() -> contract("raw-secret", text, HASH, output, accepted, WorkflowDataLimits.startInput()));
        }
        for (String hash : List.of("raw-secret", "sha256:" + "A".repeat(64), "sha256:" + "a".repeat(63),
                "sha256:" + "a".repeat(65), HASH + "\n", " " + HASH, "SHA256:" + "a".repeat(64))) {
            invalid(() -> contract("raw-secret", "v1", hash, output, accepted, WorkflowDataLimits.startInput()));
        }
    }

    @Test
    void bothRootsMustBeNonnullableObjects() {
        ObjectShape nullableOutput = new ObjectShape(true, NORMAL, List.of(), Map.of());
        ObjectShape accepted = iteration(Map.of());
        ObjectShape nullableIteration = new ObjectShape(true, NORMAL, List.of(), accepted.properties());
        invalid(() -> declaration(nullableOutput, accepted));
        invalid(() -> declaration(object(Map.of()), nullableIteration));
        // Scalar/list roots cannot be supplied to the typed ObjectShape constructor parameters.
    }

    @Test
    void acceptedIterationRequiresExactlyTheTwoNamedRequiredProperties() {
        ObjectShape output = object(Map.of());
        Map<String, Property> properties = iteration(Map.of()).properties();
        for (String missing : List.of("iterationNo", "nodeOutputs")) {
            Map<String, Property> changed = new LinkedHashMap<>(properties);
            changed.remove(missing);
            invalid(() -> declaration(output, object(changed)));
        }
        Map<String, Property> extra = new LinkedHashMap<>(properties);
        extra.put("raw-secret", new Property(false, scalar(false)));
        invalid(() -> declaration(output, object(extra)));
        for (String optional : properties.keySet()) {
            Map<String, Property> changed = new LinkedHashMap<>(properties);
            changed.put(optional, new Property(false, properties.get(optional).shape()));
            invalid(() -> declaration(output, object(changed)));
        }
        invalid(() -> declaration(output, object(Map.of())));
    }

    @Test
    void iterationNumberMustBeNonnullableNumberAndNodeOutputsMustBeNonnullableMap() {
        for (WorkflowValueShape wrongNumber : List.of(scalar(true),
                new Scalar(WorkflowDataType.STRING, false, NORMAL, List.of()),
                new Scalar(WorkflowDataType.BOOLEAN, false, NORMAL, List.of()),
                object(Map.of()), new ListShape(false, NORMAL, List.of(), 0, 1, scalar(false)))) {
            invalid(() -> declaration(object(Map.of()), object(Map.of(
                    "iterationNo", new Property(true, wrongNumber),
                    "nodeOutputs", new Property(true, object(Map.of()))))));
        }
        for (WorkflowValueShape wrongMap : List.of(scalar(false),
                new ObjectShape(true, NORMAL, List.of(), Map.of()),
                new ListShape(false, NORMAL, List.of(), 0, 1, object(Map.of())))) {
            invalid(() -> declaration(object(Map.of()), object(Map.of(
                    "iterationNo", new Property(true, scalar(false)),
                    "nodeOutputs", new Property(true, wrongMap)))));
        }
    }

    @Test
    void nodeOutputsMembersAreOptionalNonnullableActualOutputObjects() {
        invalid(() -> declaration(object(Map.of()), iteration(Map.of("body", new Property(true, object(Map.of()))))));
        for (WorkflowValueShape wrongBody : List.of(scalar(false), scalar(true),
                new ObjectShape(true, NORMAL, List.of(), Map.of()),
                new ListShape(false, NORMAL, List.of(), 0, 1, object(Map.of())))) {
            invalid(() -> declaration(object(Map.of()), iteration(Map.of("body", new Property(false, wrongBody)))));
        }
        // Required or nullable leaves inside an actual node's outputRefs remain legal.
        var accepted = iteration(Map.of("body", new Property(false,
                object(Map.of("amount", new Property(true, scalar(true)))))));
        assertThat(declaration(object(Map.of()), accepted).acceptedIterationShape()).isSameAs(accepted);
    }

    @Test
    void noShapePositionMayImportCallerOrProducerSourceFacts() {
        Scalar sourcedLeaf = new Scalar(WorkflowDataType.NUMBER, false, NORMAL, List.of(HASH));
        ObjectShape sourcedObject = new ObjectShape(false, NORMAL, List.of(HASH), Map.of());
        ListShape sourcedList = new ListShape(false, NORMAL, List.of(HASH), 0, 1, scalar(false));
        for (WorkflowValueShape sourced : List.of(sourcedLeaf, sourcedObject, sourcedList,
                new ListShape(false, NORMAL, List.of(), 0, 1, sourcedLeaf),
                new ListShape(false, NORMAL, List.of(), 0, 1, sourcedObject))) {
            invalid(() -> declaration(object(Map.of("nested", new Property(false, sourced))), iteration(Map.of())));
            ObjectShape body = object(Map.of("nested", new Property(false, sourced)));
            invalid(() -> declaration(object(Map.of()), iteration(Map.of("body:核对", new Property(false, body)))));
        }
        invalid(() -> declaration(sourcedObject, iteration(Map.of())));
        ObjectShape accepted = iteration(Map.of());
        invalid(() -> declaration(object(Map.of()), new ObjectShape(false, NORMAL, List.of(HASH), accepted.properties())));
        invalid(() -> declaration(object(Map.of()), object(Map.of(
                "iterationNo", new Property(true, sourcedLeaf), "nodeOutputs", new Property(true, object(Map.of()))))));
        invalid(() -> declaration(object(Map.of()), object(Map.of(
                "iterationNo", new Property(true, scalar(false)), "nodeOutputs", new Property(true, sourcedObject)))));
        invalid(() -> declaration(object(Map.of()), iteration(Map.of("body", new Property(false, sourcedObject)))));
    }

    @Test
    void rootProjectionBudgetsRemainTheExistingFixedLimitNotAParallelError() {
        Map<String, Property> fields = new LinkedHashMap<>();
        IntStream.range(0, 64).forEach(index -> fields.put("field" + index, new Property(false, scalar(false))));
        assertThat(declaration(object(fields), iteration(Map.of())).outputShape().properties()).hasSize(64);
        fields.put("extra", new Property(false, scalar(false)));
        limit(() -> declaration(object(fields), iteration(Map.of())));
        // iterationNo consumes one projected leaf; optional body members do not waive the root budget.
        fields.remove("extra");
        limit(() -> declaration(object(Map.of()), iteration(Map.of("body", new Property(false, object(fields))))));
        fields.remove("field63");
        assertThat(declaration(object(Map.of()), iteration(Map.of("body", new Property(false, object(fields))))))
                .isNotNull();
    }

    @Test
    void sourceFreeProtectionLabelsAndRawEngineKeyCollisionsStayUnchanged() {
        Protection restricted = new Protection(WorkflowDataClassification.RESTRICTED, false, false);
        Scalar raw = new Scalar(WorkflowDataType.STRING, true, restricted, List.of());
        Map<String, Property> properties = new LinkedHashMap<>();
        for (String key : List.of("loopOutputStrategy", "loopNodeKey", "reducerKey", "iterationCount", "reducedAt")) {
            properties.put(key, new Property(false, raw));
        }
        ObjectShape output = new ObjectShape(false, restricted, List.of(), properties);
        ObjectShape accepted = iteration(Map.of("body:核对", new Property(false, output)));
        var declaration = declaration(output, accepted);
        properties.clear();
        assertThat(declaration.outputShape()).isSameAs(output);
        assertThat(declaration.outputShape().properties()).hasSize(5);
        assertThat(declaration.outputShape().properties().get("iterationCount")).isEqualTo(new Property(false, raw));
        assertThat(declaration.outputShape().protection()).isEqualTo(restricted);
        assertThat(declaration.acceptedIterationShape()).isSameAs(accepted);
        assertThatThrownBy(() -> declaration.outputShape().properties().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    private static WorkflowLoopReducerContract declaration(ObjectShape output, ObjectShape accepted) {
        return contract("reducer", "v1", HASH, output, accepted, WorkflowDataLimits.startInput());
    }

    private static WorkflowLoopReducerContract contract(String key, String version, String hash,
            ObjectShape output, ObjectShape accepted, WorkflowDataLimits limits) {
        return new WorkflowLoopReducerContract(key, version, hash, output, accepted, limits);
    }

    private static ObjectShape iteration(Map<String, Property> bodyNodes) {
        return object(Map.of("iterationNo", new Property(true, scalar(false)),
                "nodeOutputs", new Property(true, object(bodyNodes))));
    }

    private static ObjectShape object(Map<String, Property> properties) {
        return new ObjectShape(false, NORMAL, List.of(), properties);
    }

    private static Scalar scalar(boolean nullable) {
        return new Scalar(WorkflowDataType.NUMBER, nullable, NORMAL, List.of());
    }

    private static void invalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid workflow loop reducer contract").hasNoCause();
    }

    private static void limit(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(WorkflowDataContractException.class,
                error -> assertThat(error.code()).isEqualTo("WORKFLOW_DATA_CONTRACT_LIMIT"));
    }
}
