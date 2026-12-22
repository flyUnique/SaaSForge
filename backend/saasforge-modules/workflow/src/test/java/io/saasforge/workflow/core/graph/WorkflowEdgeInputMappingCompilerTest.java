package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.port.graph.WorkflowNodeDataContractProvider;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class WorkflowEdgeInputMappingCompilerTest {

    @Test
    void resolvesEverySourceProviderThenEveryTargetProviderAndDoesNotCollapseIdenticalRequests() {
        List<String> calls = new ArrayList<>();
        WorkflowDataSchema value = schema("value", field("value", WorkflowDataType.STRING, true, false, true, true));
        WorkflowNodeDataContract declared = new WorkflowNodeDataContract(value, Map.of("success", value));
        WorkflowEdgeInputMappingCompiler compiler = new WorkflowEdgeInputMappingCompiler(List.of(
                request -> { calls.add("first:" + request.node().nodeKey()); return Optional.empty(); },
                request -> { calls.add("match:" + request.node().nodeKey()); return Optional.of(declared); },
                request -> { calls.add("last:" + request.node().nodeKey()); return Optional.empty(); }
        ));
        Map<String, Object> author = Map.of("value", Map.of("source", "$.value", "required", true));
        assertThat(compiler.compile(edge(author), request("source"), request("target")).entries())
                .singleElement().satisfies(entry -> assertThat(entry.sourceSegments()).containsExactly("value"));
        assertThat(calls).containsExactly("first:source", "match:source", "last:source",
                "first:target", "match:target", "last:target");

        calls.clear();
        WorkflowNodeDataContractRequest same = request("source");
        assertThat(compiler.compile(new WorkflowGraphEdge("self", "source", "success", "source", author), same, same)
                .mode()).isEqualTo(WorkflowEdgeInputMapping.Mode.MAPPED);
        assertThat(calls).containsExactly("first:source", "match:source", "last:source",
                "first:source", "match:source", "last:source");
        calls.clear();
        assertThat(compiler.compile(edge(Map.of()), request("source"), request("target")).entries()).isEmpty();
        assertThat(calls).isEmpty();
    }

    @Test
    void sourceFailureStillQueriesLaterProvidersButNeverQueriesTheTarget() {
        for (String failure : List.of("null", "throw", "ambiguous", "port")) {
            List<String> calls = new ArrayList<>();
            WorkflowNodeDataContract selected = failure.equals("port")
                    ? new WorkflowNodeDataContract(schema("in"), Map.of("other", schema("out"))) : contract();
            WorkflowEdgeInputMappingCompiler compiler = new WorkflowEdgeInputMappingCompiler(List.of(
                    request -> { calls.add("first:" + request.node().nodeKey()); return Optional.of(selected); },
                    request -> {
                        calls.add("middle:" + request.node().nodeKey());
                        return switch (failure) {
                            case "null" -> null;
                            case "throw" -> throw new IllegalStateException("provider-private");
                            case "ambiguous" -> Optional.of(contract());
                            default -> Optional.empty();
                        };
                    },
                    request -> { calls.add("last:" + request.node().nodeKey()); return Optional.empty(); }
            ));
            assertThatThrownBy(() -> compiler.compile(
                    edge(Map.of("value", Map.of("source", "$.value", "required", true))), request("source"), request("target")))
                    .isInstanceOf(WorkflowDataSchemaUnavailableException.class).hasCause(null);
            assertThat(calls).containsExactly("first:source", "middle:source", "last:source");
        }
    }

    @Test
    void returnsExactPassthroughWithoutResolvingContracts() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.empty();
        });

        WorkflowEdgeInputMapping mapping = compiler.compile(edge(Map.of()), request("source"), request("target"));

        assertThat(mapping.mode()).isEqualTo(WorkflowEdgeInputMapping.Mode.PASSTHROUGH);
        assertThat(mapping.entries()).isEmpty();
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsScopeAndNodeMismatchesBeforePassthroughOrWireValidation() {
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> Optional.empty());
        for (WorkflowNodeDataContractRequest source : List.of(
                request("wrong-source"),
                new WorkflowNodeDataContractRequest(2L, 3L, "flow", 1, WorkflowNodeDataContractResolverTest.node("source"))
        )) {
            assertThatThrownBy(() -> compiler.compile(edge(Map.of("invalid", "legacy")), source, request("target")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsEveryScopeAndNodeMismatchBeforeEmptyOrMalformedMappingWithoutProviderCalls() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.empty();
        });
        List<WorkflowNodeDataContractRequest> mismatchedTargets = List.of(
                new WorkflowNodeDataContractRequest(2L, 3L, "flow", 1, WorkflowNodeDataContractResolverTest.node("target")),
                new WorkflowNodeDataContractRequest(1L, 4L, "flow", 1, WorkflowNodeDataContractResolverTest.node("target")),
                new WorkflowNodeDataContractRequest(1L, 3L, "other", 1, WorkflowNodeDataContractResolverTest.node("target")),
                new WorkflowNodeDataContractRequest(1L, 3L, "flow", 2, WorkflowNodeDataContractResolverTest.node("target")),
                request("wrong-target")
        );
        for (WorkflowNodeDataContractRequest target : mismatchedTargets) {
            assertThatThrownBy(() -> compiler.compile(edge(Map.of()), request("source"), target))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> compiler.compile(
                    edge(Map.of("target", Map.of("source", "$.value[0]", "required", true))),
                    request("source"), target
            )).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsSourceNodeMismatchBeforeEmptyMappingWithoutProviderCalls() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.empty();
        });
        WorkflowNodeDataContractRequest wrongSource = request("wrong-source");
        assertThatThrownBy(() -> compiler.compile(edge(Map.of()), wrongSource, request("target")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsMalformedWireBeforeCallingProvidersAndDoesNotInvokeHostileToString() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.of(contract());
        });
        Object hostile = new Object() {
            @Override
            public String toString() {
                throw new AssertionError("must not stringify hostile author value");
            }
        };

        assertThatThrownBy(() -> compiler.compile(edge(Map.of("target", hostile)), request("source"), request("target")))
                .isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                .satisfies(problems -> assertThat(problems)
                        .extracting(WorkflowEdgeInputMappingValidationException.Problem::code)
                        .containsExactly("WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID"));
        assertThat(calls).hasValue(0);
    }

    @Test
    void reportsInvalidSourcePathEvenWhenRequiredWireValueHasWrongTypeWithoutResolvingProviders() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.of(contract());
        });

        assertThatThrownBy(() -> compiler.compile(
                edge(Map.of("target", Map.of("source", "$.value[0]", "required", "true"))),
                request("source"), request("target")
        )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                .satisfies(problems -> assertThat(problems)
                        .extracting(WorkflowEdgeInputMappingValidationException.Problem::code)
                        .containsExactly(
                                "WORKFLOW_INPUT_MAPPING_PATH_INVALID",
                                "WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID"
                        ));
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsEveryUnsupportedWireShapeBeforeProviderCalls() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.of(contract());
        });
        List<Object> invalidBodies = List.of(
                Map.of("source", "$.value"),
                Map.of("source", "$.value", "required", true, "extra", true),
                Map.of("source", 9, "required", true),
                Map.of("source", List.of("$.value"), "required", true),
                Map.of("source", "$.value", "required", List.of(true)),
                "legacy",
                List.of("$.value")
        );
        for (Object body : invalidBodies) {
            assertThatThrownBy(() -> compiler.compile(edge(Map.of("target", body)), request("source"), request("target")))
                    .isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
        }
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsNullAndLiteralWireShapesWithoutStringifyingHostileNumber() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.of(contract());
        });
        Number hostile = new Number() {
            @Override public byte byteValue() { throw new AssertionError("must not convert byte"); }
            @Override public short shortValue() { throw new AssertionError("must not convert short"); }
            @Override public int intValue() { throw new AssertionError("must not convert int"); }
            @Override public long longValue() { throw new AssertionError("must not convert long"); }
            @Override public float floatValue() { throw new AssertionError("must not convert float"); }
            @Override public double doubleValue() { throw new AssertionError("must not convert double"); }
            @Override public String toString() { throw new AssertionError("must not stringify"); }
        };
        List<Object> values = new ArrayList<>();
        values.add(null);
        values.add(Map.of("required", true));
        java.util.Map<String, Object> sourceNull = new java.util.HashMap<>();
        sourceNull.put("source", null); sourceNull.put("required", true); values.add(sourceNull);
        java.util.Map<String, Object> requiredNull = new java.util.HashMap<>();
        requiredNull.put("source", "$.value"); requiredNull.put("required", null); values.add(requiredNull);
        values.add(Map.of("source", new String[]{"$.value"}, "required", true));
        values.add(Map.of("source", "$.value", "required", new boolean[]{true}));
        values.add(Map.of("source", hostile, "required", true));
        values.add(Map.of("source", "$.value", "required", hostile));
        values.add(1); values.add(Map.of("literal", List.of(1, Map.of("x", true))));
        for (Object value : values) {
            java.util.Map<String, Object> mapping = new java.util.HashMap<>();
            mapping.put("target", value);
            assertThatThrownBy(() -> compiler.compile(edge(mapping), request("source"), request("target")))
                    .isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                    .satisfies(error -> {
                        assertThat(error.getMessage()).isEqualTo("Workflow input mapping is invalid");
                        assertThat(error.getCause()).isNull();
                        assertThat(error.getSuppressed()).isEmpty();
                    })
                    .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                    .satisfies(problems -> assertThat(problems).containsExactly(diagnostic(
                            "WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID", "Input mapping entry is invalid",
                            "inputMapping", "target"
                    )));
            assertThat(calls).hasValue(0);
        }
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsNullWireTargetKeyAndKeepsProviderResolutionAtZero() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.of(contract());
        });
        Map<String, Object> mapping = new java.util.LinkedHashMap<>();
        mapping.put(null, Map.of("source", "$.value", "required", true));

        assertThatThrownBy(() -> edge(mapping))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("JSON object keys must be strings");
        assertThat(calls).hasValue(0);
    }

    @Test
    void rejectsDirectNullAndSegmentBoundaryCasesAndFreezesBothCallerSegmentLists() {
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping(null, List.of())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping(WorkflowEdgeInputMapping.Mode.MAPPED, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping(WorkflowEdgeInputMapping.Mode.MAPPED, java.util.Arrays.asList((WorkflowEdgeInputMapping.Entry) null)))
                .isInstanceOf(NullPointerException.class);
        for (String invalid : List.of("", ".", "a[b]", "prototype", "客户", "a\\\\b")) {
            assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                    List.of(invalid), List.of("source"), true, WorkflowDataType.STRING, null, false,
                    WorkflowDataType.STRING, null, false
            )).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of(), List.of("source"), true, WorkflowDataType.STRING, null, false,
                WorkflowDataType.STRING, null, false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), null, true, WorkflowDataType.STRING, null, false,
                WorkflowDataType.STRING, null, false
        )).isInstanceOf(NullPointerException.class);
        ArrayList<String> target = new ArrayList<>(List.of("target"));
        ArrayList<String> source = new ArrayList<>(List.of("source"));
        WorkflowEdgeInputMapping.Entry entry = new WorkflowEdgeInputMapping.Entry(
                target, source, true, WorkflowDataType.STRING, null, false,
                WorkflowDataType.STRING, null, false
        );
        target.clear(); source.clear();
        assertThat(entry.targetSegments()).containsExactly("target");
        assertThat(entry.sourceSegments()).containsExactly("source");
        assertThatThrownBy(() -> entry.sourceSegments().add("x")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsNullTargetSegmentsIndependentlyOfOtherEntryInvariants() {
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                null, List.of("source"), true, WorkflowDataType.STRING, null, false,
                WorkflowDataType.STRING, null, false
        )).isInstanceOf(NullPointerException.class)
                .hasMessage("targetSegments must not be null");
    }

    @Test
    void compiledRecordsRetainOnlyExactFrozenWireComponents() {
        assertThat(WorkflowEdgeInputMapping.class.isRecord()).isTrue();
        assertThat(WorkflowEdgeInputMapping.class.getRecordComponents())
                .extracting(component -> component.getName(), component -> component.getGenericType().getTypeName())
                .containsExactly(
                        tuple("mode", "io.saasforge.workflow.core.graph.WorkflowEdgeInputMapping$Mode"),
                        tuple("entries", "java.util.List<io.saasforge.workflow.core.graph.WorkflowEdgeInputMapping$Entry>")
                );
        assertThat(WorkflowEdgeInputMapping.Entry.class.isRecord()).isTrue();
        assertThat(WorkflowEdgeInputMapping.Entry.class.getRecordComponents())
                .extracting(component -> component.getName(), component -> component.getGenericType().getTypeName())
                .containsExactly(
                        tuple("targetSegments", "java.util.List<java.lang.String>"),
                        tuple("sourceSegments", "java.util.List<java.lang.String>"),
                        tuple("required", "boolean"),
                        tuple("sourceType", "io.saasforge.workflow.core.graph.WorkflowDataType"),
                        tuple("sourceElementType", "io.saasforge.workflow.core.graph.WorkflowDataType"),
                        tuple("sourceNullable", "boolean"),
                        tuple("targetType", "io.saasforge.workflow.core.graph.WorkflowDataType"),
                        tuple("targetElementType", "io.saasforge.workflow.core.graph.WorkflowDataType"),
                        tuple("targetNullable", "boolean")
                );
    }

    @Test
    void rejectsEveryDirectEntryTypeNullabilityAndPlanOverlapBoundary() {
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), java.util.Arrays.asList("source", null), true,
                WorkflowDataType.STRING, null, false, WorkflowDataType.STRING, null, false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of("source"), true,
                null, null, false, WorkflowDataType.STRING, null, false
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of("source"), true,
                WorkflowDataType.STRING, null, false, null, null, false
        )).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of("source"), true,
                WorkflowDataType.STRING, WorkflowDataType.STRING, false,
                WorkflowDataType.STRING, null, false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of("source"), true,
                WorkflowDataType.LIST, null, false, WorkflowDataType.LIST, WorkflowDataType.STRING, false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of("source"), true,
                WorkflowDataType.LIST, WorkflowDataType.STRING, false,
                WorkflowDataType.LIST, WorkflowDataType.NUMBER, false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of("source"), false,
                WorkflowDataType.STRING, null, false, WorkflowDataType.STRING, null, false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of("source"), true,
                WorkflowDataType.STRING, null, true, WorkflowDataType.STRING, null, false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of(), true,
                WorkflowDataType.OBJECT, null, true, WorkflowDataType.OBJECT, null, true
        )).isInstanceOf(IllegalArgumentException.class);

        WorkflowEdgeInputMapping.Entry target = directEntry("target");
        WorkflowEdgeInputMapping.Entry duplicate = directEntry("target");
        WorkflowEdgeInputMapping.Entry child = new WorkflowEdgeInputMapping.Entry(
                List.of("target", "child"), List.of("source"), true,
                WorkflowDataType.STRING, null, false, WorkflowDataType.STRING, null, false
        );
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping(WorkflowEdgeInputMapping.Mode.MAPPED, List.of(target, duplicate)))
                .isInstanceOf(IllegalArgumentException.class);
        for (List<WorkflowEdgeInputMapping.Entry> entries : List.of(List.of(target, child), List.of(child, target))) {
            assertThatThrownBy(() -> new WorkflowEdgeInputMapping(WorkflowEdgeInputMapping.Mode.MAPPED, entries))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void reportsIndependentSourceExposureFailureWhenTargetPathIsUnknown() {
        WorkflowDataSchema sourceSchema = schema(
                "source",
                field("secret", WorkflowDataType.STRING, true, false, false, false)
        );
        WorkflowDataSchema targetSchema = schema("target");
        WorkflowEdgeInputMappingCompiler compiler = compiler(
                new WorkflowNodeDataContract(sourceSchema, Map.of("success", sourceSchema)),
                new WorkflowNodeDataContract(targetSchema, Map.of())
        );

        assertThatThrownBy(() -> compiler.compile(
                edge(Map.of("missing", Map.of("source", "$.secret", "required", true))),
                request("source"), request("target")
        )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                .satisfies(problems -> assertThat(problems)
                        .extracting(WorkflowEdgeInputMappingValidationException.Problem::code)
                        .containsExactly(
                                "WORKFLOW_INPUT_MAPPING_SOURCE_NOT_EXPOSABLE",
                                "WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN"
                        ));
    }

    @Test
    void reportsUnknownSourceAndNonWritableTargetIndependently() {
        WorkflowDataSchema source = schema("source", field("value", WorkflowDataType.STRING, true, false, true, false));
        WorkflowDataSchema target = schema(
                "target",
                field("locked", WorkflowDataType.STRING, true, false, true, false),
                field("open", WorkflowDataType.STRING, true, false, true, true)
        );
        WorkflowEdgeInputMappingCompiler compiler = compiler(
                new WorkflowNodeDataContract(source, Map.of("success", source)),
                new WorkflowNodeDataContract(target, Map.of())
        );
        assertThatThrownBy(() -> compiler.compile(
                edge(Map.of(
                        "locked", Map.of("source", "$.missing", "required", true),
                        "open", Map.of("source", "$.missing", "required", true)
                )), request("source"), request("target")
        )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                .satisfies(problems -> assertThat(problems)
                        .extracting(WorkflowEdgeInputMappingValidationException.Problem::code)
                        .contains("WORKFLOW_INPUT_MAPPING_SOURCE_PATH_UNKNOWN",
                                "WORKFLOW_INPUT_MAPPING_TARGET_NOT_WRITABLE"));
    }

    @Test
    void compilesExactPortMappingWithDeterministicSegments() {
        WorkflowDataSchema input = schema("target", field("target.z", WorkflowDataType.STRING, true, false, true, true));
        WorkflowDataSchema output = schema("source", field("value", WorkflowDataType.STRING, true, false, true, false));
        WorkflowNodeDataContract source = new WorkflowNodeDataContract(input, Map.of("success", output, "other", schema("other")));
        WorkflowNodeDataContract target = new WorkflowNodeDataContract(input, Map.of());
        WorkflowEdgeInputMappingCompiler compiler = compiler(source, target);

        WorkflowEdgeInputMapping compiled = compiler.compile(
                edge(Map.of("target.z", Map.of("source", "$.value", "required", true))),
                request("source"),
                request("target")
        );

        assertThat(compiled.mode()).isEqualTo(WorkflowEdgeInputMapping.Mode.MAPPED);
        assertThat(compiled.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.targetSegments()).containsExactly("target", "z");
            assertThat(entry.sourceSegments()).containsExactly("value");
            assertThat(entry.sourceType()).isEqualTo(WorkflowDataType.STRING);
        });
    }

    @Test
    void failsClosedForMissingExactSourcePortWithoutResolvingTarget() {
        AtomicInteger sourceCalls = new AtomicInteger();
        AtomicInteger targetCalls = new AtomicInteger();
        WorkflowNodeDataContract source = new WorkflowNodeDataContract(schema("in"), Map.of("Success", schema("out")));
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            if (request.node().nodeKey().equals("source")) {
                sourceCalls.incrementAndGet();
                return Optional.of(source);
            }
            targetCalls.incrementAndGet();
            return Optional.of(contract());
        });

        assertThatThrownBy(() -> compiler.compile(
                edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                request("source"), request("target")
        )).isInstanceOf(WorkflowDataSchemaUnavailableException.class);
        assertThat(sourceCalls).hasValue(1);
        assertThat(targetCalls).hasValue(0);
    }

    @Test
    void selectsOnlyExactNonDefaultSourcePortAndStopsAfterSourceProviderFailure() {
        WorkflowDataSchema output = schema("output", field("value", WorkflowDataType.STRING, true, false, true, false));
        WorkflowDataSchema target = schema("target", field("target", WorkflowDataType.STRING, true, false, true, true));
        WorkflowEdgeInputMappingCompiler compiler = compiler(
                new WorkflowNodeDataContract(target, Map.of("success", schema("wrong"), "approved", output)),
                new WorkflowNodeDataContract(target, Map.of())
        );
        assertThat(compiler.compile(
                edge("approved", Map.of("target", Map.of("source", "$.value", "required", true))),
                request("source"), request("target")
        ).entries()).singleElement();

        AtomicInteger targetCalls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler failing = compiler(request -> {
            if (request.node().nodeKey().equals("source")) {
                return Optional.empty();
            }
            targetCalls.incrementAndGet();
            return Optional.of(new WorkflowNodeDataContract(target, Map.of()));
        });
        assertThatThrownBy(() -> failing.compile(
                edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                request("source"), request("target")
        )).isInstanceOf(WorkflowDataSchemaUnavailableException.class);
        assertThat(targetCalls).hasValue(0);
    }

    @Test
    void enforcesProjectionWriteTypeAndRequiredNullabilityRules() {
        WorkflowDataSchema input = schema(
                "target",
                field("target", WorkflowDataType.STRING, true, false, true, true),
                field("mustMap", WorkflowDataType.STRING, true, true, true, true)
        );
        WorkflowDataSchema output = schema(
                "source",
                field("secret", WorkflowDataType.STRING, true, false, false, true),
                field("value", WorkflowDataType.NUMBER, false, true, true, false)
        );
        WorkflowEdgeInputMappingCompiler compiler = compiler(
                new WorkflowNodeDataContract(input, Map.of("success", output)),
                new WorkflowNodeDataContract(input, Map.of())
        );

        assertThatThrownBy(() -> compiler.compile(
                edge(Map.of(
                        "target", Map.of("source", "$.secret", "required", false)
                )),
                request("source"), request("target")
        )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                .satisfies(problems -> assertThat(problems)
                        .extracting(WorkflowEdgeInputMappingValidationException.Problem::code)
                        .contains(
                                "WORKFLOW_INPUT_MAPPING_SOURCE_NOT_EXPOSABLE",
                                "WORKFLOW_INPUT_MAPPING_NULLABILITY_INCOMPATIBLE",
                                "WORKFLOW_INPUT_MAPPING_REQUIRED_TARGET_MISSING"
                        ));
    }

    @Test
    void acceptsSafeClosedWorldRootProjectionAndRejectsSensitiveLeafBypass() {
        WorkflowDataSchema input = schema("target", field("target", WorkflowDataType.OBJECT, true, false, true, true));
        WorkflowDataSchema safeOutput = schema("source", field("safe", WorkflowDataType.STRING, true, false, true, false));
        WorkflowEdgeInputMappingCompiler safeCompiler = compiler(
                new WorkflowNodeDataContract(input, Map.of("success", safeOutput)),
                new WorkflowNodeDataContract(input, Map.of())
        );
        assertThat(safeCompiler.compile(
                edge(Map.of("target", Map.of("source", "$", "required", true))),
                request("source"), request("target")
        ).entries()).singleElement().satisfies(entry -> assertThat(entry.sourceSegments()).isEmpty());

        WorkflowDataSchema unsafeOutput = schema(
                "source", field("secret", WorkflowDataType.STRING, true, false, false, false)
        );
        WorkflowEdgeInputMappingCompiler unsafeCompiler = compiler(
                new WorkflowNodeDataContract(input, Map.of("success", unsafeOutput)),
                new WorkflowNodeDataContract(input, Map.of())
        );
        assertThatThrownBy(() -> unsafeCompiler.compile(
                edge(Map.of("target", Map.of("source", "$", "required", true))),
                request("source"), request("target")
        )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
    }

    @Test
    void rejectsEveryMalformedPathBeforeProviderResolutionAndOrdersMultipleCompiledEntries() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler rejectingCompiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.of(contract());
        });
        for (String source : List.of("$.value[0]", "$.*", "$..value", "$.value-name", "$.value name",
                "$.prototype", "$.客户", "value", "$.value()", "$.value||fallback")) {
            assertThatThrownBy(() -> rejectingCompiler.compile(
                    edge(Map.of("target", Map.of("source", source, "required", true))),
                    request("source"), request("target")
            )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
        }
        for (String target : List.of("$", "target[0]", "target.*", "target..value", "target-name",
                "target value", "constructor", "客户")) {
            assertThatThrownBy(() -> rejectingCompiler.compile(
                    edge(Map.of(target, Map.of("source", "$.value", "required", true))),
                    request("source"), request("target")
            )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
        }
        assertThat(calls).hasValue(0);

        WorkflowDataSchema schema = schema(
                "two",
                field("a", WorkflowDataType.STRING, true, false, true, true),
                field("z", WorkflowDataType.STRING, true, false, true, true)
        );
        Map<String, Object> zThenA = new java.util.LinkedHashMap<>();
        zThenA.put("z", Map.of("source", "$.a", "required", true));
        zThenA.put("a", Map.of("source", "$.z", "required", true));
        WorkflowEdgeInputMapping ordered = compiler(
                new WorkflowNodeDataContract(schema, Map.of("success", schema)),
                new WorkflowNodeDataContract(schema, Map.of())
        ).compile(edge(zThenA), request("source"), request("target"));
        assertThat(ordered.entries())
                .extracting(WorkflowEdgeInputMapping.Entry::targetSegments, WorkflowEdgeInputMapping.Entry::sourceSegments)
                .containsExactly(tuple(List.of("a"), List.of("z")), tuple(List.of("z"), List.of("a")));
    }

    @Test
    void rejectsEmptyBlankAndEscapedCompilerPathsWithExactSafeContextBeforeProviders() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.of(contract());
        });
        for (String source : List.of("", " \t", "$.value\\name")) {
            assertThatThrownBy(() -> compiler.compile(
                    edge(Map.of("target.value", Map.of("source", source, "required", true))),
                    request("source"), request("target")
            )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                    .hasMessage("Workflow input mapping is invalid")
                    .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                    .satisfies(problems -> assertThat(problems).containsExactly(diagnostic(
                            "WORKFLOW_INPUT_MAPPING_PATH_INVALID", "Input mapping path is invalid",
                            "source", "target.value"
                    )));
            assertThat(calls).hasValue(0);
        }
        for (String target : List.of("", " \t", "target\\value")) {
            assertThatThrownBy(() -> compiler.compile(
                    edge(Map.of(target, Map.of("source", "$.value", "required", true))),
                    request("source"), request("target")
            )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                    .hasMessage("Workflow input mapping is invalid")
                    .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                    .satisfies(problems -> assertThat(problems).containsExactly(diagnostic(
                            "WORKFLOW_INPUT_MAPPING_PATH_INVALID", "Input mapping path is invalid",
                            "targetPath", null
                    )));
            assertThat(calls).hasValue(0);
        }
    }

    @Test
    void reportsEachTargetParticipatingInOverlapRegardlessOfAuthorInsertionOrder() {
        for (Map<String, Object> mapping : List.of(
                orderedMap("customer", Map.of("source", "$.value", "required", true),
                        "customer.name", Map.of("source", "$.value", "required", true)),
                orderedMap("customer.name", Map.of("source", "$.value", "required", true),
                        "customer", Map.of("source", "$.value", "required", true))
        )) {
            AtomicInteger calls = new AtomicInteger();
            assertThatThrownBy(() -> compiler(request -> {
                calls.incrementAndGet();
                return Optional.of(contract());
            }).compile(
                    edge(mapping), request("source"), request("target")
            )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                    .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                    .satisfies(problems -> {
                        assertThat(problems).extracting(WorkflowEdgeInputMappingValidationException.Problem::code)
                                .containsExactly(
                                        "WORKFLOW_INPUT_MAPPING_TARGET_OVERLAP",
                                        "WORKFLOW_INPUT_MAPPING_TARGET_OVERLAP"
                                );
                        assertThat(problems).extracting(WorkflowEdgeInputMappingValidationException.Problem::validTargetPath)
                                .containsExactly("customer", "customer.name");
                    });
            assertThat(calls).hasValue(0);
        }
    }

    @Test
    void enforcesDirectCompiledPlanWireInvariantsAndDefensiveSnapshots() {
        WorkflowEdgeInputMapping.Entry valid = new WorkflowEdgeInputMapping.Entry(
                new ArrayList<>(List.of("target")),
                new ArrayList<>(List.of("source")),
                true,
                WorkflowDataType.STRING,
                null,
                false,
                WorkflowDataType.STRING,
                null,
                false
        );
        List<WorkflowEdgeInputMapping.Entry> entries = new ArrayList<>(List.of(valid));
        WorkflowEdgeInputMapping mapping = new WorkflowEdgeInputMapping(WorkflowEdgeInputMapping.Mode.MAPPED, entries);
        entries.clear();
        assertThat(mapping.entries()).singleElement();
        assertThatThrownBy(() -> mapping.entries().add(valid)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> valid.targetSegments().add("other")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping(WorkflowEdgeInputMapping.Mode.PASSTHROUGH, List.of(valid)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping(WorkflowEdgeInputMapping.Mode.MAPPED, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of("source"), true,
                WorkflowDataType.STRING, null, false,
                WorkflowDataType.NUMBER, null, false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of(), true,
                WorkflowDataType.STRING, null, false,
                WorkflowDataType.STRING, null, false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of(), true,
                WorkflowDataType.OBJECT, null, true,
                WorkflowDataType.OBJECT, null, false
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping.Entry(
                List.of("target"), List.of("source"), true,
                WorkflowDataType.LIST, null, false,
                WorkflowDataType.LIST, null, false
        )).isInstanceOf(IllegalArgumentException.class);
        WorkflowEdgeInputMapping.Entry child = new WorkflowEdgeInputMapping.Entry(
                List.of("target", "child"), List.of("source"), true,
                WorkflowDataType.STRING, null, false,
                WorkflowDataType.STRING, null, false
        );
        assertThatThrownBy(() -> new WorkflowEdgeInputMapping(
                WorkflowEdgeInputMapping.Mode.MAPPED, List.of(valid, child)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void treatsTargetClassificationAsWriteIndependentAndSourceWritableAsReadIndependent() {
        WorkflowDataSchema sourceSchema = schema(
                "source",
                new WorkflowDataField(
                        "value", WorkflowDataType.STRING, null, true, false,
                        WorkflowDataClassification.PERSONAL, true, false
                )
        );
        WorkflowDataSchema targetSchema = schema(
                "target",
                new WorkflowDataField(
                        "target", WorkflowDataType.STRING, null, true, false,
                        WorkflowDataClassification.RESTRICTED, false, true
                )
        );

        WorkflowEdgeInputMapping mapped = compiler(
                new WorkflowNodeDataContract(sourceSchema, Map.of("success", sourceSchema)),
                new WorkflowNodeDataContract(targetSchema, Map.of())
        ).compile(
                edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                request("source"), request("target")
        );

        assertThat(mapped.entries()).singleElement();
    }

    @Test
    void rejectsSensitiveAndRestrictedSourcesEvenWhenExposableButAllowsNormalAndPersonalOnlyWhenExposable() {
        for (WorkflowDataClassification classification : List.of(
                WorkflowDataClassification.SENSITIVE,
                WorkflowDataClassification.RESTRICTED
        )) {
            WorkflowDataSchema source = schemaWithClassification(classification, true);
            assertThatThrownBy(() -> compiler(
                    new WorkflowNodeDataContract(source, Map.of("success", source)),
                    new WorkflowNodeDataContract(schema("target", field("target", WorkflowDataType.STRING, true, false, true, true)), Map.of())
            ).compile(edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                    request("source"), request("target"))).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
        }
        for (WorkflowDataClassification classification : List.of(
                WorkflowDataClassification.NORMAL,
                WorkflowDataClassification.PERSONAL
        )) {
            WorkflowDataSchema source = schemaWithClassification(classification, true);
            assertThat(compiler(
                    new WorkflowNodeDataContract(source, Map.of("success", source)),
                    new WorkflowNodeDataContract(schema("target", field("target", WorkflowDataType.STRING, true, false, true, true)), Map.of())
            ).compile(edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                    request("source"), request("target")).entries()).singleElement();
        }
    }

    @Test
    void enforcesClosedWorldRootAndObjectListProjectionBoundaries() {
        WorkflowDataSchema target = schema("target", field("target", WorkflowDataType.OBJECT, true, false, true, true));
        WorkflowDataSchema sensitiveRoot = new WorkflowDataSchema(
                "source", "v1", WorkflowDataClassification.SENSITIVE, true, List.of()
        );
        assertThatThrownBy(() -> compiler(
                new WorkflowNodeDataContract(sensitiveRoot, Map.of("success", sensitiveRoot)),
                new WorkflowNodeDataContract(target, Map.of())
        ).compile(edge(Map.of("target", Map.of("source", "$", "required", true))),
                request("source"), request("target"))).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
        WorkflowDataSchema empty = new WorkflowDataSchema(
                "source", "v1", WorkflowDataClassification.NORMAL, true, List.of()
        );
        assertThat(compiler(
                new WorkflowNodeDataContract(empty, Map.of("success", empty)),
                new WorkflowNodeDataContract(target, Map.of())
        ).compile(edge(Map.of("target", Map.of("source", "$", "required", true))),
                request("source"), request("target")).entries()).singleElement();
        for (WorkflowDataType type : List.of(WorkflowDataType.OBJECT, WorkflowDataType.LIST)) {
            WorkflowDataField unsafe = new WorkflowDataField(
                    "nested", type, type == WorkflowDataType.LIST ? WorkflowDataType.OBJECT : null,
                    true, false, WorkflowDataClassification.NORMAL, false, false
            );
            WorkflowDataSchema source = schema("source", unsafe);
            assertThatThrownBy(() -> compiler(
                    new WorkflowNodeDataContract(source, Map.of("success", source)),
                    new WorkflowNodeDataContract(target, Map.of())
            ).compile(edge(Map.of("target", Map.of("source", "$", "required", true))),
                    request("source"), request("target"))).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
        }
    }

    @Test
    void executesAllClassificationExposurePairsAndSafeClosedWorldProviderCases() {
        WorkflowDataSchema stringTarget = schema("target", field("target", WorkflowDataType.STRING, true, false, true, true));
        for (WorkflowDataClassification classification : WorkflowDataClassification.values()) {
            for (boolean exposable : List.of(true, false)) {
                WorkflowDataSchema source = new WorkflowDataSchema("source", "v1", WorkflowDataClassification.NORMAL, false,
                        List.of(new WorkflowDataField("value", WorkflowDataType.STRING, null, true, false,
                                classification, exposable, false)));
                boolean allowed = exposable && !classification.isSensitive();
                if (allowed) {
                    assertThat(compiler(new WorkflowNodeDataContract(source, Map.of("success", source)),
                            new WorkflowNodeDataContract(stringTarget, Map.of())).compile(
                            edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                            request("source"), request("target")).entries()).singleElement();
                } else {
                    assertThatThrownBy(() -> compiler(new WorkflowNodeDataContract(source, Map.of("success", source)),
                            new WorkflowNodeDataContract(stringTarget, Map.of())).compile(
                            edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                            request("source"), request("target"))).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
                }
            }
        }
        WorkflowDataSchema objectTarget = schema("target", field("target", WorkflowDataType.OBJECT, true, false, true, true));
        for (WorkflowDataField safe : List.of(
                new WorkflowDataField("object", WorkflowDataType.OBJECT, null, true, false, WorkflowDataClassification.NORMAL, true, false),
                new WorkflowDataField("items", WorkflowDataType.LIST, WorkflowDataType.OBJECT, true, false, WorkflowDataClassification.NORMAL, true, false)
        )) {
            WorkflowDataSchema source = new WorkflowDataSchema("source", "v1", WorkflowDataClassification.NORMAL, true, List.of(safe));
            assertThat(compiler(new WorkflowNodeDataContract(source, Map.of("success", source)),
                    new WorkflowNodeDataContract(objectTarget, Map.of())).compile(
                    edge(Map.of("target", Map.of("source", "$", "required", true))),
                    request("source"), request("target")).entries()).singleElement();
        }
        assertThatThrownBy(() -> compiler(request -> Optional.empty()).compile(
                edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                request("source"), request("target"))).isInstanceOf(WorkflowDataSchemaUnavailableException.class);
        WorkflowDataSchema listString = schema("source", new WorkflowDataField("value", WorkflowDataType.LIST,
                WorkflowDataType.STRING, true, false, WorkflowDataClassification.NORMAL, true, false));
        WorkflowDataSchema listNumber = schema("target", new WorkflowDataField("target", WorkflowDataType.LIST,
                WorkflowDataType.NUMBER, true, false, WorkflowDataClassification.NORMAL, true, true));
        assertThatThrownBy(() -> compiler(new WorkflowNodeDataContract(listString, Map.of("success", listString)),
                new WorkflowNodeDataContract(listNumber, Map.of())).compile(
                edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                request("source"), request("target"))).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
    }

    @Test
    void compilesEachExactDataTypeAndRejectsTypeOrListElementCoercion() {
        for (WorkflowDataType type : WorkflowDataType.values()) {
            WorkflowDataField sourceField = typedField("value", type, true, false, true, false);
            WorkflowDataField targetField = typedField("target", type, true, false, true, true);
            WorkflowDataSchema source = schema("source", sourceField);
            WorkflowDataSchema target = schema("target", targetField);
            assertThat(compiler(
                    new WorkflowNodeDataContract(source, Map.of("success", source)),
                    new WorkflowNodeDataContract(target, Map.of())
            ).compile(edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                    request("source"), request("target")).entries()).singleElement();
        }
        WorkflowDataSchema stringSource = schema("source", typedField("value", WorkflowDataType.STRING, true, false, true, false));
        WorkflowDataSchema numberTarget = schema("target", typedField("target", WorkflowDataType.NUMBER, true, false, true, true));
        assertThatThrownBy(() -> compiler(
                new WorkflowNodeDataContract(stringSource, Map.of("success", stringSource)),
                new WorkflowNodeDataContract(numberTarget, Map.of())
        ).compile(edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                request("source"), request("target"))).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
        for (WorkflowDataType sourceType : WorkflowDataType.values()) {
            for (WorkflowDataType targetType : WorkflowDataType.values()) {
                WorkflowDataSchema source = schema("source", typedField("value", sourceType, true, false, true, false));
                WorkflowDataSchema target = schema("target", typedField("target", targetType, true, false, true, true));
                if (sourceType == targetType) {
                    continue;
                }
                assertThatThrownBy(() -> compiler(
                        new WorkflowNodeDataContract(source, Map.of("success", source)),
                        new WorkflowNodeDataContract(target, Map.of())
                ).compile(edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                        request("source"), request("target"))).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
            }
        }
    }

    @Test
    void acceptsOptionalOrNullableSourceOnlyForNullableTargetAndEnforcesRequiredTargetCoverage() {
        WorkflowDataSchema optionalSource = schema(
                "source", field("value", WorkflowDataType.STRING, false, true, true, false)
        );
        WorkflowDataSchema nullableTarget = schema(
                "target", field("target", WorkflowDataType.STRING, true, true, true, true)
        );
        assertThat(compiler(
                new WorkflowNodeDataContract(optionalSource, Map.of("success", optionalSource)),
                new WorkflowNodeDataContract(nullableTarget, Map.of())
        ).compile(edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                request("source"), request("target")).entries()).singleElement();

        WorkflowDataSchema nonNullTarget = schema(
                "target", field("target", WorkflowDataType.STRING, true, false, true, true)
        );
        assertThatThrownBy(() -> compiler(
                new WorkflowNodeDataContract(optionalSource, Map.of("success", optionalSource)),
                new WorkflowNodeDataContract(nonNullTarget, Map.of())
        ).compile(edge(Map.of("target", Map.of("source", "$.value", "required", false))),
                request("source"), request("target"))).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
        WorkflowDataSchema optionalPresent = schema("source", field("value", WorkflowDataType.STRING, false, false, true, false));
        WorkflowDataSchema nullablePresent = schema("source", field("value", WorkflowDataType.STRING, true, true, true, false));
        for (WorkflowDataSchema invalidSource : List.of(optionalPresent, nullablePresent)) {
            assertThatThrownBy(() -> compiler(
                    new WorkflowNodeDataContract(invalidSource, Map.of("success", invalidSource)),
                    new WorkflowNodeDataContract(nonNullTarget, Map.of())
            ).compile(edge(Map.of("target", Map.of("source", "$.value", "required", true))),
                    request("source"), request("target"))).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
        }
    }

    @Test
    void keepsLegacyAuthorMapForExistingGraphCompilerAndNativeCompilerRejectsItWithoutMutation() {
        for (Object legacyValue : List.of(
                "legacy-option", 7, true, Map.of("nested", List.of("x", 1))
        )) {
            Map<String, Object> legacy = Map.of("target", legacyValue);
            WorkflowGraphEdge legacyEdge = new WorkflowGraphEdge("source_target", "source", "success", "target", legacy);
            WorkflowTemplate template = new WorkflowTemplate(null, 1L, 3L, "flow", "Flow", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT, null, List.of(
                            node("start", WorkflowNodeType.START),
                            node("source", WorkflowNodeType.TOOL),
                            node("target", WorkflowNodeType.FORM),
                            node("end", WorkflowNodeType.END)
                    ), Map.of(), new WorkflowGraphDefinition(List.of(
                            new WorkflowGraphEdge("start_source", "start", "success", "source", Map.of()),
                            legacyEdge,
                            new WorkflowGraphEdge("target_end", "target", "success", "end", Map.of())
                    ), Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowEdgeInputMappingCompilerTest"), java.time.Instant.EPOCH));
            CompiledWorkflowGraph compiled = new WorkflowGraphCompiler().compile(template);
            assertThat(compiled.outgoingEdges("source")).singleElement()
                    .extracting(WorkflowGraphEdge::inputMapping).isEqualTo(legacy);
            assertThat(legacyEdge.inputMapping()).isEqualTo(legacy);
            assertThatThrownBy(() -> compiler(request -> Optional.of(contract())).compile(
                    legacyEdge, request("source"), request("target")
            )).isInstanceOf(WorkflowEdgeInputMappingValidationException.class);
            assertThat(legacyEdge.inputMapping()).isEqualTo(legacy);
        }
    }

    @Test
    void sortsDeduplicatesAndValidatesSafeDiagnosticsWithoutLeakingRawValues() {
        WorkflowEdgeInputMappingValidationException exception = new WorkflowEdgeInputMappingValidationException(List.of(
                new WorkflowEdgeInputMappingValidationException.Problem(
                        "WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN",
                        "Input mapping target path is unavailable", "targetPath", "target"
                ),
                new WorkflowEdgeInputMappingValidationException.Problem(
                        "WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN",
                        "Input mapping target path is unavailable", "targetPath", "target"
                )
        ));
        assertThat(exception.getMessage()).isEqualTo("Workflow input mapping is invalid");
        assertThat(exception.getCause()).isNull();
        assertThat(exception.getSuppressed()).isEmpty();
        assertThat(exception.problems()).singleElement();
        assertThatThrownBy(() -> new WorkflowEdgeInputMappingValidationException.Problem(
                "WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN",
                "wrong", "targetPath", "target"
        )).isInstanceOf(IllegalArgumentException.class);
        WorkflowEdgeInputMappingValidationException sorted = new WorkflowEdgeInputMappingValidationException(List.of(
                new WorkflowEdgeInputMappingValidationException.Problem(
                        "WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN",
                        "Input mapping target path is unavailable", "targetPath", "z"
                ),
                new WorkflowEdgeInputMappingValidationException.Problem(
                        "WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN",
                        "Input mapping target path is unavailable", "targetPath", "a"
                ),
                new WorkflowEdgeInputMappingValidationException.Problem(
                        "WORKFLOW_INPUT_MAPPING_PATH_INVALID", "Input mapping path is invalid", "source", null
                ),
                new WorkflowEdgeInputMappingValidationException.Problem(
                        "WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN",
                        "Input mapping target path is unavailable", "targetPath", "z"
                )
        ));
        assertThat(sorted.problems()).extracting(WorkflowEdgeInputMappingValidationException.Problem::validTargetPath)
                .containsExactly(null, "a", "z");
        assertThatThrownBy(() -> sorted.problems().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new WorkflowEdgeInputMappingValidationException.Problem(
                "WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN",
                "Input mapping target path is unavailable", "targetPath", "target[0]"
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exposesOnlyExactDiagnosticCodeMessageAndAllowedFieldMatrix() {
        List<WorkflowEdgeInputMappingValidationException.Problem> matrix = List.of(
                diagnostic("WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID", "Input mapping entry is invalid", "inputMapping", null),
                diagnostic("WORKFLOW_INPUT_MAPPING_PATH_INVALID", "Input mapping path is invalid", "targetPath", "a"),
                diagnostic("WORKFLOW_INPUT_MAPPING_PATH_INVALID", "Input mapping path is invalid", "source", "b"),
                diagnostic("WORKFLOW_INPUT_MAPPING_TARGET_OVERLAP", "Input mapping target paths overlap", "targetPath", "c"),
                diagnostic("WORKFLOW_INPUT_MAPPING_SOURCE_PATH_UNKNOWN", "Input mapping source path is unavailable", "source", "d"),
                diagnostic("WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN", "Input mapping target path is unavailable", "targetPath", "e"),
                diagnostic("WORKFLOW_INPUT_MAPPING_SOURCE_NOT_EXPOSABLE", "Input mapping source is not exposable", "source", "f"),
                diagnostic("WORKFLOW_INPUT_MAPPING_TARGET_NOT_WRITABLE", "Input mapping target is not writable", "targetPath", "g"),
                diagnostic("WORKFLOW_INPUT_MAPPING_TYPE_INCOMPATIBLE", "Input mapping types are incompatible", "source", "h"),
                diagnostic("WORKFLOW_INPUT_MAPPING_NULLABILITY_INCOMPATIBLE", "Input mapping nullability is incompatible", "required", "i"),
                diagnostic("WORKFLOW_INPUT_MAPPING_REQUIRED_TARGET_MISSING", "Required input mapping target is missing", "required", "j")
        );
        WorkflowEdgeInputMappingValidationException exception = new WorkflowEdgeInputMappingValidationException(matrix);
        assertThat(exception.problems()).containsExactlyElementsOf(matrix);
        assertThatThrownBy(() -> diagnostic("UNKNOWN", "Input mapping entry is invalid", "inputMapping", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> diagnostic("WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID", "Input mapping entry is invalid", "source", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> diagnostic("WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID", "raw-sentinel", "inputMapping", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(exception.getMessage()).doesNotContain("raw-sentinel", "provider-secret");
        assertThat(exception.problems().toString()).doesNotContain("raw-sentinel", "provider-secret");
    }

    @Test
    void compilerEmitsCompleteMalformedDiagnosticsWithOnlyValidTargetContext() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.of(contract());
        });

        assertThatThrownBy(() -> compiler.compile(edge(Map.of(
                "bad[0]", Map.of("source", "$.bad[0]", "required", "true"),
                "target.value", Map.of("source", "$.bad[0]", "required", "true")
        )), request("source"), request("target")))
                .isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                .hasMessage("Workflow input mapping is invalid")
                .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                .satisfies(problems -> assertThat(problems).containsExactly(
                        diagnostic("WORKFLOW_INPUT_MAPPING_PATH_INVALID",
                                "Input mapping path is invalid", "source", null),
                        diagnostic("WORKFLOW_INPUT_MAPPING_PATH_INVALID",
                                "Input mapping path is invalid", "targetPath", null),
                        diagnostic("WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID",
                                "Input mapping entry is invalid", "inputMapping", null),
                        diagnostic("WORKFLOW_INPUT_MAPPING_PATH_INVALID",
                                "Input mapping path is invalid", "source", "target.value"),
                        diagnostic("WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID",
                                "Input mapping entry is invalid", "inputMapping", "target.value")
                ));
        assertThat(calls).hasValue(0);
    }

    @Test
    void compilerEmitsCompleteSemanticDiagnosticsIncludingListElementMismatch() {
        WorkflowDataSchema sourceSchema = schema("source",
                field("safe", WorkflowDataType.STRING, true, false, true, false),
                field("hidden", WorkflowDataType.STRING, true, false, false, false),
                field("optional", WorkflowDataType.STRING, false, true, true, false),
                new WorkflowDataField("names", WorkflowDataType.LIST, WorkflowDataType.STRING,
                        true, false, WorkflowDataClassification.NORMAL, true, false)
        );
        WorkflowDataSchema targetSchema = schema("target",
                field("hidden", WorkflowDataType.STRING, false, true, true, true),
                field("known", WorkflowDataType.STRING, false, true, true, true),
                field("locked", WorkflowDataType.STRING, false, true, true, false),
                field("mustMap", WorkflowDataType.STRING, true, true, true, true),
                field("nonnull", WorkflowDataType.STRING, false, false, true, true),
                new WorkflowDataField("typed", WorkflowDataType.LIST, WorkflowDataType.NUMBER,
                        false, true, WorkflowDataClassification.NORMAL, true, true)
        );
        WorkflowNodeDataContract source = new WorkflowNodeDataContract(sourceSchema, Map.of("success", sourceSchema));
        WorkflowNodeDataContract target = new WorkflowNodeDataContract(targetSchema, Map.of());
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.of(request.node().nodeKey().equals("source") ? source : target);
        });

        assertThatThrownBy(() -> compiler.compile(edge(Map.of(
                "hidden", Map.of("source", "$.hidden", "required", true),
                "known", Map.of("source", "$.absent", "required", true),
                "locked", Map.of("source", "$.safe", "required", true),
                "missing", Map.of("source", "$.safe", "required", true),
                "nonnull", Map.of("source", "$.optional", "required", true),
                "typed", Map.of("source", "$.names", "required", true)
        )), request("source"), request("target")))
                .isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                .hasMessage("Workflow input mapping is invalid")
                .extracting(error -> ((WorkflowEdgeInputMappingValidationException) error).problems())
                .satisfies(problems -> assertThat(problems).containsExactly(
                        diagnostic("WORKFLOW_INPUT_MAPPING_SOURCE_NOT_EXPOSABLE",
                                "Input mapping source is not exposable", "source", "hidden"),
                        diagnostic("WORKFLOW_INPUT_MAPPING_SOURCE_PATH_UNKNOWN",
                                "Input mapping source path is unavailable", "source", "known"),
                        diagnostic("WORKFLOW_INPUT_MAPPING_TARGET_NOT_WRITABLE",
                                "Input mapping target is not writable", "targetPath", "locked"),
                        diagnostic("WORKFLOW_INPUT_MAPPING_TARGET_PATH_UNKNOWN",
                                "Input mapping target path is unavailable", "targetPath", "missing"),
                        diagnostic("WORKFLOW_INPUT_MAPPING_REQUIRED_TARGET_MISSING",
                                "Required input mapping target is missing", "required", "mustMap"),
                        diagnostic("WORKFLOW_INPUT_MAPPING_NULLABILITY_INCOMPATIBLE",
                                "Input mapping nullability is incompatible", "required", "nonnull"),
                        diagnostic("WORKFLOW_INPUT_MAPPING_TYPE_INCOMPATIBLE",
                                "Input mapping types are incompatible", "source", "typed")
                ));
        assertThat(calls).hasValue(2);
    }

    @Test
    void compilerNeverEchoesSentinelsActuallyPresentInMaliciousSourceOrWire() {
        String sentinel = "ROUND4_RAW_SOURCE_SECRET_81fe";
        record MaliciousWire(
                Map<String, Object> mapping,
                List<WorkflowEdgeInputMappingValidationException.Problem> expected
        ) {}
        List<MaliciousWire> cases = List.of(
                new MaliciousWire(
                        Map.of("target.safe", Map.of("source", "$." + sentinel + "[0]", "required", true)),
                        List.of(diagnostic("WORKFLOW_INPUT_MAPPING_PATH_INVALID",
                                "Input mapping path is invalid", "source", "target.safe"))
                ),
                new MaliciousWire(
                        Map.of(sentinel + "[0]", Map.of("literal", sentinel)),
                        List.of(
                                diagnostic("WORKFLOW_INPUT_MAPPING_PATH_INVALID",
                                        "Input mapping path is invalid", "targetPath", null),
                                diagnostic("WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID",
                                        "Input mapping entry is invalid", "inputMapping", null)
                        )
                )
        );
        AtomicInteger calls = new AtomicInteger();
        WorkflowEdgeInputMappingCompiler compiler = compiler(request -> {
            calls.incrementAndGet();
            return Optional.of(contract());
        });
        for (MaliciousWire malicious : cases) {
            assertThatThrownBy(() -> compiler.compile(edge(malicious.mapping()), request("source"), request("target")))
                    .isInstanceOf(WorkflowEdgeInputMappingValidationException.class)
                    .satisfies(error -> {
                        assertThat(error.getMessage()).isEqualTo("Workflow input mapping is invalid").doesNotContain(sentinel);
                        assertThat(error.toString()).isEqualTo(
                                "io.saasforge.workflow.core.graph.WorkflowEdgeInputMappingValidationException: "
                                        + "Workflow input mapping is invalid"
                        ).doesNotContain(sentinel);
                        assertThat(error.getCause()).isNull();
                        assertThat(error.getSuppressed()).isEmpty();
                        List<WorkflowEdgeInputMappingValidationException.Problem> problems =
                                ((WorkflowEdgeInputMappingValidationException) error).problems();
                        assertThat(problems).containsExactlyElementsOf(malicious.expected());
                        assertThat(problems.toString()).doesNotContain(sentinel);
                        assertThat(problems).allSatisfy(problem -> {
                            assertThat(problem.code()).doesNotContain(sentinel);
                            assertThat(problem.message()).doesNotContain(sentinel);
                            assertThat(problem.field()).doesNotContain(sentinel);
                            if (problem.validTargetPath() != null) {
                                assertThat(problem.validTargetPath()).doesNotContain(sentinel);
                            }
                        });
                    });
            assertThat(calls).hasValue(0);
        }
    }

    private static WorkflowDataSchema schemaWithClassification(
            WorkflowDataClassification classification,
            boolean exposable
    ) {
        return new WorkflowDataSchema(
                "source", "v1", WorkflowDataClassification.NORMAL, false,
                List.of(new WorkflowDataField(
                        "value", WorkflowDataType.STRING, null, true, false, classification, exposable, false
                ))
        );
    }

    private static WorkflowDataField typedField(
            String path,
            WorkflowDataType type,
            boolean required,
            boolean nullable,
            boolean exposable,
            boolean writable
    ) {
        return new WorkflowDataField(
                path,
                type,
                type == WorkflowDataType.LIST ? WorkflowDataType.STRING : null,
                required,
                nullable,
                WorkflowDataClassification.NORMAL,
                exposable,
                writable
        );
    }

    private static io.saasforge.workflow.core.WorkflowNodeTemplate node(String key, WorkflowNodeType type) {
        return new io.saasforge.workflow.core.WorkflowNodeTemplate(
                key, key, type, WorkflowOwnerType.PLATFORM, key, 1, false,
                Map.of(), Map.of(), Map.of(), Map.of()
        );
    }

    private static WorkflowEdgeInputMappingCompiler compiler(WorkflowNodeDataContractProvider provider) {
        return new WorkflowEdgeInputMappingCompiler(List.of(provider));
    }

    private static WorkflowEdgeInputMappingCompiler compiler(
            WorkflowNodeDataContract source,
            WorkflowNodeDataContract target
    ) {
        return compiler(request -> Optional.of(request.node().nodeKey().equals("source") ? source : target));
    }

    private static WorkflowGraphEdge edge(Map<String, Object> mapping) {
        return new WorkflowGraphEdge("edge", "source", "success", "target", mapping);
    }

    private static WorkflowGraphEdge edge(String sourcePort, Map<String, Object> mapping) {
        return new WorkflowGraphEdge("edge", "source", sourcePort, "target", mapping);
    }

    private static WorkflowEdgeInputMapping.Entry directEntry(String target) {
        return new WorkflowEdgeInputMapping.Entry(
                List.of(target), List.of("source"), true,
                WorkflowDataType.STRING, null, false, WorkflowDataType.STRING, null, false
        );
    }

    private static WorkflowEdgeInputMappingValidationException.Problem diagnostic(
            String code,
            String message,
            String field,
            String targetPath
    ) {
        return new WorkflowEdgeInputMappingValidationException.Problem(code, message, field, targetPath);
    }

    private static Map<String, Object> orderedMap(String firstKey, Object firstValue, String secondKey, Object secondValue) {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put(firstKey, firstValue);
        result.put(secondKey, secondValue);
        return result;
    }

    private static WorkflowNodeDataContractRequest request(String nodeKey) {
        return new WorkflowNodeDataContractRequest(
                1L, 3L, "flow", 1, WorkflowNodeDataContractResolverTest.node(nodeKey)
        );
    }

    private static WorkflowNodeDataContract contract() {
        WorkflowDataSchema schema = schema("schema", field("value", WorkflowDataType.STRING, true, false, true, true));
        return new WorkflowNodeDataContract(schema, Map.of("success", schema));
    }

    private static WorkflowDataSchema schema(String key, WorkflowDataField... fields) {
        return new WorkflowDataSchema(key, "v1", WorkflowDataClassification.NORMAL, true, List.of(fields));
    }

    private static WorkflowDataField field(
            String path,
            WorkflowDataType type,
            boolean required,
            boolean nullable,
            boolean exposable,
            boolean writable
    ) {
        return new WorkflowDataField(
                path, type, null, required, nullable, WorkflowDataClassification.NORMAL, exposable, writable
        );
    }
}
