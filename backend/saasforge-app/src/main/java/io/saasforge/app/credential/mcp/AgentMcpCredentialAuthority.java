package io.saasforge.app.credential.mcp;

import io.saasforge.agent.application.mcp.AgentMcpCapabilitySchemas;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.mcp.AgentMcpExecution;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.core.session.AgentSessionConflictException;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import org.springframework.beans.factory.ObjectProvider;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import io.saasforge.agent.core.payload.AgentPayloadContexts;
import io.saasforge.app.agent.workflow.WorkflowMcpExecutionAuthority;
import io.saasforge.app.agent.workflow.WorkflowMcpExecutionProof;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.app.credential.web.CredentialBindingReferenceReader;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.BiFunction;

import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.TYPE;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.consumer;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.owns;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.policy;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.purpose;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.scheme;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.scope;

public final class AgentMcpCredentialAuthority implements ScopedCredentialConsumerPort, CredentialBindingReferenceReader {
    static final String READ = "agent:mcp:read";
    static final String MANAGE = "agent:mcp:manage";
    static final String DISCOVER = "agent:mcp:discover";
    static final String EXECUTE = "agent:mcp:execute";
    private static final String RESOURCE = "agent:mcp";

    private final AgentMcpConnectionRepository connections;
    private final AgentMcpCredentialSlots slots;
    private final CurrentCredentialUser users;
    private final AuthorizationPort authorization;
    private final AgentRunRepository runs;
    private final AgentToolCallRepository toolCalls;
    private final AgentCapabilityRepository capabilities;
    private final AgentSessionLeaseRepository leases;
    private final AgentCurrentSecurityContextResolver identities;
    private final AsyncJobRepository jobs;
    private final Clock clock;
    private final AgentPayloadCodec payloads;
    private final WorkflowMcpExecutionAuthority workflows;
    private final AgentReleaseRepository releases;
    private final EffectiveAgentPolicyResolver policies;
    private final ObjectProvider<AgentSessionSourcePolicy> sessionSources;
    private final ObjectProvider<io.saasforge.agent.application.mcp.AgentMcpSkillContextService> skillSources;

    public AgentMcpCredentialAuthority(AgentMcpConnectionRepository connections, AgentMcpCredentialSlots slots,
            CurrentCredentialUser users, AuthorizationPort authorization, AgentRunRepository runs,
            AgentToolCallRepository toolCalls, AgentCapabilityRepository capabilities, AgentSessionLeaseRepository leases,
            AgentCurrentSecurityContextResolver identities, AsyncJobRepository jobs, Clock clock,
            ObjectProvider<AgentSessionSourcePolicy> sessionSources,
            ObjectProvider<io.saasforge.agent.application.mcp.AgentMcpSkillContextService> skillSources,
            AgentPayloadCodec payloads, WorkflowMcpExecutionAuthority workflows, AgentReleaseRepository releases,
            EffectiveAgentPolicyResolver policies) {
        this.connections = connections;
        this.slots = slots;
        this.users = users;
        this.authorization = authorization;
        this.runs = runs;
        this.toolCalls = toolCalls;
        this.capabilities = capabilities;
        this.leases = leases;
        this.identities = identities;
        this.jobs = jobs;
        this.clock = clock;
        this.sessionSources = sessionSources;
        this.skillSources = skillSources;
        this.payloads = payloads;
        this.workflows = workflows;
        this.releases = releases;
        this.policies = policies;
    }

    record Proof(AgentMcpConnection expected, AgentMcpExecution source, String credentialRevision) implements CredentialExecution.AppProof { }

    @Override
    public String consumerType() {
        return TYPE;
    }

    SecurityContext require(SecurityContext original, String permission) {
        var current = users.require(original, permission);
        if (!allowed(current, permission, RESOURCE)) throw denied();
        return current;
    }

    boolean allowed(SecurityContext context, String permission, String resource) {
        return authorization.authorize(context, new AuthorizationRequest(permission, resource, DataScopeType.ALL,
                context.tenantId())).isAllowed();
    }

    @Override
    public boolean mayRead(SecurityContext original, CredentialScope owner, Long consumerId) {
        if (!owner.equals(owner(original))) return false;
        try {
            require(original, READ);
            return connections.findById(metadata(owner), consumerId).isPresent();
        } catch (ApplicationException denied) {
            if (denied.errorType() == ErrorType.UNAUTHORIZED || denied.errorType() == ErrorType.FORBIDDEN
                    || denied.errorType() == ErrorType.NOT_FOUND) return false;
            throw denied;
        }
    }

    @Override
    public CredentialConsumerPolicy lockForBinding(SecurityContext original, BindCredentialCommand command) {
        var current = require(original, MANAGE);
        var owner = owner(current);
        if (!TYPE.equals(command.consumer().type()) || !owner.equals(command.scope())
                || !owner.equals(command.consumerScope()) || command.fixedMaterialVersion() != null) throw denied();
        var connection = lock(owner, command.consumer().id());
        return slots.find(connection).stream().filter(slot -> slot.bindingId() == null
                        && purpose(slot.header()).equals(command.purpose()) && scheme(slot.scheme()) == command.scheme())
                .map(slot -> policy(connection, slot.header(), slot.scheme())).findFirst()
                .orElseThrow(AgentMcpCredentialAuthority::denied);
    }

    @Override
    public void lockForUnbinding(SecurityContext original, CredentialBinding binding) {
        var current = require(original, MANAGE);
        var connection = lock(owner(current), binding.consumer().id());
        if (!AgentMcpCredentialPolicy.sameOwner(connection, binding) || slots.find(connection).stream().noneMatch(slot ->
                binding.id().equals(slot.bindingId()) && purpose(slot.header()).equals(binding.purpose())
                        && scheme(slot.scheme()) == binding.scheme())) throw denied();
    }

    CredentialExecution.App execution(Proof proof) {
        var source = proof.source();
        var connection = proof.expected();
        if (source instanceof AgentMcpExecution.Discovery discovery) {
            var current = require(discovery.context(), DISCOVER);
            requireOwner(connection, current);
            return new CredentialExecution.App(current, "agent-mcp-discovery:session:" + current.sessionId(), proof);
        }
        if (source instanceof AgentMcpExecution.Installation installation) {
            installation.fence().requireCurrent(false);
            var current = require(installation.context(), READ);
            requireOwner(connection, current);
            return new CredentialExecution.App(current, "agent-mcp-installation:session:" + current.sessionId(), proof);
        }
        if (source instanceof AgentMcpExecution.Tool tool
                && tool.command().externalAuthority() instanceof WorkflowMcpExecutionProof workflow) {
            var current = tool.command().context();
            requireOwner(connection, current);
            if (workflow.node().attemptId() == null) throw denied();
            String reference = "workflow:" + workflow.node().workflowInstanceId() + ":attempt:" + workflow.node().attemptId()
                    + ":fence:" + workflow.node().fencingToken();
            var system = SecurityContext.systemExecution(current.tenantContext(), current.appContext(), current.traceId(), reference);
            return new CredentialExecution.App(system, reference, proof);
        }
        var invocation = invocation(source);
        var current = identities.resolve(invocation.run().identitySnapshot());
        invocation.requireCurrentIdentity(current);
        requireOwner(connection, current);
        String reference = "agent-run:" + invocation.run().id() + ":job:" + invocation.run().asyncJobId()
                + ":attempt:" + invocation.deliveryAttempt() + ":fence:" + invocation.lease().fence();
        reference += source instanceof AgentMcpExecution.Tool tool ? ":tool:" + tool.command().toolCallId() : ":skill";
        var system = SecurityContext.systemExecution(current.tenantContext(), current.appContext(), current.traceId(), reference);
        return new CredentialExecution.App(system, reference, proof);
    }

    @Override
    public CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        return lockForAppAdmission(context, binding, execution).policy();
    }

    @Override
    public AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        if (!(execution.proof() instanceof Proof proof) || !scope(proof.expected()).equals(context.scope())
                || !context.scope().equals(context.consumerScope()) || !consumer(proof.expected()).equals(context.consumer())
                || !context.consumer().equals(binding.consumer())) throw denied();
        try {
            return withConnection(proof, context.deadline(), (connection, deadline) ->
                    new AppAdmission(slots.find(connection).stream().filter(slot -> owns(connection, slot, binding))
                            .map(slot -> policy(connection, slot.header(), slot.scheme())).findFirst()
                            .orElseThrow(AgentMcpCredentialAuthority::denied), deadline));
        } catch (AgentSessionConflictException | AgentRuntimePolicyException | SecurityException unavailable) {
            throw denied();
        }
    }

    <T> T withConnection(Proof proof, Instant deadline, BiFunction<AgentMcpConnection, Instant, T> action) {
        return switch (proof.source()) {
            case AgentMcpExecution.Discovery discovery -> {
                var connection = lockCurrent(proof.expected());
                requireOwner(connection, require(discovery.context(), DISCOVER));
                yield action.apply(connection, deadline);
            }
            case AgentMcpExecution.Installation installation -> {
                installation.fence().requireCurrent(true);
                var connection = lockCurrent(proof.expected());
                requireOwner(connection, require(installation.context(), READ));
                yield action.apply(connection, deadline);
            }
            case AgentMcpExecution.Tool tool -> {
                if (tool.command().externalAuthority() instanceof WorkflowMcpExecutionProof workflow) {
                    Instant liveDeadline = workflows.lockCurrent(workflow, tool.command(), proof.expected());
                    Instant ownerDeadline = earlier(earlier(deadline, liveDeadline), workflow.node().attemptDeadline());
                    var connection = lockCurrent(proof.expected());
                    var current = identities.resolve(workflow.identity());
                    requireCapability(connection, current, tool.command(), latestSchemaDigest(connection, proof));
                    yield action.apply(connection, ownerDeadline);
                }
                yield withRun(proof, tool.command().invocation(), deadline, action);
            }
            case AgentMcpExecution.Skill skill -> withRun(proof, skill.invocation(), deadline, action);
            case null -> action.apply(lockCurrent(proof.expected()), deadline);
        };
    }

    private <T> T withRun(Proof proof, AgentScopeInvocation invocation, Instant deadline,
            BiFunction<AgentMcpConnection, Instant, T> action) {
        if (invocation == null || invocation.deliveryAttempt() <= 0) throw denied();
        return leases.withActiveLeaseDeadline(invocation.lease(), leaseDeadline -> {
            var run = runs.findByIdForUpdate(invocation.run().scope(), invocation.run().id())
                    .orElseThrow(AgentMcpCredentialAuthority::denied);
            if (run.status() != AgentRunStatus.RUNNING || !run.asyncJobId().equals(invocation.lease().asyncJobId())
                    || !run.agentReleaseId().equals(invocation.lease().key().agentReleaseId())
                    || !run.threadId().equals(invocation.lease().key().threadId())
                    || !clock.instant().isBefore(run.deadlineAt())) throw denied();
            var job = jobs.findByIdForUpdate(run.scope().tenantId(), run.scope().sourceAppId(), run.asyncJobId())
                    .orElseThrow(AgentMcpCredentialAuthority::denied);
            if (!AgentRunJobConstants.JOB_TYPE.equals(job.jobType()) || !AgentRunJobConstants.BIZ_TYPE.equals(job.bizType())
                    || !run.id().toString().equals(job.bizId()) || job.status() != AsyncJobStatus.RUNNING
                    || job.attempts() != invocation.deliveryAttempt() || job.cancellationRequestedAt() != null
                    || job.timeoutAt() == null || !clock.instant().isBefore(job.timeoutAt())) throw denied();

            var connection = lockCurrent(proof.expected());
            var current = identities.resolve(run.identitySnapshot());
            invocation.requireCurrentIdentity(current);
            requireOwner(connection, current);
            Instant ownerDeadline = earlier(earlier(earlier(deadline, run.deadlineAt()),
                    invocation.run().deadlineAt()), earlier(job.timeoutAt(), leaseDeadline));
            var latestDigest = latestSchemaDigest(connection, proof);
            if (proof.source() instanceof AgentMcpExecution.Tool tool) {
                requireTool(connection, current, tool, invocation, latestDigest);
            } else if (proof.source() instanceof AgentMcpExecution.Skill skill) {
                if (!current.hasPermission(EXECUTE) || !skill.source().id().equals(connection.id())
                        || !skill.matchesRegisteredMember()) throw denied();
                Instant registeredDeadline = sessionSources.getObject().requireRegistered(invocation, skill.source());
                ownerDeadline = earlier(ownerDeadline, earlier(registeredDeadline, skill.source().expiresAt()));
                skillSources.getObject().requireAccessible(current, invocation.lease().key(), skill.source());
            }
            return action.apply(connection, ownerDeadline);
        });
    }

    private void requireTool(AgentMcpConnection expected, SecurityContext current, AgentMcpExecution.Tool proof,
            AgentScopeInvocation invocation, String latestSchemaDigest) {
        var command = proof.command();
        if (!command.runId().equals(invocation.run().id()) || !command.agentReleaseId().equals(invocation.run().agentReleaseId())) {
            throw denied();
        }
        var tool = toolCalls.findByIdForUpdate(invocation.run().scope(), command.toolCallId())
                .orElseThrow(AgentMcpCredentialAuthority::denied);
        if (tool.status() != AgentToolCallStatus.EXECUTING || !tool.runId().equals(command.runId())
                || !tool.stepId().equals(command.stepId()) || !tool.idempotencyKey().equals(command.idempotencyKey())
                || !tool.capabilityVersionId().equals(command.capabilityVersion().id())
                || !tool.argumentFingerprint().equals(payloads.fingerprint(
                        AgentPayloadContexts.toolArguments(invocation.run().scope(), tool.id()), command.proposedArguments()))) throw denied();
        var capability = requireCapability(expected, current, command, latestSchemaDigest);
        var release = releases.findVisibleById(AgentMetadataLookup.forOwner(expected.scope()), command.agentReleaseId())
                .orElseThrow(AgentMcpCredentialAuthority::denied);
        boolean runnableRelease = release.status() == AgentReleaseStatus.ACTIVE
                || release.status() == AgentReleaseStatus.STAGED
                && invocation.run().executionPurpose() != AgentExecutionPurpose.PRODUCTION;
        if (!runnableRelease || release.capabilityBindings().stream().noneMatch(binding ->
                binding.capabilityVersionId().equals(capability.id()) && binding.capabilityRef().equals(capability.ref()))) throw denied();
        var policy = policies.resolve(invocation.run().scope(), release, capability);
        if (!policy.executionEnabled() || tool.riskLevel().tightestWith(policy.minimumRiskLevel()) != tool.riskLevel()
                || tool.minimumApprovalMode().tightestWith(policy.minimumApprovalMode()) != tool.minimumApprovalMode()) throw denied();
    }

    private io.saasforge.agent.core.capability.AgentCapabilityVersion requireCapability(AgentMcpConnection expected, SecurityContext current, CapabilityExecutionCommand command,
            String latestSchemaDigest) {
        // The live reference lookup also checks the parent directory. Never follow a
        // newly visible same-code version when an earlier workflow proof is reused.
        var capability = capabilities.findVisibleVersionByRef(AgentMetadataLookup.forOwner(expected.scope()),
                        command.capabilityVersion().ref())
                .filter(row -> row.id().equals(command.capabilityVersion().id()))
                .orElseThrow(AgentMcpCredentialAuthority::denied);
        if (!capability.scope().equals(expected.scope()) || capability.status() != AgentCapabilityVersionStatus.ACTIVE
                || !capability.contentHash().equals(command.capabilityVersion().contentHash())
                || !capability.allowedAuthenticationMethods().contains(current.authMethod())
                || !capability.allowedPrincipalTypes().contains(current.actor().actorType())
                || !capability.requiredPermissions().stream().allMatch(current::hasPermission)) throw denied();
        var specification = AgentCapabilitySpecification.from(capability);
        var binding = AgentMcpCapabilitySchemas.binding(specification);
        if (!expected.id().equals(binding.connectionId()) || expected.versionNo() != binding.connectionVersionNo()
                || !binding.schemaDigest().equals(latestSchemaDigest)) throw denied();
        var snapshot = connections.findDiscoveryById(expected.scope(), expected.id(), binding.snapshotId()).orElseThrow(AgentMcpCredentialAuthority::denied);
        AgentMcpCapabilitySchemas.verify(specification, snapshot);
        return capability;
    }

    private String latestSchemaDigest(AgentMcpConnection connection, Proof proof) {
        return connections.findLatestDiscovery(connection.scope(), connection.id())
                .filter(snapshot -> snapshot.connectionVersionNo() == connection.versionNo()
                        && snapshot.discoveryStatus() == io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus.SUCCEEDED
                        && snapshot.credentialRevision().equals(proof.credentialRevision()))
                .orElseThrow(AgentMcpCredentialAuthority::denied).schemaDigest();
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private AgentMcpConnection lockCurrent(AgentMcpConnection expected) {
        var current = lock(scope(expected), expected.id());
        if (current.versionNo() != expected.versionNo() || current.status() != AgentMcpConnectionStatus.ACTIVE
                || current.securityRevision() != expected.securityRevision()
                || !current.endpointUri().equals(expected.endpointUri()) || current.transport() != expected.transport()
                || !current.egressPolicy().equals(expected.egressPolicy())) throw denied();
        return current;
    }

    private AgentMcpConnection lock(CredentialScope owner, Long id) {
        return connections.lockById(metadata(owner), id).orElseThrow(AgentMcpCredentialAuthority::denied);
    }

    private static AgentScopeInvocation invocation(AgentMcpExecution execution) {
        var invocation = switch (execution) {
            case AgentMcpExecution.Tool tool -> tool.command().invocation();
            case AgentMcpExecution.Skill skill -> skill.invocation();
            case null, default -> null;
        };
        if (invocation == null || invocation.deliveryAttempt() <= 0) throw denied();
        return invocation;
    }

    private static void requireOwner(AgentMcpConnection connection, SecurityContext current) {
        if (!Objects.equals(scope(connection), owner(current))) throw denied();
    }

    private static CredentialScope owner(SecurityContext context) {
        return new CredentialScope(context.appId(), context.tenantId());
    }

    private static MetadataOwner metadata(CredentialScope scope) {
        return MetadataOwner.tenant(scope.appId(), scope.tenantId());
    }

    static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "MCP_CREDENTIAL_AUTHORITY_DENIED");
    }
}
