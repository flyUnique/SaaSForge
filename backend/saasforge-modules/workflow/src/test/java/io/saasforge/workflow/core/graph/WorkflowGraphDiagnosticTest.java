package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class WorkflowGraphDiagnosticTest {
    @ParameterizedTest(name = "{0}")
    @MethodSource("failures")
    void retainsRejectionClassAndProseWhileAddingClosedLocation(Case example) {
        Throwable failure = catchThrowable(() -> new WorkflowGraphCompiler().compile(example.template()));
        assertThat(failure).isExactlyInstanceOf(WorkflowGraphValidationException.class).hasMessage(example.oldMessage());
        assertThat(java.util.Arrays.stream(failure.getClass().getMethods()).map(java.lang.reflect.Method::getName))
                .as("topology failures expose structured facts").contains("diagnostic");
        assertThat(failure).extracting("diagnostic.kind").asString().isEqualTo(example.kind());
        assertThat(failure).extracting("diagnostic.nodeKey").isEqualTo(example.node());
        assertThat(failure).extracting("diagnostic.edgeKey").isEqualTo(example.edge());
        var projected = io.saasforge.workflow.core.template.WorkflowTemplateDiagnosticMapper.topology((WorkflowGraphValidationException) failure);
        assertThat(projected.code()).isEqualTo("WORKFLOW_TEMPLATE_INVALID");
        assertThat(projected.message()).isEqualTo(publicFacts().get(example.kind()).getFirst());
        assertThat(projected.field()).isEqualTo(publicFacts().get(example.kind()).getLast());
        assertThat(projected.nodeKey()).isEqualTo(example.node());
        assertThat(projected.edgeKey()).isEqualTo(example.edge());
    }

    @Test
    void unknownOldStringExceptionsNeverExposeTheirMessageOrReadOverriddenAccessors() {
        var old = new WorkflowGraphValidationException("SECRET provider path") {
            @Override public String getMessage() { throw new AssertionError("must not read exception prose"); }
        };
        var error = io.saasforge.workflow.core.template.WorkflowTemplateDiagnosticMapper.topology(old);
        assertThat(error).isEqualTo(new io.saasforge.workflow.core.template.WorkflowTemplateValidationResult.Error(
                "WORKFLOW_TEMPLATE_INVALID", "Workflow graph is invalid", null, null, "graphDefinition"));
        assertThat(new WorkflowGraphDiagnostic(WorkflowGraphDiagnostic.Kind.NODE_KEY_DUPLICATE, " invalid ", "\uD800").nodeKey()).isNull();
        assertThat(new WorkflowGraphDiagnostic(WorkflowGraphDiagnostic.Kind.NODE_KEY_DUPLICATE, " invalid ", "\uD800").edgeKey()).isNull();
    }

    private static Map<String, List<String>> publicFacts() {
        return Map.ofEntries(
                Map.entry("NODES_EMPTY", List.of("GRAPH workflow template must contain nodes", "nodes")),
                Map.entry("NODE_KEY_DUPLICATE", List.of("GRAPH workflow node keys must be unique", "nodeKey")),
                Map.entry("NODE_TYPE_DISABLED", List.of("Workflow node type is not enabled", "nodeType")),
                Map.entry("LOOP_CONFIG_INVALID", List.of("Workflow LOOP configuration is invalid", "config")),
                Map.entry("START_COUNT_INVALID", List.of("GRAPH workflow must contain exactly one START", "nodes")),
                Map.entry("END_MISSING", List.of("GRAPH workflow must contain at least one END", "nodes")),
                Map.entry("EDGE_KEY_DUPLICATE", List.of("GRAPH workflow edge keys must be unique", "edgeKey")),
                Map.entry("EDGE_SOURCE_INVALID", List.of("GRAPH workflow edge source node is unavailable", "sourceNodeKey")),
                Map.entry("EDGE_TARGET_INVALID", List.of("GRAPH workflow edge target node is unavailable", "targetNodeKey")),
                Map.entry("MULTIPLE_INCOMING_INVALID", List.of("GRAPH workflow multiple incoming edges must target JOIN or LOOP", "edges")),
                Map.entry("JOIN_CONFIG_INVALID", List.of("Workflow JOIN configuration is invalid", "config")),
                Map.entry("APPROVAL_CONFIG_INVALID", List.of("Workflow APPROVAL configuration is invalid", "config")),
                Map.entry("LOOP_PORTS_INVALID", List.of("LOOP must publish body and done ports", "sourcePort")),
                Map.entry("NODE_UNREACHABLE", List.of("GRAPH workflow contains unreachable nodes", "nodes")),
                Map.entry("PLAIN_CYCLE", List.of("GRAPH workflow contains a cycle without explicit LOOP scope", "edges")));
    }

    static Stream<Case> failures() {
        var start = node("start", WorkflowNodeType.START);
        var end = node("end", WorkflowNodeType.END);
        var join = node("join", WorkflowNodeType.JOIN);
        var body = node("body", WorkflowNodeType.FORM);
        return Stream.of(
                new Case("NODES_EMPTY", graph(List.of(), List.of()), "GRAPH workflow template must contain nodes", null, null),
                new Case("NODE_KEY_DUPLICATE", graph(List.of(start, start), List.of()), "GRAPH workflow node keys must be unique", "start", null),
                new Case("NODE_TYPE_DISABLED", graph(List.of(start, node("sub", WorkflowNodeType.SUB_WORKFLOW), end), List.of()), "SUB_WORKFLOW is not enabled", "sub", null),
                new Case("LOOP_CONFIG_INVALID", graph(List.of(start, node("loop", WorkflowNodeType.LOOP), end), List.of()), "LOOP maxIterations must be configured: loop", "loop", null),
                new Case("START_COUNT_INVALID", graph(List.of(end), List.of()), "GRAPH workflow must contain exactly one START", null, null),
                new Case("END_MISSING", graph(List.of(start), List.of()), "GRAPH workflow must contain at least one END", null, null),
                new Case("EDGE_KEY_DUPLICATE", graph(List.of(start, end), List.of(edge("a", "start", "end"), edge("a", "start", "end"))), "GRAPH workflow edge keys must be unique", "start", "a"),
                new Case("EDGE_SOURCE_INVALID", graph(List.of(start, end), List.of(edge("a", "missing", "end"))), "GRAPH workflow edges must reference existing nodes", "end", "a"),
                new Case("EDGE_TARGET_INVALID", graph(List.of(start, end), List.of(edge("a", "start", "missing"))), "GRAPH workflow edges must reference existing nodes", "start", "a"),
                new Case("MULTIPLE_INCOMING_INVALID", graph(List.of(start, end), List.of(edge("a", "start", "end"), edge("b", "start", "end"))), "GRAPH workflow multiple incoming edges must target JOIN or LOOP", "end", null),
                new Case("JOIN_CONFIG_INVALID", graph(List.of(start, node("join", WorkflowNodeType.JOIN, Map.of("joinMode", "SECRET")), end),
                        List.of(edge("a", "start", "join"), edge("b", "join", "end"))), "JOIN joinMode must be one of ALL, ANY or N_OF: join", "join", null),
                new Case("APPROVAL_CONFIG_INVALID", graph(List.of(start, node("approval", WorkflowNodeType.APPROVAL, Map.of("policy", Map.of("mode", "FIRST_DECISION"), "assigneePolicy", Map.of("userIds", List.of("1")), "deadline", Map.of("mode", "RELATIVE", "seconds", 0))), end),
                        List.of(edge("a", "start", "approval"), edge("b", "approval", "end"))), "APPROVAL deadline seconds must be between 1 and 31536000: approval", "approval", null),
                new Case("LOOP_PORTS_INVALID", graph(List.of(start, node("loop", WorkflowNodeType.LOOP, Map.of("maxIterations", 3)), end),
                        List.of(edge("a", "start", "loop"), edge("b", "loop", "end"))), "LOOP must publish body and done ports: loop", "loop", null),
                new Case("NODE_UNREACHABLE", graph(List.of(start, node("z", WorkflowNodeType.FORM), node("a", WorkflowNodeType.FORM), end),
                        List.of(edge("first", "start", "end"))), "GRAPH workflow contains unreachable nodes", "z", null),
                new Case("PLAIN_CYCLE", graph(List.of(start, join, body, end), List.of(edge("a", "start", "join"), edge("b", "join", "body"),
                        edge("c", "body", "join"), edge("d", "body", "end"))), "GRAPH workflow contains a cycle without explicit LOOP scope", "body", "c"));
    }

    private static WorkflowTemplate graph(List<WorkflowNodeTemplate> nodes, List<WorkflowGraphEdge> edges) {
        return new WorkflowTemplate(null, 22L, null, "flow", "Flow", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT, null, nodes, Map.of(), new WorkflowGraphDefinition(edges, Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowGraphDiagnosticTest"), java.time.Instant.EPOCH));
    }
    private static WorkflowNodeTemplate node(String key, WorkflowNodeType type) { return node(key, type, Map.of()); }
    private static WorkflowNodeTemplate node(String key, WorkflowNodeType type, Map<String, Object> config) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "", 10, true, Map.of(), Map.of(), config, Map.of());
    }
    private static WorkflowGraphEdge edge(String key, String source, String target) { return new WorkflowGraphEdge(key, source, "done", target, Map.of()); }
    record Case(String kind, WorkflowTemplate template, String oldMessage, String node, String edge) {
        @Override public String toString() { return kind; }
    }
}
