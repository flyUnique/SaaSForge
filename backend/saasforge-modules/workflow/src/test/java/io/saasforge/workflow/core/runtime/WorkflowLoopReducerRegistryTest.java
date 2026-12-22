package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.graph.WorkflowDataClassification;
import io.saasforge.workflow.core.graph.WorkflowDataContractException;
import io.saasforge.workflow.core.graph.WorkflowDataLimits;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ListShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Protection;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowLoopReducerRegistryTest {
    private static final Protection NORMAL = new Protection(WorkflowDataClassification.NORMAL, true, true);
    private static final String HASH = "sha256:" + "a".repeat(64);
    private static final String PROTECTION_JSON = "{\"classification\":\"NORMAL\",\"exposable\":true,\"writable\":true}";
    private static final String EMPTY_OBJECT_JSON = "{\"kind\":\"OBJECT\",\"nullable\":false,\"properties\":{},\"protection\":"
            + PROTECTION_JSON + ",\"sourceFactIds\":[]}";
    private static final String NUMBER_JSON = "{\"kind\":\"SCALAR\",\"nullable\":false,\"protection\":"
            + PROTECTION_JSON + ",\"sourceFactIds\":[],\"type\":\"NUMBER\"}";

    @Test
    void rejectsMissingDeclarationsBeforeInvokingReducer() {
        TestReducer undeclared = new TestReducer(Optional::empty);
        configurationFailure(() -> WorkflowLoopReducerRegistry.from(Map.of("reducer",
                undeclared)));
        assertThat(undeclared.reduceCalls).hasValue(0);
    }

    @Test
    void exposesOnlySortedImmutableReducerKeys() {
        WorkflowLoopReducerRegistry registry = WorkflowLoopReducerRegistry.from(Map.of("z-last",
                TestWorkflowLoopReducers.declared("z-last", context -> Map.of("value", "last")),
                "a-first",
                TestWorkflowLoopReducers.declared("a-first", context -> Map.of("value", "first"))));

        assertThat(registry.keys()).containsExactly("a-first", "z-last");
        assertThat(registry.keys()).isUnmodifiable();
        assertThat(WorkflowLoopReducerRegistry.empty().keys()).isEmpty();
    }

    @Test
    void emptyFactoriesShareTheSingletonAndUnknownKeysStayAbsent() {
        assertThat(WorkflowLoopReducerRegistry.from(Map.of())).isSameAs(WorkflowLoopReducerRegistry.empty());
        assertThat(WorkflowLoopReducerRegistry.empty()).isSameAs(WorkflowLoopReducerRegistry.empty());
        assertThat(WorkflowLoopReducerRegistry.empty().find("missing")).isEmpty();
        assertThat(WorkflowLoopReducerRegistry.from(Map.of("present",
                TestWorkflowLoopReducers.declared("present", context -> Map.of()))).find("missing")).isEmpty();
    }

    @Test
    void preservesExistingNullAndBlankValidation() {
        assertThatThrownBy(() -> WorkflowLoopReducerRegistry.from(null))
                .isInstanceOf(NullPointerException.class).hasMessage("reducers must not be null");
        for (String key : new String[]{null, "", " ", "\t\n"}) {
            Map<String, WorkflowLoopReducer> registrations = new LinkedHashMap<>();
            registrations.put(key, TestWorkflowLoopReducers.declared("valid", context -> Map.of()));
            assertThatThrownBy(() -> WorkflowLoopReducerRegistry.from(registrations))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("reducerKey must not be blank");
            assertThatThrownBy(() -> WorkflowLoopReducerRegistry.empty().find(key))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("reducerKey must not be blank");
        }
        Map<String, WorkflowLoopReducer> registrations = new LinkedHashMap<>();
        registrations.put("valid", null);
        assertThatThrownBy(() -> WorkflowLoopReducerRegistry.from(registrations))
                .isInstanceOf(NullPointerException.class).hasMessage("reducer must not be null");
    }


    @Test
    void copiesTheSourceMapAndKeepsTheOriginalReducerObject() {
        WorkflowLoopReducer original = TestWorkflowLoopReducers.declared("reducer", context -> Map.of("value", "original"));
        WorkflowLoopReducer replacement = TestWorkflowLoopReducers.declared("reducer", context -> Map.of("value", "replacement"));
        Map<String, WorkflowLoopReducer> source = new LinkedHashMap<>();
        source.put("reducer", original);
        var registry = WorkflowLoopReducerRegistry.from(source);
        var keys = registry.keys();
        source.put("reducer", replacement);
        source.put("added", replacement);
        source.clear();
        assertThat(registry.find("reducer")).containsSame(original);
        assertThat(registry.find("added")).isEmpty();
        assertThat(keys).containsExactly("reducer").isUnmodifiable();
    }

    @Test
    void lambdaInvocationKeepsContextAndRawResultIdentityWithoutEagerExecution() {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<WorkflowLoopReduceContext> received = new AtomicReference<>();
        Map<String, Object> result = new LinkedHashMap<>(Map.of("value", "raw"));
        WorkflowLoopReducer reducer = TestWorkflowLoopReducers.declared("reducer", context -> {
            calls.incrementAndGet();
            received.set(context);
            return result;
        });
        var registry = WorkflowLoopReducerRegistry.from(Map.of("reducer",
                reducer));
        assertThat(registry.find("reducer")).containsSame(reducer);
        assertThat(calls).hasValue(0);
        var context = context();
        assertThat(registry.find("reducer").orElseThrow().reduce(context)).isSameAs(result);
        assertThat(received.get()).isSameAs(context);
        assertThat(calls).hasValue(1);
    }

    @Test
    void directInvocationKeepsReducerExceptionAndNullResultUnchanged() {
        RuntimeException failure = new IllegalStateException("original reducer failure");
        WorkflowLoopReducer throwing = TestWorkflowLoopReducers.declared("throwing", context -> { throw failure; });
        var registry = WorkflowLoopReducerRegistry.from(Map.of("throwing",
                throwing,
                "nullable",
                TestWorkflowLoopReducers.declared("nullable", context -> null)));
        assertThatThrownBy(() -> registry.find("throwing").orElseThrow().reduce(context())).isSameAs(failure);
        assertThat(registry.find("nullable").orElseThrow().reduce(context())).isNull();
    }


    @Test
    void freezesOneDeclarationWithIndependentShapeDigestsAndInvokesTheSameObjectOnlyOnDemand() throws Exception {
        var declaration = declaration(object(Map.of()), iteration(Map.of()));
        TestReducer reducer = new TestReducer(() -> Optional.of(declaration));
        var registry = WorkflowLoopReducerRegistry.from(Map.of("reducer",
                reducer));
        var entry = registry.findDeclared("reducer").orElseThrow();
        assertThat(registry.find("reducer")).containsSame(reducer);
        assertThat(entry.reducer()).isSameAs(reducer);
        assertThat(entry.contract()).isSameAs(declaration);
        assertThat(entry.outputShapeDigest()).isEqualTo(independentDigest(EMPTY_OBJECT_JSON));
        String iterationJson = "{\"kind\":\"OBJECT\",\"nullable\":false,\"properties\":{\"iterationNo\":{\"required\":true,\"shape\":"
                + NUMBER_JSON + "},\"nodeOutputs\":{\"required\":true,\"shape\":" + EMPTY_OBJECT_JSON
                + "}},\"protection\":" + PROTECTION_JSON + ",\"sourceFactIds\":[]}";
        assertThat(entry.acceptedIterationShapeDigest()).isEqualTo(independentDigest(iterationJson));
        assertThat(registry.findDeclared("reducer")).containsSame(entry);
        assertThat(registry.findDeclared("missing")).isEmpty();
        assertThat(registry.keys()).containsExactly("reducer");
        assertThat(reducer.declarationCalls).hasValue(1);
        assertThat(reducer.reduceCalls).hasValue(0);
        var context = context();
        assertThat(entry.reducer().reduce(context)).isSameAs(reducer.result);
        assertThat(reducer.received.get()).isSameAs(context);
        assertThat(reducer.reduceCalls).hasValue(1);
        assertThat(reducer.declarationCalls).hasValue(1);
    }

    @Test
    void laterCallbackAndSourceMapChangesCannotRefreshAnExistingEntry() {
        var first = declaration(object(Map.of()), iteration(Map.of()));
        var next = new WorkflowLoopReducerContract("reducer", "v2", "sha256:" + "b".repeat(64),
                object(Map.of("changed", new Property(true, number(false)))), first.acceptedIterationShape(), first.limits());
        AtomicReference<WorkflowLoopReducerContract> current = new AtomicReference<>(first);
        TestReducer original = new TestReducer(() -> Optional.of(current.get()));
        Map<String, WorkflowLoopReducer> source = new LinkedHashMap<>(Map.of("reducer", original));
        var registry = WorkflowLoopReducerRegistry.from(source);
        var frozen = registry.findDeclared("reducer").orElseThrow();
        String firstOutputDigest = frozen.outputShapeDigest();
        current.set(next);
        source.put("reducer", TestWorkflowLoopReducers.declared("reducer", context -> Map.of()));
        source.clear();
        assertThat(registry.findDeclared("reducer")).containsSame(frozen);
        assertThat(frozen.contract()).isSameAs(first);
        assertThat(frozen.outputShapeDigest()).isEqualTo(firstOutputDigest);
        assertThat(registry.find("reducer")).containsSame(original);
        assertThat(original.declarationCalls).hasValue(1);
        var rebuilt = WorkflowLoopReducerRegistry.from(Map.of("reducer",
                original)).findDeclared("reducer").orElseThrow();
        assertThat(rebuilt).isNotSameAs(frozen);
        assertThat(rebuilt.reducer()).isSameAs(original);
        assertThat(rebuilt.contract()).isSameAs(next);
        assertThat(rebuilt.outputShapeDigest()).isNotEqualTo(firstOutputDigest);
        assertThat(frozen.contract()).isSameAs(first);
        assertThat(original.declarationCalls).hasValue(2);
        assertThat(original.reduceCalls).hasValue(0);
    }


    @Test
    void invalidOriginalMapInputsAreRejectedBeforeAnyDeclarationCallback() {
        TestReducer reducer = new TestReducer(Optional::empty);
        Map<String, WorkflowLoopReducer> source = new LinkedHashMap<>();
        source.put("valid", reducer);
        source.put("bad", null);
        assertThatThrownBy(() -> WorkflowLoopReducerRegistry.from(source))
                .isInstanceOf(NullPointerException.class).hasMessage("reducer must not be null");
        source.remove("bad");
        source.put(" ", reducer);
        assertThatThrownBy(() -> WorkflowLoopReducerRegistry.from(source))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("reducerKey must not be blank");
        assertThat(reducer.declarationCalls).hasValue(0);
        assertThat(reducer.reduceCalls).hasValue(0);
    }

    @Test
    void nullOptionalAndRuntimeCallbackFailuresAreFixedSafeRegistrationFailuresNotFallback() {
        List<Supplier<Optional<WorkflowLoopReducerContract>>> failures = List.of(
                () -> null,
                () -> { throw new IllegalStateException("raw-secret", new IllegalArgumentException("nested-secret")); },
                () -> { throw new WorkflowDataContractException(WorkflowDataContractException.Code.WORKFLOW_DATA_CONTRACT_LIMIT); },
                () -> Optional.of(new WorkflowLoopReducerContract("raw-secret", "", HASH,
                        object(Map.of()), iteration(Map.of()), WorkflowDataLimits.startInput())));
        for (Supplier<Optional<WorkflowLoopReducerContract>> failure : failures) {
            TestReducer reducer = new TestReducer(failure);
            configurationFailure(() -> WorkflowLoopReducerRegistry.from(Map.of("reducer",
                reducer)));
            assertThat(reducer.declarationCalls).hasValue(1);
            assertThat(reducer.reduceCalls).hasValue(0);
        }
    }

    @Test
    void everyErrorFromTheDeclarationCallbackPropagatesUnchanged() {
        for (Error failure : List.of(new AssertionError("extension error"), new LinkageError("linkage failure"))) {
            TestReducer reducer = new TestReducer(() -> { throw failure; });
            assertThatThrownBy(() -> WorkflowLoopReducerRegistry.from(Map.of("reducer",
                reducer))).isSameAs(failure);
            assertThat(reducer.declarationCalls).hasValue(1);
            assertThat(reducer.reduceCalls).hasValue(0);
        }
    }

    @Test
    void declarationKeyMustExactlyMatchRegistrationWithoutTrimOrCaseFolding() {
        var contract = declaration(object(Map.of()), iteration(Map.of()));
        for (String mismatch : List.of("other", " reducer ", "REDUCER")) {
            TestReducer reducer = new TestReducer(() -> Optional.of(contract));
            configurationFailure(() -> WorkflowLoopReducerRegistry.from(Map.of(mismatch,
                reducer)));
            assertThat(reducer.declarationCalls).hasValue(1);
            assertThat(reducer.reduceCalls).hasValue(0);
        }
        var exact = new WorkflowLoopReducerContract(" reducer ", " v1 ", HASH,
                contract.outputShape(), contract.acceptedIterationShape(), contract.limits());
        var registry = WorkflowLoopReducerRegistry.from(Map.of(" reducer ",
                new TestReducer(() -> Optional.of(exact))));
        assertThat(registry.findDeclared(" reducer ").orElseThrow().contract()).isSameAs(exact);
        assertThat(registry.findDeclared("reducer")).isEmpty();
    }

    @Test
    void shapeDigestsRetainSemanticChangesButExcludeDeclarationVersionContentHashAndLimits() {
        ObjectShape output = object(Map.of("amount", new Property(true, number(false))));
        ObjectShape accepted = iteration(Map.of("body", new Property(false, object(Map.of()))));
        var baselineContract = declaration(output, accepted);
        var baseline = entry(baselineContract);
        for (WorkflowLoopReducerContract metadataOnly : List.of(
                new WorkflowLoopReducerContract("reducer", "v2", HASH, output, accepted, baselineContract.limits()),
                new WorkflowLoopReducerContract("reducer", "v1", "sha256:" + "b".repeat(64), output, accepted, baselineContract.limits()),
                new WorkflowLoopReducerContract("reducer", "v1", HASH, output, accepted, WorkflowDataLimits.nativeMaximums()))) {
            var changed = entry(metadataOnly);
            assertThat(changed.contract()).isSameAs(metadataOnly).isNotEqualTo(baselineContract);
            assertThat(changed.outputShapeDigest()).isEqualTo(baseline.outputShapeDigest());
            assertThat(changed.acceptedIterationShapeDigest()).isEqualTo(baseline.acceptedIterationShapeDigest());
        }
        for (ObjectShape changedOutput : List.of(
                object(Map.of("renamed", new Property(true, number(false)))),
                object(Map.of("amount", new Property(false, number(false)))),
                object(Map.of("amount", new Property(true, number(true)))),
                object(Map.of("amount", new Property(true, new Scalar(WorkflowDataType.STRING, false, NORMAL, List.of())))),
                new ObjectShape(false, new Protection(WorkflowDataClassification.PERSONAL, true, true), List.of(), output.properties()),
                new ObjectShape(false, new Protection(WorkflowDataClassification.NORMAL, false, true), List.of(), output.properties()),
                new ObjectShape(false, new Protection(WorkflowDataClassification.NORMAL, true, false), List.of(), output.properties()))) {
            var changed = entry(declaration(changedOutput, accepted));
            assertThat(changed.outputShapeDigest()).isNotEqualTo(baseline.outputShapeDigest());
            assertThat(changed.acceptedIterationShapeDigest()).isEqualTo(baseline.acceptedIterationShapeDigest());
        }
        var changedIteration = entry(declaration(output,
                iteration(Map.of("body:other", new Property(false, object(Map.of("value", new Property(true, number(true)))))))));
        assertThat(changedIteration.outputShapeDigest()).isEqualTo(baseline.outputShapeDigest());
        assertThat(changedIteration.acceptedIterationShapeDigest()).isNotEqualTo(baseline.acceptedIterationShapeDigest());
    }

    @Test
    void listBoundsAndItemNullabilityAreIncludedAndPropertyOrderingIsCanonical() {
        var original = new ListShape(false, NORMAL, List.of(), 0, 2, number(false));
        var baseShape = object(Map.of("z", new Property(true, original), "a", new Property(false, number(false))));
        var baseline = entry(declaration(baseShape, iteration(Map.of())));
        for (ListShape changed : List.of(
                new ListShape(false, NORMAL, List.of(), 1, 2, number(false)),
                new ListShape(false, NORMAL, List.of(), 0, 3, number(false)),
                new ListShape(true, NORMAL, List.of(), 0, 2, number(false)),
                new ListShape(false, NORMAL, List.of(), 0, 2, number(true)))) {
            var changedEntry = entry(declaration(object(Map.of("z", new Property(true, changed),
                    "a", new Property(false, number(false)))), iteration(Map.of())));
            assertThat(changedEntry.outputShapeDigest()).isNotEqualTo(baseline.outputShapeDigest());
            assertThat(changedEntry.acceptedIterationShapeDigest()).isEqualTo(baseline.acceptedIterationShapeDigest());
        }
        Map<String, Property> reverse = new LinkedHashMap<>();
        reverse.put("z", baseShape.properties().get("z"));
        reverse.put("a", baseShape.properties().get("a"));
        var ordered = entry(declaration(object(reverse), iteration(Map.of())));
        assertThat(ordered.outputShapeDigest()).isEqualTo(baseline.outputShapeDigest());
        assertThat(ordered.acceptedIterationShapeDigest()).isEqualTo(baseline.acceptedIterationShapeDigest());
    }

    @Test
    void rawCollidingMetadataIsHashedWithoutPrematureEngineOverwrite() throws Exception {
        Scalar rawCount = new Scalar(WorkflowDataType.STRING, true, NORMAL, List.of());
        var declaration = declaration(object(Map.of("iterationCount", new Property(false, rawCount))), iteration(Map.of()));
        var entry = entry(declaration);
        String canonical = "{\"kind\":\"OBJECT\",\"nullable\":false,\"properties\":{\"iterationCount\":{\"required\":false,\"shape\":"
                + "{\"kind\":\"SCALAR\",\"nullable\":true,\"protection\":" + PROTECTION_JSON
                + ",\"sourceFactIds\":[],\"type\":\"STRING\"}}},\"protection\":" + PROTECTION_JSON + ",\"sourceFactIds\":[]}";
        assertThat(entry.contract().outputShape().properties()).containsOnlyKeys("iterationCount");
        assertThat(entry.contract().outputShape().properties().get("iterationCount").shape()).isSameAs(rawCount);
        assertThat(entry.outputShapeDigest()).isEqualTo(independentDigest(canonical));
    }

    private static WorkflowDeclaredLoopReducer entry(WorkflowLoopReducerContract declaration) {
        return WorkflowLoopReducerRegistry.from(Map.of(declaration.reducerKey(),
                new TestReducer(() -> Optional.of(declaration))))
                .findDeclared(declaration.reducerKey()).orElseThrow();
    }

    private static WorkflowLoopReducerContract declaration(ObjectShape output, ObjectShape accepted) {
        return new WorkflowLoopReducerContract("reducer", "v1", HASH, output, accepted, WorkflowDataLimits.startInput());
    }

    private static ObjectShape iteration(Map<String, Property> nodes) {
        return object(Map.of("iterationNo", new Property(true, number(false)), "nodeOutputs", new Property(true, object(nodes))));
    }

    private static ObjectShape object(Map<String, Property> properties) {
        return new ObjectShape(false, NORMAL, List.of(), properties);
    }

    private static Scalar number(boolean nullable) {
        return new Scalar(WorkflowDataType.NUMBER, nullable, NORMAL, List.of());
    }

    private static String independentDigest(String canonical) throws Exception {
        return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
    }

    private static void configurationFailure(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid workflow loop reducer registration").hasNoCause();
    }

    private static final class TestReducer implements WorkflowLoopReducer {
        private final Supplier<Optional<WorkflowLoopReducerContract>> declaration;
        private final AtomicInteger declarationCalls = new AtomicInteger();
        private final AtomicInteger reduceCalls = new AtomicInteger();
        private final AtomicReference<WorkflowLoopReduceContext> received = new AtomicReference<>();
        private final Map<String, Object> result = new LinkedHashMap<>(Map.of("raw", "value"));

        private TestReducer(Supplier<Optional<WorkflowLoopReducerContract>> declaration) {
            this.declaration = declaration;
        }

        @Override
        public WorkflowLoopReducerContract outputContract() {
            declarationCalls.incrementAndGet();
            var value = declaration.get();
            return value == null ? null : value.orElse(null);
        }

        @Override
        public Map<String, Object> reduce(WorkflowLoopReduceContext context) {
            reduceCalls.incrementAndGet();
            received.set(context);
            return result;
        }
    }

    private static WorkflowLoopReduceContext context() {
        return new WorkflowLoopReduceContext(11L, 22L, "loop", "reducer", Map.of(), List.of(),
                Instant.parse("2026-08-31T00:00:00Z"));
    }
}
