package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowGraphCompilerTest {

    private final WorkflowGraphCompiler compiler = new WorkflowGraphCompiler();

    @Test
    void rejectsGraphWithoutSingleStart() {
        WorkflowTemplate template = graphTemplate(
                List.of(formNode("profile", 10), endNode("done", 20)),
                List.of(edge("profile_to_done", "profile", "ok", "done"))
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("exactly one START");
    }

    @Test
    void rejectsNonJoinNodeWithMultipleIncomingEdges() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        formNode("a", 20),
                        formNode("b", 30),
                        formNode("target", 40),
                        endNode("done", 50)
                ),
                List.of(
                        edge("start_a", "start", "a", "a"),
                        edge("start_b", "start", "b", "b"),
                        edge("a_target", "a", "ok", "target"),
                        edge("b_target", "b", "ok", "target"),
                        edge("target_done", "target", "ok", "done")
                )
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("multiple incoming edges must target JOIN");
    }

    @Test
    void compilesReachableGraphWithStartAndEnd() {
        WorkflowTemplate template = graphTemplate(
                List.of(startNode("start", 10), formNode("profile", 20), endNode("done", 30)),
                List.of(
                        edge("start_profile", "start", "ok", "profile"),
                        edge("profile_done", "profile", "submitted", "done")
                )
        );

        CompiledWorkflowGraph compiled = compiler.compile(template);

        assertThat(compiled.startNodeKey()).isEqualTo("start");
        assertThat(compiled.endNodeKeys()).containsExactly("done");
        assertThat(compiled.outgoingEdges("profile"))
                .extracting(WorkflowGraphEdge::sourcePort)
                .containsExactly("submitted");
    }

    @Test
    void compilesLegacyConditionWithConditionKeyAndCustomPublishedPorts() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        node("legacy_route", WorkflowNodeType.CONDITION, 20, Map.of(
                                "conditionKey", "legacy-risk-route",
                                "legacyConditionOptions", Map.of("version", 1)
                        )),
                        endNode("manual_done", 30),
                        endNode("automatic_done", 40)
                ),
                List.of(
                        edge("start_route", "start", "ok", "legacy_route"),
                        edge("route_manual", "legacy_route", "manual_review", "manual_done"),
                        edge("route_automatic", "legacy_route", "automatic_review", "automatic_done")
                )
        );

        CompiledWorkflowGraph compiled = compiler.compile(template);

        assertThat(compiled.outgoingEdges("legacy_route"))
                .extracting(WorkflowGraphEdge::sourcePort)
                .containsExactly("manual_review", "automatic_review");
    }

    @Test
    void rejectsJoinWithUnsupportedMode() {
        WorkflowTemplate template = forkJoinTemplate(Map.of("joinMode", "SOME"));

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("JOIN joinMode must be one of ALL, ANY or N_OF: join_reviews");
    }

    @Test
    void rejectsJoinNOfRequiredArrivalsAboveIncomingEdges() {
        WorkflowTemplate template = forkJoinTemplate(Map.of(
                "joinMode",
                "N_OF",
                "requiredArrivals",
                3
        ));

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("JOIN requiredArrivals cannot exceed incoming edges: join_reviews");
    }

    @Test
    void rejectsApprovalWithMissingQuorumAtPublishTime() {
        WorkflowTemplate template = approvalTemplate(Map.of(
                "policy",
                Map.of("mode", "APPROVE_QUORUM"),
                "assigneePolicy",
                Map.of("userIds", List.of("1001", "1002")),
                "deadline",
                Map.of("mode", "RELATIVE", "seconds", 60)
        ));

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("APPROVAL policy fields do not match its mode: approval");
    }

    @Test
    void rejectsApprovalTimeoutPortThatIsNotPublishedAsOutgoingEdge() {
        WorkflowTemplate template = approvalTemplate(Map.of(
                "policy",
                Map.of("mode", "FIRST_DECISION"),
                "assigneePolicy",
                Map.of("userIds", List.of("1001")),
                "deadline",
                Map.of("mode", "RELATIVE", "seconds", 60),
                "timeoutPort",
                "timeout"
        ));

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("APPROVAL timeoutPort must reference a published outgoing port: approval");
    }

    @Test
    void rejectsLoopWithInvalidMaxNodeExecutions() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        node("repeat_loop", WorkflowNodeType.LOOP, 20, Map.of(
                                "maxIterations",
                                2,
                                "maxNodeExecutions",
                                1.5D
                        )),
                        node("repeat_task", WorkflowNodeType.TOOL, 30),
                        endNode("done", 40)
                ),
                List.of(
                        edge("start_loop", "start", "ok", "repeat_loop"),
                        edge("loop_body", "repeat_loop", "body", "repeat_task"),
                        edge("task_loop", "repeat_task", "ok", "repeat_loop"),
                        edge("loop_done", "repeat_loop", "done", "done")
                )
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("LOOP maxNodeExecutions must be an integer: repeat_loop");
    }

    @Test
    void rejectsLoopWithInvalidMaxElapsedTimeSeconds() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        node("repeat_loop", WorkflowNodeType.LOOP, 20, Map.of(
                                "maxIterations",
                                2,
                                "maxElapsedTimeSeconds",
                                0
                        )),
                        node("repeat_task", WorkflowNodeType.TOOL, 30),
                        endNode("done", 40)
                ),
                List.of(
                        edge("start_loop", "start", "ok", "repeat_loop"),
                        edge("loop_body", "repeat_loop", "body", "repeat_task"),
                        edge("task_loop", "repeat_task", "ok", "repeat_loop"),
                        edge("loop_done", "repeat_loop", "done", "done")
                )
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("LOOP maxElapsedTimeSeconds must be positive: repeat_loop");
    }

    @Test
    void rejectsLoopWithUnsupportedOutputStrategy() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        node("repeat_loop", WorkflowNodeType.LOOP, 20, Map.of(
                                "maxIterations",
                                2,
                                "outputStrategy",
                                "MERGE"
                        )),
                        node("repeat_task", WorkflowNodeType.TOOL, 30),
                        endNode("done", 40)
                ),
                List.of(
                        edge("start_loop", "start", "ok", "repeat_loop"),
                        edge("loop_body", "repeat_loop", "body", "repeat_task"),
                        edge("task_loop", "repeat_task", "ok", "repeat_loop"),
                        edge("loop_done", "repeat_loop", "done", "done")
                )
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("LOOP outputStrategy must be one of LAST, COLLECT or REDUCE: repeat_loop");
    }

    @Test
    void loopReduceRequiresReducerKey() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        node("repeat_loop", WorkflowNodeType.LOOP, 20, Map.of(
                                "maxIterations",
                                2,
                                "outputStrategy",
                                "REDUCE"
                        )),
                        node("repeat_task", WorkflowNodeType.TOOL, 30),
                        endNode("done", 40)
                ),
                List.of(
                        edge("start_loop", "start", "ok", "repeat_loop"),
                        edge("loop_body", "repeat_loop", "body", "repeat_task"),
                        edge("task_loop", "repeat_task", "ok", "repeat_loop"),
                        edge("loop_done", "repeat_loop", "done", "done")
                )
        );

        assertThatThrownBy(() -> new WorkflowGraphCompiler(WorkflowLoopReducerRegistry.empty()).compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("LOOP REDUCE reducerKey must be configured: repeat_loop");
    }

    @Test
    void loopReduceRejectsUnknownReducerKey() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        node("repeat_loop", WorkflowNodeType.LOOP, 20, Map.of(
                                "maxIterations",
                                2,
                                "outputStrategy",
                                "REDUCE",
                                "reducerKey",
                                "missing"
                        )),
                        node("repeat_task", WorkflowNodeType.TOOL, 30),
                        endNode("done", 40)
                ),
                List.of(
                        edge("start_loop", "start", "ok", "repeat_loop"),
                        edge("loop_body", "repeat_loop", "body", "repeat_task"),
                        edge("task_loop", "repeat_task", "ok", "repeat_loop"),
                        edge("loop_done", "repeat_loop", "done", "done")
                )
        );

        assertThatThrownBy(() -> new WorkflowGraphCompiler(WorkflowLoopReducerRegistry.empty()).compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("LOOP REDUCE reducer is not registered: missing");
    }

    @Test
    void nestedLoopIsAcceptedWhenBothLoopsAreExplicitlyBounded() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        loopNode("outer_loop", 20, 2),
                        loopNode("inner_loop", 30, 2),
                        node("inner_task", WorkflowNodeType.TOOL, 40),
                        endNode("done", 50)
                ),
                List.of(
                        edge("start_outer", "start", "ok", "outer_loop"),
                        edge("outer_body", "outer_loop", "body", "inner_loop"),
                        edge("inner_body", "inner_loop", "body", "inner_task"),
                        edge("inner_task_loop", "inner_task", "ok", "inner_loop"),
                        edge("inner_done_outer", "inner_loop", "done", "outer_loop"),
                        edge("outer_done", "outer_loop", "done", "done")
                )
        );

        CompiledWorkflowGraph compiled = compiler.compile(template);

        assertThat(compiled.outgoingEdges("outer_loop"))
                .extracting(WorkflowGraphEdge::sourcePort)
                .containsExactly("body", "done");
        assertThat(compiled.outgoingEdges("inner_loop"))
                .extracting(WorkflowGraphEdge::sourcePort)
                .containsExactly("body", "done");
        assertThat(compiled.incomingEdges("outer_loop"))
                .extracting(WorkflowGraphEdge::edgeKey)
                .containsExactlyInAnyOrder("start_outer", "inner_done_outer");
    }

    @Test
    void allowsExplicitLoopBackToLoopNodeWithMaxIterations() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        loopNode("repeat_loop", 20, 2),
                        node("repeat_task", WorkflowNodeType.TOOL, 30),
                        endNode("done", 40)
                ),
                List.of(
                        edge("start_loop", "start", "ok", "repeat_loop"),
                        edge("loop_body", "repeat_loop", "body", "repeat_task"),
                        edge("task_loop", "repeat_task", "ok", "repeat_loop"),
                        edge("loop_done", "repeat_loop", "done", "done")
                )
        );

        CompiledWorkflowGraph compiled = compiler.compile(template);

        assertThat(compiled.incomingEdges("repeat_loop"))
                .extracting(WorkflowGraphEdge::edgeKey)
                .containsExactlyInAnyOrder("start_loop", "task_loop");
        assertThat(compiled.outgoingEdges("repeat_loop"))
                .extracting(WorkflowGraphEdge::sourcePort)
                .containsExactly("body", "done");
    }

    @Test
    void rejectsLoopWithoutMaxIterations() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        node("repeat_loop", WorkflowNodeType.LOOP, 20),
                        node("repeat_task", WorkflowNodeType.TOOL, 30),
                        endNode("done", 40)
                ),
                List.of(
                        edge("start_loop", "start", "ok", "repeat_loop"),
                        edge("loop_body", "repeat_loop", "body", "repeat_task"),
                        edge("task_loop", "repeat_task", "ok", "repeat_loop"),
                        edge("loop_done", "repeat_loop", "done", "done")
                )
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("LOOP maxIterations must be configured");
    }

    @Test
    void rejectsLoopWithoutBodyAndDonePorts() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        loopNode("repeat_loop", 20, 2),
                        endNode("done", 30)
                ),
                List.of(
                        edge("start_loop", "start", "ok", "repeat_loop"),
                        edge("loop_done", "repeat_loop", "done", "done")
                )
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("LOOP must publish body and done ports");
    }

    @Test
    void rejectsSubWorkflowUntilEnabled() {
        WorkflowTemplate template = graphTemplate(
                List.of(startNode("start", 10), node("nested", WorkflowNodeType.SUB_WORKFLOW, 20), endNode("done", 30)),
                List.of(
                        edge("start_nested", "start", "ok", "nested"),
                        edge("nested_done", "nested", "ok", "done")
                )
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("SUB_WORKFLOW is not enabled");
    }

    @Test
    void missingEndTakesPrecedenceOverDanglingEdge() {
        WorkflowTemplate template = graphTemplate(
                List.of(startNode("start", 10)),
                List.of(edge("start_missing", "start", "ok", "missing"))
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOfSatisfying(WorkflowGraphValidationException.class, exception -> {
                    assertThat(exception.diagnostic().kind()).isEqualTo(WorkflowGraphDiagnostic.Kind.END_MISSING);
                    assertThat(exception.diagnostic().nodeKey()).isNull();
                    assertThat(exception.diagnostic().edgeKey()).isNull();
                })
                .hasMessageContaining("at least one END");
    }

    @Test
    void loopReduceReducerLookupTakesPrecedenceOverMissingEnd() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        node("repeat_loop", WorkflowNodeType.LOOP, 20, Map.of(
                                "maxIterations",
                                2,
                                "outputStrategy",
                                "REDUCE",
                                "reducerKey",
                                "missing"
                        ))
                ),
                List.of(edge("start_loop", "start", "ok", "repeat_loop"))
        );

        assertThatThrownBy(() -> new WorkflowGraphCompiler(WorkflowLoopReducerRegistry.empty()).compile(template))
                .isInstanceOfSatisfying(WorkflowGraphValidationException.class, exception ->
                        assertThat(exception.diagnostic().kind()).isEqualTo(WorkflowGraphDiagnostic.Kind.LOOP_CONFIG_INVALID))
                .hasMessageContaining("LOOP REDUCE reducer is not registered: missing");
    }

    @Test
    void unreachableNodeTakesPrecedenceOverPlainCycle() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        endNode("done", 20),
                        node("unreachable_a", WorkflowNodeType.TOOL, 30),
                        node("unreachable_b", WorkflowNodeType.TOOL, 40)
                ),
                List.of(
                        edge("start_done", "start", "ok", "done"),
                        edge("a_b", "unreachable_a", "ok", "unreachable_b"),
                        edge("b_a", "unreachable_b", "ok", "unreachable_a")
                )
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOfSatisfying(WorkflowGraphValidationException.class, exception -> {
                    assertThat(exception.diagnostic().kind()).isEqualTo(WorkflowGraphDiagnostic.Kind.NODE_UNREACHABLE);
                    assertThat(exception.diagnostic().nodeKey()).isEqualTo("unreachable_a");
                    assertThat(exception.diagnostic().edgeKey()).isNull();
                })
                .hasMessageContaining("unreachable nodes");
    }

    @Test
    void acceptsExplicitLoopBackedgeAndExtraLoopPorts() {
        WorkflowTemplate template = graphTemplate(
                List.of(
                        startNode("start", 10),
                        loopNode("repeat_loop", 20, 2),
                        node("repeat_task", WorkflowNodeType.TOOL, 30),
                        endNode("done", 40),
                        endNode("failed", 50)
                ),
                List.of(
                        edge("start_loop", "start", "ok", "repeat_loop"),
                        edge("loop_body", "repeat_loop", "body", "repeat_task"),
                        edge("task_loop", "repeat_task", "ok", "repeat_loop"),
                        edge("loop_done", "repeat_loop", "done", "done"),
                        edge("loop_failed", "repeat_loop", "failed", "failed")
                )
        );

        CompiledWorkflowGraph compiled = compiler.compile(template);

        assertThat(compiled.outgoingEdges("repeat_loop"))
                .extracting(WorkflowGraphEdge::sourcePort)
                .containsExactly("body", "done", "failed");
        assertThat(compiled.incomingEdges("repeat_loop"))
                .extracting(WorkflowGraphEdge::edgeKey)
                .containsExactlyInAnyOrder("start_loop", "task_loop");
    }

    @Test
    void endOutgoingEdgeIsRetainedInCompiledAdjacency() {
        WorkflowTemplate template = graphTemplate(
                List.of(startNode("start", 10), endNode("done", 20), formNode("after_done", 30)),
                List.of(
                        edge("start_done", "start", "ok", "done"),
                        edge("done_after", "done", "debug", "after_done")
                )
        );

        CompiledWorkflowGraph compiled = compiler.compile(template);

        assertThat(compiled.outgoingEdges("done"))
                .extracting(WorkflowGraphEdge::edgeKey)
                .containsExactly("done_after");
        assertThat(compiled.incomingEdges("after_done"))
                .extracting(WorkflowGraphEdge::edgeKey)
                .containsExactly("done_after");
    }

    @Test
    void duplicateNodeDiagnosticKeepsExistingOrderAndSafeIdentity() {
        WorkflowTemplate template = graphTemplate(
                List.of(startNode("start", 10), formNode("profile", 20), formNode("profile", 30), endNode("done", 40)),
                List.of(edge("start_done", "start", "ok", "done"))
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOfSatisfying(WorkflowGraphValidationException.class, exception -> {
                    assertThat(exception.diagnostic().kind()).isEqualTo(WorkflowGraphDiagnostic.Kind.NODE_KEY_DUPLICATE);
                    assertThat(exception.diagnostic().nodeKey()).isEqualTo("profile");
                    assertThat(exception.diagnostic().edgeKey()).isNull();
                })
                .hasMessageContaining("node keys must be unique");
    }

    @Test
    void duplicateEdgeDiagnosticKeepsExistingOrderAndSafeIdentity() {
        WorkflowTemplate template = graphTemplate(
                List.of(startNode("start", 10), formNode("profile", 20), endNode("done", 30)),
                List.of(
                        edge("duplicate", "start", "ok", "profile"),
                        edge("duplicate", "missing", "ok", "done")
                )
        );

        assertThatThrownBy(() -> compiler.compile(template))
                .isInstanceOfSatisfying(WorkflowGraphValidationException.class, exception -> {
                    assertThat(exception.diagnostic().kind()).isEqualTo(WorkflowGraphDiagnostic.Kind.EDGE_KEY_DUPLICATE);
                    assertThat(exception.diagnostic().nodeKey()).isNull();
                    assertThat(exception.diagnostic().edgeKey()).isEqualTo("duplicate");
                })
                .hasMessageContaining("edge keys must be unique");
    }

    private WorkflowTemplate graphTemplate(List<WorkflowNodeTemplate> nodes, List<WorkflowGraphEdge> edges) {
        return new WorkflowTemplate(null, 1L, 2L, "agent_onboarding", "Agent Onboarding", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT, null, nodes, Map.of(), new WorkflowGraphDefinition(edges, Map.of("maxNodes", 20), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowGraphCompilerTest"), java.time.Instant.EPOCH));
    }

    private WorkflowTemplate forkJoinTemplate(Map<String, Object> joinConfig) {
        return graphTemplate(
                List.of(
                        startNode("start", 10),
                        node("fork_reviews", WorkflowNodeType.FORK, 20),
                        node("legal_review", WorkflowNodeType.TOOL, 30),
                        node("finance_review", WorkflowNodeType.TOOL, 40),
                        node("join_reviews", WorkflowNodeType.JOIN, 50, joinConfig),
                        endNode("done", 60)
                ),
                List.of(
                        edge("start_fork", "start", "ok", "fork_reviews"),
                        edge("fork_legal", "fork_reviews", "legal", "legal_review"),
                        edge("fork_finance", "fork_reviews", "finance", "finance_review"),
                        edge("legal_join", "legal_review", "ok", "join_reviews"),
                        edge("finance_join", "finance_review", "ok", "join_reviews"),
                        edge("join_done", "join_reviews", "ok", "done")
                )
        );
    }

    private WorkflowTemplate approvalTemplate(Map<String, Object> approvalConfig) {
        return graphTemplate(
                List.of(
                        startNode("start", 10),
                        node("approval", WorkflowNodeType.APPROVAL, 20, approvalConfig),
                        endNode("done", 30),
                        endNode("rejected", 40)
                ),
                List.of(
                        edge("start_approval", "start", "ok", "approval"),
                        edge("approval_done", "approval", "approved", "done"),
                        edge("approval_rejected", "approval", "rejected", "rejected")
                )
        );
    }

    private WorkflowGraphEdge edge(String edgeKey, String sourceNodeKey, String sourcePort, String targetNodeKey) {
        return new WorkflowGraphEdge(edgeKey, sourceNodeKey, sourcePort, targetNodeKey, Map.of());
    }

    private WorkflowNodeTemplate startNode(String nodeKey, int sortNo) {
        return node(nodeKey, WorkflowNodeType.START, sortNo);
    }

    private WorkflowNodeTemplate formNode(String nodeKey, int sortNo) {
        return node(nodeKey, WorkflowNodeType.FORM, sortNo);
    }

    private WorkflowNodeTemplate endNode(String nodeKey, int sortNo) {
        return node(nodeKey, WorkflowNodeType.END, sortNo);
    }

    private WorkflowNodeTemplate loopNode(String nodeKey, int sortNo, int maxIterations) {
        return node(nodeKey, WorkflowNodeType.LOOP, sortNo, Map.of("maxIterations", maxIterations));
    }

    private WorkflowNodeTemplate node(String nodeKey, WorkflowNodeType nodeType, int sortNo) {
        return node(nodeKey, nodeType, sortNo, Map.of());
    }

    private WorkflowNodeTemplate node(
            String nodeKey,
            WorkflowNodeType nodeType,
            int sortNo,
            Map<String, Object> config
    ) {
        return new WorkflowNodeTemplate(
                nodeKey,
                "Node " + nodeKey,
                nodeType,
                WorkflowOwnerType.PLATFORM,
                "workflow." + nodeKey,
                sortNo,
                true,
                Map.of(),
                Map.of(),
                config,
                Map.of()
        );
    }
}
