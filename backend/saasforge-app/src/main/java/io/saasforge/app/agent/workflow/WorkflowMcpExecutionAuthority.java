package io.saasforge.app.agent.workflow;

import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthorityRepository;
import io.saasforge.app.workflow.execution.WorkflowNodeArgumentResolver;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public final class WorkflowMcpExecutionAuthority {
    private final WorkflowInstanceRepository instances;
    private final WorkflowGraphRunRepository graph;
    private final WorkflowTemplateRepository templates;
    private final WorkflowRunExecutionAuthorityRepository authorities;
    private final AgentCurrentSecurityContextResolver identities;
    private final ObjectMapper mapper;
    private final Clock clock;

    public WorkflowMcpExecutionAuthority(WorkflowInstanceRepository instances, WorkflowGraphRunRepository graph,
            WorkflowTemplateRepository templates, WorkflowRunExecutionAuthorityRepository authorities,
            AgentCurrentSecurityContextResolver identities, ObjectMapper mapper, Clock clock) {
        this.instances = instances;
        this.graph = graph;
        this.templates = templates;
        this.authorities = authorities;
        this.identities = identities;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** Joins the vault transaction. Workflow owner, node and attempt locks precede the MCP connection lock. */
    public Instant lockCurrent(WorkflowMcpExecutionProof proof, CapabilityExecutionCommand command,
            AgentMcpConnection expected) {
        var selected = proof.node();
        var scope = expected.scope();
        if (!scope.appId().equals(proof.sourceAppId()) || !scope.tenantId().equals(selected.tenantId())
                || selected.nodeType() != WorkflowNodeType.TOOL || selected.attemptId() == null
                || !selected.workflowInstanceId().equals(command.runId()) || !selected.nodeRunId().equals(command.stepId())
                || !selected.nodeRunId().equals(command.toolCallId())) throw denied();
        var instance = instances.findByIdForUpdate(scope.appId(), scope.tenantId(), selected.workflowInstanceId())
                .filter(row -> row.status() == WorkflowInstanceStatus.ACTIVE).orElseThrow(WorkflowMcpExecutionAuthority::denied);
        var node = graph.findNodeRunForUpdate(scope.tenantId(), selected.nodeRunId())
                .filter(row -> row.status() == WorkflowNodeRunStatus.RUNNING && row.nodeType() == WorkflowNodeType.TOOL
                        && row.workflowInstanceId().equals(instance.instanceId()) && row.nodeKey().equals(selected.nodeKey()))
                .orElseThrow(WorkflowMcpExecutionAuthority::denied);
        var attempt = graph.findAttemptForUpdate(scope.tenantId(), selected.attemptId())
                .filter(row -> row.status() == WorkflowNodeAttemptStatus.RUNNING && row.workflowInstanceId().equals(instance.instanceId())
                        && row.nodeRunId().equals(node.id()) && row.attemptNo() == selected.attemptNo()
                        && Objects.equals(row.fencingToken(), selected.fencingToken())
                        && clock.instant().isBefore(row.leaseUntil()))
                .orElseThrow(WorkflowMcpExecutionAuthority::denied);
        if (node.deadlineAt() != null && !clock.instant().isBefore(node.deadlineAt())) throw denied();

        var authority = authorities.find(scope.tenantId(), scope.appId(), instance.instanceId())
                .filter(row -> row.identitySnapshot().equals(proof.identity()))
                .orElseThrow(WorkflowMcpExecutionAuthority::denied);
        var current = identities.resolve(authority.identitySnapshot());
        if (!current.actor().equals(command.context().actor()) || !Objects.equals(current.sessionId(), command.context().sessionId())
                || current.authMethod() != command.context().authMethod()) throw denied();
        var template = templates.findByIdForRuntime(scope.appId(), scope.tenantId(), instance.templateId())
                .filter(row -> row.version() == instance.flowVersion() && row.flowCode().equals(instance.flowCode())
                        && Objects.equals(row.contentHash(), instance.expectedContentHash()))
                .orElseThrow(WorkflowMcpExecutionAuthority::denied);
        var definition = template.nodes().stream().filter(row -> row.nodeKey().equals(node.nodeKey())
                && row.nodeType() == WorkflowNodeType.TOOL).findFirst().orElseThrow(WorkflowMcpExecutionAuthority::denied);
        var config = AgentWorkflowToolNodeExecutorResolver.ToolNodeConfig.from(definition.config());
        var ref = command.capabilityVersion().ref();
        if (!ref.capabilityCode().equals(config.capabilityCode()) || ref.capabilityVersion() != config.capabilityVersion()
                || !WorkflowNodeArgumentResolver.resolve(definition.config(), node.inputRefs(), mapper).equals(command.proposedArguments())
                || !clock.instant().isBefore(attempt.leaseUntil())) throw denied();
        return node.deadlineAt() != null && node.deadlineAt().isBefore(attempt.leaseUntil())
                ? node.deadlineAt() : attempt.leaseUntil();
    }

    private static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "MCP_WORKFLOW_ATTEMPT_DENIED");
    }
}
