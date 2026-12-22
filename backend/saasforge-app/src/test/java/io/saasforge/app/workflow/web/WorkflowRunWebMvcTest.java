package io.saasforge.app.workflow.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.app.workflow.application.AcceptWorkflowRunAttemptResultCommand;
import io.saasforge.app.workflow.application.DecideWorkflowRunApprovalCommand;
import io.saasforge.app.workflow.application.DispatchWorkflowRunCommand;
import io.saasforge.app.workflow.application.SaveWorkflowRunFormDraftCommand;
import io.saasforge.app.workflow.application.StartWorkflowRunCommand;
import io.saasforge.app.workflow.application.SubmitWorkflowRunFormCommand;
import io.saasforge.app.workflow.application.WorkflowRunPageQuery;
import io.saasforge.app.workflow.application.WorkflowRunRuntime;
import io.saasforge.app.workflow.application.WorkflowRunApplicationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstancePage;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.GraphWorkflowFormView;
import io.saasforge.workflow.core.runtime.WorkflowApprovalDecision;
import io.saasforge.workflow.core.runtime.WorkflowApprovalPolicy;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTask;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTaskStatus;
import io.saasforge.workflow.core.runtime.WorkflowBranchSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowIterationPath;
import io.saasforge.workflow.core.runtime.WorkflowJoinSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowNodeExecutionResult;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowRuntimeException;
import io.saasforge.workflow.core.runtime.WorkflowRunEvent;
import io.saasforge.workflow.core.runtime.WorkflowToken;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = WorkflowRunController.class,
        properties = {
                "saasforge.auth.token-secret=workflow-run-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class WorkflowRunWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private WorkflowRunApplicationService runService;

    @ParameterizedTest
    @ValueSource(longs = {1L, 9L})
    void exposesGraphHeaderWithoutASequentialCurrentStepWithinTheTrustedApp(long appId) throws Exception {
        WorkflowInstance sequential = new WorkflowInstance(2L, appId, 8001L, "sequential_flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowInstanceStatus.ACTIVE, null, null, null, null, null, 0L, 31L, "sha256:" + "a".repeat(64));
        when(runService.get(any(), eq(8001L))).thenReturn(sequential);

        mockMvc.perform(get("/api/v1/workflows/runs/8001")
                        .header("Authorization", bearer(securityContext(appId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentNodeKey").doesNotExist())
                .andExpect(jsonPath("$.data.sourceAppId").value(Long.toString(appId)))
                .andExpect(jsonPath("$.data.flowMode").value("GRAPH"));

        verify(runService).get(argThat(context -> context.appId().equals(appId) && context.tenantId().equals(2L)), eq(8001L));
    }

    @Test
    void rejectsGraphFormWritesWithoutExplicitNonNegativeVersion() throws Exception {
        for (String suffix : List.of("draft", "submit")) {
            for (String versionField : List.of("", ", \"expectedVersionNo\": null", ", \"expectedVersionNo\": -1")) {
                mockMvc.perform((suffix.equals("draft") ? put("/api/v1/workflows/runs/8001/nodes/9001/draft")
                                : post("/api/v1/workflows/runs/8001/nodes/9001/submit"))
                                .header("Authorization", bearer(securityContext()))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"data\": {}, \"clientRevision\": \"revision\", \"selectedPorts\": [\"ok\"]" + versionField + "}"))
                        .andExpect(status().isBadRequest());
            }
        }
        org.mockito.Mockito.verifyNoInteractions(runService);
    }

    @Test
    void startsGraphRunUsingTrustedContext() throws Exception {
        when(runService.start(any())).thenReturn(run(8001L));

        mockMvc.perform(post("/api/v1/workflows/runs")
                        .header("Authorization", bearer(securityContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "flowCode": "agent_onboarding",
                                  "input": {
                                    "companyName": "Platform Console"
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.runId").value("8001"))
                .andExpect(jsonPath("$.data.flowMode").value("GRAPH"));

        verify(runService).start(argThat(command ->
                command.context().appId().equals(1L)
                        && command.context().tenantId().equals(2L)
                        && command.flowCode().equals("agent_onboarding")
                        && command.inputRefs().equals(Map.of("companyName", "Platform Console"))
        ));
    }

    @Test
    void startRunEndpointRequiresRunStartPermission() throws Exception {
        when(runService.start(any())).thenReturn(run(8001L));

        mockMvc.perform(post("/api/v1/workflows/runs")
                        .header("Authorization", bearer(securityContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "flowCode": "agent_onboarding"
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<AuthorizationRequest> authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), authorization.capture());
        assertThat(authorization.getValue().permissionCode()).isEqualTo("workflow:run:start");
        assertThat(authorization.getValue().resourceCode()).isEqualTo("workflow:run");
        assertThat(authorization.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    @Test
    void startRunEndpointReturnsClearCodeWhenFlowModeIsNotGraph() throws Exception {
        when(runService.start(any())).thenThrow(WorkflowRuntimeException.modeNotSupported(WorkflowFlowMode.GRAPH));

        mockMvc.perform(post("/api/v1/workflows/runs")
                        .header("Authorization", bearer(securityContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "flowCode": "HK_SERVICE_PROVISION"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("WORKFLOW_MODE_NOT_SUPPORTED"));
    }

    @Test
    void listsRunsUsingTrustedScopeAndRuntimeReadPermission() throws Exception {
        when(runService.page(any(), any())).thenReturn(new WorkflowInstancePage(
                List.of(run(8001L), run(8002L, WorkflowInstanceStatus.COMPLETED)),
                2
        ));

        mockMvc.perform(get("/api/v1/workflows/runs")
                        .header("Authorization", bearer(securityContext()))
                        .param("flowCode", "agent_onboarding")
                        .param("status", "ACTIVE")
                        .param("createdFrom", "2026-08-26T00:00:00Z")
                        .param("createdTo", "2026-08-27T00:00:00Z")
                        .param("pageNo", "2")
                        .param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].runId").value("8001"))
                .andExpect(jsonPath("$.data.items[0].flowCode").value("agent_onboarding"))
                .andExpect(jsonPath("$.data.items[1].status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.pageNo").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(10));

        verify(runService).page(argThat((SecurityContext context) ->
                context.appId().equals(1L) && context.tenantId().equals(2L)
        ), argThat((WorkflowRunPageQuery query) ->
                query.flowCode().equals("agent_onboarding")
                        && query.status() == WorkflowInstanceStatus.ACTIVE
                        && query.createdFrom().equals(Instant.parse("2026-08-26T00:00:00Z"))
                        && query.createdTo().equals(Instant.parse("2026-08-27T00:00:00Z"))
                        && query.pageNo() == 2
                        && query.pageSize() == 10
        ));

        ArgumentCaptor<AuthorizationRequest> authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), authorization.capture());
        assertThat(authorization.getValue().permissionCode()).isEqualTo("workflow:run:runtime-read");
        assertThat(authorization.getValue().resourceCode()).isEqualTo("workflow:run");
        assertThat(authorization.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    @Test
    void getsGraphFormByNodeRunIdUsingTrustedContext() throws Exception {
        when(runService.getForm(any(), any(), any())).thenReturn(formView());

        mockMvc.perform(get("/api/v1/workflows/runs/8001/nodes/9001/form")
                        .header("Authorization", bearer(securityContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.runId").value("8001"))
                .andExpect(jsonPath("$.data.nodeRunId").value("9001"))
                .andExpect(jsonPath("$.data.viewCode").value("profile_form"))
                .andExpect(jsonPath("$.data.actionSchema.actions[0]").value("save_draft"))
                .andExpect(jsonPath("$.data.nodeName").value("Profile"))
                .andExpect(jsonPath("$.data.formConfig.formCode").value("company_profile"))
                .andExpect(jsonPath("$.data.draftPayload.companyName").value("Platform Console Draft"));

        verify(runService).getForm(argThat((SecurityContext context) ->
                context.appId().equals(1L) && context.tenantId().equals(2L)
        ), eq(8001L), eq(9001L));

        ArgumentCaptor<AuthorizationRequest> authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), authorization.capture());
        assertThat(authorization.getValue().permissionCode()).isEqualTo("workflow:run:form-read");
        assertThat(authorization.getValue().resourceCode()).isEqualTo("workflow:run");
        assertThat(authorization.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    @Test
    void savesGraphFormDraftUsingTrustedActorAndScope() throws Exception {
        when(runService.saveFormDraft(any())).thenReturn(formView());

        mockMvc.perform(put("/api/v1/workflows/runs/8001/nodes/9001/draft")
                        .header("Authorization", bearer(securityContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "data": {
                                    "companyName": "Platform Console Draft"
                                  },
                                  "clientRevision": "12",
                                  "expectedVersionNo": 0,
                                  "tenantId": 999,
                                  "actorId": "evil"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.draftPayload.companyName").value("Platform Console Draft"))
                .andExpect(jsonPath("$.data.draftClientRevision").value("12"));

        verify(runService).saveFormDraft(argThat(command ->
                command.context().appId().equals(1L)
                        && command.context().tenantId().equals(2L)
                        && command.context().actor().actorId().equals(1001L)
                        && command.runId().equals(8001L)
                        && command.nodeRunId().equals(9001L)
                        && command.data().equals(Map.of("companyName", "Platform Console Draft"))
                        && command.clientRevision().equals("12")
                        && command.expectedVersionNo().equals(0)
        ));
    }

    @Test
    void submitsGraphFormUsingTrustedContextAndSelectedPorts() throws Exception {
        when(runService.submitForm(any())).thenReturn(run(8001L, WorkflowInstanceStatus.COMPLETED));

        mockMvc.perform(post("/api/v1/workflows/runs/8001/nodes/9001/submit")
                        .header("Authorization", bearer(securityContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "data": {
                                    "companyName": "Platform Console Limited"
                                  },
                                  "selectedPorts": ["ok"],
                                  "expectedVersionNo": 0,
                                  "tenantId": 999,
                                  "actorId": "evil"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.runId").value("8001"))
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        verify(runService).submitForm(argThat(command ->
                command.context().appId().equals(1L)
                        && command.context().tenantId().equals(2L)
                        && command.runId().equals(8001L)
                        && command.nodeRunId().equals(9001L)
                        && command.data().equals(Map.of("companyName", "Platform Console Limited"))
                        && command.expectedVersionNo().equals(0)
                        && command.selectedPorts().equals(List.of("ok"))
        ));
    }

    @Test
    void acceptsAttemptSuccessResultUsingTrustedContext() throws Exception {
        when(runService.acceptAttemptResult(any())).thenReturn(run(8001L, WorkflowInstanceStatus.ACTIVE));

        mockMvc.perform(post("/api/v1/workflows/runs/8001/attempts/9002/result")
                        .header("Authorization", bearer(securityContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "resultType": "SUCCEEDED",
                                  "outputRefs": {
                                    "artifactRef": "file:1001"
                                  },
                                  "selectedPorts": ["ok"],
                                  "usage": {
                                    "tokens": 128
                                  },
                                  "tenantId": 999,
                                  "actorId": "evil"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.runId").value("8001"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        verify(runService).acceptAttemptResult(argThat(command ->
                command.context().appId().equals(1L)
                        && command.context().tenantId().equals(2L)
                        && command.runId().equals(8001L)
                        && command.attemptId().equals(9002L)
                        && command.result() instanceof WorkflowNodeExecutionResult.Succeeded succeeded
                        && succeeded.outputRefs().equals(Map.of("artifactRef", "file:1001"))
                        && succeeded.selectedPorts().equals(List.of("ok"))
                        && succeeded.usage().equals(Map.of("tokens", 128))
        ));

        ArgumentCaptor<AuthorizationRequest> authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), authorization.capture());
        assertThat(authorization.getValue().permissionCode()).isEqualTo("workflow:run:attempt-result");
        assertThat(authorization.getValue().resourceCode()).isEqualTo("workflow:run");
        assertThat(authorization.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    @Test
    void decidesApprovalUsingTrustedContextAndSelectedPorts() throws Exception {
        when(runService.decideApproval(any())).thenReturn(run(8001L, WorkflowInstanceStatus.ACTIVE));

        mockMvc.perform(post("/api/v1/workflows/runs/8001/nodes/9001/approval/decision")
                        .header("Authorization", bearer(securityContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "outputRefs": {
                                    "decision": "APPROVE"
                                  },
                                  "selectedPorts": ["approve"],
                                  "idempotencyKey": "approval-9001-1",
                                  "tenantId": 999,
                                  "actorId": "evil"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.runId").value("8001"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        verify(runService).decideApproval(argThat(command ->
                command.context().appId().equals(1L)
                        && command.context().tenantId().equals(2L)
                        && command.context().actor().actorId().equals(1001L)
                        && command.runId().equals(8001L)
                        && command.nodeRunId().equals(9001L)
                        && command.outputRefs().equals(Map.of("decision", "APPROVE"))
                        && command.selectedPorts().equals(List.of("approve"))
                        && command.idempotencyKey().equals("approval-9001-1")
        ));

        ArgumentCaptor<AuthorizationRequest> authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), authorization.capture());
        assertThat(authorization.getValue().permissionCode()).isEqualTo("workflow:run:approval-decide");
        assertThat(authorization.getValue().resourceCode()).isEqualTo("workflow:run");
        assertThat(authorization.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    @Test
    void getsRuntimeSnapshotUsingTrustedContext() throws Exception {
        when(runService.getRuntime(any(), eq(8001L))).thenReturn(runtimeSnapshot());

        mockMvc.perform(get("/api/v1/workflows/runs/8001/runtime")
                        .header("Authorization", bearer(securityContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.run.runId").value("8001"))
                .andExpect(jsonPath("$.data.summary.hasReadyNode").value(true))
                .andExpect(jsonPath("$.data.summary.nodeRunStatusCounts.READY").value(1))
                .andExpect(jsonPath("$.data.nodeRuns[0].nodeRunId").value("9001"))
                .andExpect(jsonPath("$.data.nodeRuns[0].iterationPath").value("root"))
                .andExpect(jsonPath("$.data.attempts[0].attemptId").value("9101"))
                .andExpect(jsonPath("$.data.attempts[0].nodeKey").value("profile"))
                .andExpect(jsonPath("$.data.attempts[0].nodeType").value("FORM"))
                .andExpect(jsonPath("$.data.attempts[0].inputDigest").value("digest"))
                .andExpect(jsonPath("$.data.tokens[0].tokenKey").value("token:start:profile"))
                .andExpect(jsonPath("$.data.tokens[0].iterationPath").value("root"))
                .andExpect(jsonPath("$.data.signalSubscriptions[0].signalType").value("payment.confirmed"))
                .andExpect(jsonPath("$.data.approvalTasks[0].taskId").value("9401"))
                .andExpect(jsonPath("$.data.approvalTasks[0].policyMode").value("ALL_APPROVE"))
                .andExpect(jsonPath("$.data.approvalTasks[0].policy.mode").value("ALL_APPROVE"))
                .andExpect(jsonPath("$.data.approvalTasks[0].requiredApprovals").value(2))
                .andExpect(jsonPath("$.data.approvalTasks[0].candidateKeys[0]").value("SYS_USER:1001"))
                .andExpect(jsonPath("$.data.approvalDecisions[0].decisionId").value("9501"))
                .andExpect(jsonPath("$.data.approvalDecisions[0].decision").value("approve"))
                .andExpect(jsonPath("$.data.joinSnapshots[0].snapshotId").value("9601"))
                .andExpect(jsonPath("$.data.joinSnapshots[0].expectedEdgeKeys[1]").value("right->merge"))
                .andExpect(jsonPath("$.data.branchSnapshots[0].snapshotId").value("9701"))
                .andExpect(jsonPath("$.data.branchSnapshots[0].selectedEdgeKeys[0]").value("route->left"))
                .andExpect(jsonPath("$.data.events[0].eventType").value("NODE_READY"));

        verify(runService).getRuntime(argThat((SecurityContext context) ->
                context.appId().equals(1L) && context.tenantId().equals(2L)
        ), eq(8001L));

        ArgumentCaptor<AuthorizationRequest> authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), authorization.capture());
        assertThat(authorization.getValue().permissionCode()).isEqualTo("workflow:run:runtime-read");
        assertThat(authorization.getValue().resourceCode()).isEqualTo("workflow:run");
        assertThat(authorization.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    @Test
    void listsAndGetsAttemptsUsingRuntimeReadPermission() throws Exception {
        WorkflowNodeAttempt attempt = runtimeSnapshot().attempts().getFirst();
        when(runService.listAttempts(any(), eq(8001L))).thenReturn(List.of(attempt));
        when(runService.getAttempt(any(), eq(8001L), eq(9101L))).thenReturn(attempt);

        mockMvc.perform(get("/api/v1/workflows/runs/8001/attempts")
                        .header("Authorization", bearer(securityContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].attemptId").value("9101"))
                .andExpect(jsonPath("$.data[0].nodeKey").value("profile"))
                .andExpect(jsonPath("$.data[0].nodeType").value("FORM"))
                .andExpect(jsonPath("$.data[0].inputDigest").value("digest"));

        mockMvc.perform(get("/api/v1/workflows/runs/8001/attempts/9101")
                        .header("Authorization", bearer(securityContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attemptId").value("9101"))
                .andExpect(jsonPath("$.data.inputDigest").value("digest"));

        verify(runService).listAttempts(argThat((SecurityContext context) ->
                context.appId().equals(1L) && context.tenantId().equals(2L)
        ), eq(8001L));
        verify(runService).getAttempt(any(), eq(8001L), eq(9101L));
    }

    @Test
    void dispatchesGraphRunUsingTrustedContextAndIdempotencyKey() throws Exception {
        when(runService.dispatch(any())).thenReturn(run(8001L, WorkflowInstanceStatus.ACTIVE));

        mockMvc.perform(post("/api/v1/workflows/runs/8001/dispatch")
                        .header("Authorization", bearer(securityContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "idempotencyKey": "manual-retry-1",
                                  "tenantId": 999,
                                  "actorId": "evil"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.runId").value("8001"))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));

        verify(runService).dispatch(argThat(command ->
                command.context().appId().equals(1L)
                        && command.context().tenantId().equals(2L)
                        && command.context().actor().actorId().equals(1001L)
                        && command.runId().equals(8001L)
                        && command.idempotencyKey().equals("manual-retry-1")
        ));

        ArgumentCaptor<AuthorizationRequest> authorization = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(any(), authorization.capture());
        assertThat(authorization.getValue().permissionCode()).isEqualTo("workflow:run:dispatch");
        assertThat(authorization.getValue().resourceCode()).isEqualTo("workflow:run");
        assertThat(authorization.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
    }

    @Test
    void startRunRequestContractDoesNotAcceptScopeOrActorFields() {
        assertThat(WorkflowRunController.StartWorkflowRunRequest.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("flowCode", "input");
        assertThat(StartWorkflowRunCommand.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("context", "flowCode", "inputRefs");
        assertThat(WorkflowRunController.SaveWorkflowRunFormDraftRequest.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("data", "clientRevision", "expectedVersionNo");
        assertThat(WorkflowRunController.SubmitWorkflowRunFormRequest.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("data", "selectedPorts", "expectedVersionNo");
        assertThat(WorkflowRunController.AcceptWorkflowAttemptResultRequest.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly(
                        "resultType",
                        "outputRefs",
                        "selectedPorts",
                        "usage",
                        "signalType",
                        "correlationKey",
                        "inputSchema",
                        "deadline",
                        "policy",
                        "assigneePolicy",
                        "decisionSchema",
                        "errorCode",
                        "category",
                        "retryAfter",
                        "safeSummary"
                );
        assertThat(WorkflowRunController.DispatchWorkflowRunRequest.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("idempotencyKey");
        assertThat(WorkflowRunController.DecideWorkflowApprovalRequest.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("outputRefs", "selectedPorts", "idempotencyKey");
        assertThat(SaveWorkflowRunFormDraftCommand.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("context", "runId", "nodeRunId", "data", "clientRevision", "expectedVersionNo");
        assertThat(SubmitWorkflowRunFormCommand.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("context", "runId", "nodeRunId", "data", "selectedPorts", "expectedVersionNo");
        assertThat(AcceptWorkflowRunAttemptResultCommand.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("context", "runId", "attemptId", "result");
        assertThat(DispatchWorkflowRunCommand.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("context", "runId", "idempotencyKey");
        assertThat(DecideWorkflowRunApprovalCommand.class.getRecordComponents())
                .extracting(RecordComponent::getName)
                .containsExactly("context", "runId", "nodeRunId", "outputRefs", "selectedPorts", "idempotencyKey");
    }

    private static WorkflowInstance run(Long runId) {
        return run(runId, WorkflowInstanceStatus.ACTIVE);
    }

    private static WorkflowInstance run(Long runId, WorkflowInstanceStatus status) {
        Instant now = Instant.parse("2026-08-25T00:00:00Z");
        return new WorkflowInstance(2L, 1L, runId, "agent_onboarding", WorkflowFlowMode.GRAPH, 3, status, now, null, null, now, now, 0, 1L, "sha256:" + "a".repeat(64));
    }

    private static GraphWorkflowFormView formView() {
        return new GraphWorkflowFormView(
                8001L,
                9001L,
                "profile",
                "Profile",
                WorkflowNodeType.FORM,
                WorkflowOwnerType.PLATFORM,
                WorkflowNodeRunStatus.READY,
                "profile_form",
                20,
                true,
                Map.of("actions", List.of("save_draft", "submit")),
                Map.of("formCode", "company_profile"),
                Map.of("orderId", "ORD-1"),
                Map.of("companyName", "Platform Console Draft"),
                "12",
                1
        );
    }

    private static WorkflowRunRuntime runtimeSnapshot() {
        Instant now = Instant.parse("2026-08-25T00:00:00Z");
        WorkflowNodeRun nodeRun = new WorkflowNodeRun(
                9001L,
                2L,
                8001L,
                "profile",
                WorkflowNodeType.FORM,
                "profile:0",
                0,
                WorkflowIterationPath.ROOT,
                null,
                null,
                WorkflowNodeRunStatus.READY,
                Map.of("orderRef", "ORDER-1001"),
                Map.of(),
                List.of(),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                null,
                now,
                null,
                null,
                now,
                now,
                0
        );
        WorkflowNodeAttempt attempt = new WorkflowNodeAttempt(
                9101L,
                2L,
                8001L,
                9001L,
                1,
                WorkflowNodeAttemptStatus.QUEUED,
                "FORM",
                "profile",
                "digest",
                "attempt-key",
                null,
                null,
                null,
                null,
                now,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                now,
                now,
                0
        );
        WorkflowToken token = new WorkflowToken(
                9201L,
                2L,
                8001L,
                "token:start:profile",
                9000L,
                "start",
                "ok",
                "profile",
                null,
                null,
                0,
                WorkflowIterationPath.ROOT,
                "AVAILABLE",
                Map.of("orderRef", "ORDER-1001"),
                now,
                null
        );
        WorkflowSignalSubscription subscription = new WorkflowSignalSubscription(
                9301L,
                1L,
                2L,
                8001L,
                9001L,
                "payment.confirmed",
                "PAY-1001",
                "ok",
                "WAITING",
                null,
                now,
                null,
                now,
                0
        );
        WorkflowRunEvent event = new WorkflowRunEvent(
                2L,
                8001L,
                1L,
                "NODE_READY",
                Map.of("nodeKey", "profile"),
                now
        );
        WorkflowApprovalTask approvalTask = new WorkflowApprovalTask(
                9401L,
                2L,
                8001L,
                9001L,
                9101L,
                WorkflowApprovalTaskStatus.ACTIVE,
                WorkflowApprovalPolicy.Mode.ALL_APPROVE,
                2,
                List.of("SYS_USER:1001", "SYS_USER:1002"),
                Map.of("mode", "ALL_APPROVE"),
                Map.of("userIds", List.of("1001", "1002")),
                Map.of("actions", List.of("approve", "reject")),
                now.plusSeconds(3600),
                now,
                null,
                now,
                0
        );
        WorkflowApprovalDecision approvalDecision = new WorkflowApprovalDecision(
                9501L,
                2L,
                8001L,
                9401L,
                9001L,
                9101L,
                "SYS_USER",
                "1001",
                "approve",
                Map.of("decision", "approve"),
                List.of("approve"),
                now,
                now
        );
        WorkflowJoinSnapshot joinSnapshot = new WorkflowJoinSnapshot(
                9601L,
                2L,
                8001L,
                "merge",
                "merge:0",
                "ALL",
                2,
                List.of("left->merge", "right->merge"),
                now
        );
        WorkflowBranchSnapshot branchSnapshot = new WorkflowBranchSnapshot(
                9701L,
                2L,
                8001L,
                "route:0",
                9000L,
                "route",
                List.of("route->left"),
                List.of("left"),
                now
        );
        return WorkflowRunRuntime.from(
                run(8001L),
                List.of(nodeRun),
                List.of(attempt),
                List.of(token),
                List.of(subscription),
                List.of(event),
                List.of(approvalTask),
                List.of(approvalDecision),
                List.of(joinSnapshot),
                List.of(branchSnapshot)
        );
    }

    private static SecurityContext securityContext() {
        return securityContext(1L);
    }

    private static SecurityContext securityContext(long appId) {
        return new SecurityContext(
                new TenantContext(2L, "tenant-2", "PLATFORM", "Tenant 2", 1L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of("ADMIN"),
                Set.of(
                        "workflow:run:start",
                        "workflow:run:form-read",
                        "workflow:run:form-save-draft",
                        "workflow:run:form-submit",
                        "workflow:run:attempt-result",
                        "workflow:run:runtime-read",
                        "workflow:run:approval-decide",
                        "workflow:run:dispatch"
                ),
                List.of(new SecurityDataScope("workflow:run", DataScopeType.ALL, null)),
                2001L,
                Set.of(2001L),
                Set.of(3001L),
                "trace-workflow-run"
        );
    }
}
