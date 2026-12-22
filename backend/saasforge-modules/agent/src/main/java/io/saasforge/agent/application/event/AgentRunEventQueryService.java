package io.saasforge.agent.application.event;


import io.saasforge.agent.application.query.AgentRuntimeViews;
import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyCodes;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.runtime.AgentRunEventRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Objects;

public final class AgentRunEventQueryService {

    public static final String RUN_READ_PERMISSION = "agent:run:read";
    public static final String RUN_RESOURCE_CODE = "agent:run";
    public static final String EVENT_FORBIDDEN_CODE = "AGENT_RUN_EVENT_FORBIDDEN";
    public static final String POLICY_DENIED_CODE = "AGENT_RUNTIME_POLICY_DENIED";

    private static final int MAX_PAGE_SIZE = 500;

    private final AgentRunRepository runs;
    private final AgentThreadRepository threads;
    private final AgentRunEventRepository events;
    private final AgentPolicyRepository policies;
    private final PlatformHardPolicy platformHardPolicy;
    private io.saasforge.agent.port.runtime.AgentOutputEventProjection outputProjection;

    public AgentRunEventQueryService(
            AgentRunRepository runs,
            AgentThreadRepository threads,
            AgentRunEventRepository events,
            AgentPolicyRepository policies,
            PlatformHardPolicy platformHardPolicy
    ) {
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.threads = Objects.requireNonNull(threads, "threads must not be null");
        this.events = Objects.requireNonNull(events, "events must not be null");
        this.policies = Objects.requireNonNull(policies, "policies must not be null");
        this.platformHardPolicy = Objects.requireNonNull(platformHardPolicy, "platformHardPolicy must not be null");
    }

    public AgentRunEventQueryService(AgentRunRepository runs,AgentThreadRepository threads,AgentRunEventRepository events,
            AgentPolicyRepository policies,PlatformHardPolicy platformHardPolicy,
            io.saasforge.agent.port.runtime.AgentOutputEventProjection outputProjection) {
        this(runs,threads,events,policies,platformHardPolicy);
        this.outputProjection=Objects.requireNonNull(outputProjection);
    }

    public AgentRuntimeViews.EventPage findAfter(
            SecurityContext context,
            Long runId,
            long afterSequence,
            int limit
    ) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        Long requiredRunId = AgentContracts.requirePositiveId(runId, "runId");
        long requiredAfterSequence = AgentContracts.requireNonNegative(afterSequence, "afterSequence");
        int requestedLimit = requireLimit(limit);
        requireRunReadPermission(requiredContext);
        AgentRuntimeScope scope = runtimeScope(requiredContext);
        AgentRun run = runs.findById(scope, requiredRunId)
                .orElseThrow(() -> notFound("agent run not found"));
        visibleThread(requiredContext, run);
        requireRuntimePolicyAllowsEvents(requiredContext, run);
        List<AgentRunEvent> fetched = events.listAfter(scope, run.id(), requiredAfterSequence, requestedLimit + 1);
        List<AgentRuntimeViews.EventView> items = fetched.stream()
                .limit(requestedLimit)
                .map(event -> {
                    if (event.eventType().startsWith("ANSWER_")) {
                        if (outputProjection == null) throw policyDenied();
                        return outputProjection.project(requiredContext,run,event);
                    }
                    return event;
                })
                .map(AgentRunEventQueryService::view)
                .toList();
        Long nextAfterSequence = fetched.size() > requestedLimit
                ? items.getLast().sequence()
                : null;
        return new AgentRuntimeViews.EventPage(items, nextAfterSequence);
    }

    private void requireRuntimePolicyAllowsEvents(SecurityContext context, AgentRun run) {
        if (!platformHardPolicy.executionEnabled()) {
            throw policyDenied();
        }
        MetadataOwner appScope = MetadataOwner.app(context.appId());
        MetadataOwner tenantScope = MetadataOwner.tenant(context.appId(), context.tenantId());
        requirePolicyAllows(appScope, AgentPolicyScope.APP, null);
        requirePolicyAllows(tenantScope, AgentPolicyScope.TENANT, null);
        requirePolicyAllows(tenantScope, AgentPolicyScope.AGENT_RELEASE, run.agentReleaseId());
    }

    private void requirePolicyAllows(
            MetadataOwner accessScope,
            AgentPolicyScope policyScope,
            Long scopeRefId
    ) {
        policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), policyScope, scopeRefId, AgentPolicyCodes.RUNTIME)
                .map(AgentPolicy::content)
                .filter(content -> !content.executionEnabled())
                .ifPresent(ignored -> {
                    throw policyDenied();
                });
    }

    private AgentThread visibleThread(SecurityContext context, AgentRun run) {
        return threads.findById(runtimeScope(context), run.threadId())
                .filter(thread -> thread.creatorPrincipalType() == context.actor().actorType())
                .filter(thread -> thread.creatorPrincipalId().equals(context.actor().actorId()))
                .orElseThrow(() -> notFound("agent run not found"));
    }

    private static AgentRuntimeViews.EventView view(AgentRunEvent event) {
        AgentRunEvent requiredEvent = Objects.requireNonNull(event, "event must not be null");
        return new AgentRuntimeViews.EventView(
                requiredEvent.id(),
                requiredEvent.runId(),
                requiredEvent.sequence(),
                requiredEvent.eventType(),
                requiredEvent.safePayload(),
                requiredEvent.createdAt()
        );
    }

    private static void requireRunReadPermission(SecurityContext context) {
        if (!context.hasPermission(RUN_READ_PERMISSION)) {
            throw new ApplicationException(
                    ErrorType.FORBIDDEN,
                    EVENT_FORBIDDEN_CODE,
                    "agent run event visibility requires agent:run:read"
            );
        }
    }

    private static AgentRuntimeScope runtimeScope(SecurityContext context) {
        return new AgentRuntimeScope(context.tenantId(), context.appId());
    }

    private static int requireLimit(int limit) {
        if (limit < 1 || limit > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("limit must be between 1 and 500");
        }
        return limit;
    }

    private static AgentMetadataNotFoundException notFound(String message) {
        return new AgentMetadataNotFoundException(message);
    }

    private static ApplicationException policyDenied() {
        return new ApplicationException(
                ErrorType.FORBIDDEN,
                POLICY_DENIED_CODE,
                "agent runtime policy denies event visibility"
        );
    }
}
