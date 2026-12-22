package io.saasforge.app.workflow.designer;


import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.CapabilityDispatchCommand;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.ExpectedCapabilityBinding;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;
import io.saasforge.app.agent.workflow.AgentWorkflowToolCapabilityDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.app.web.exception.ResourceNotFoundException;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Technical sample facts live exclusively in generic AsyncJob payload/result storage. */
@Service
public class WorkflowDesignerToolTestService implements AsyncJobHandler {
    static final String JOB_TYPE = "workflow_designer_node_test";
    private final ObjectProvider<AsyncJobService> submitter;
    private final ObjectProvider<AsyncJobRepository> jobs;
    private final ObjectProvider<AgentCapabilityRepository> capabilities;
    private final ObjectProvider<AgentCurrentSecurityContextResolver> identities;
    private final ObjectProvider<AgentWorkflowToolCapabilityDispatcher> dispatcher;
    private final List<LocalTrustedCapabilityHandler> handlers;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();

    public WorkflowDesignerToolTestService(ObjectProvider<AsyncJobService> submitter, ObjectProvider<AsyncJobRepository> jobs,
            ObjectProvider<AgentCapabilityRepository> capabilities, ObjectProvider<AgentCurrentSecurityContextResolver> identities,
            ObjectProvider<AgentWorkflowToolCapabilityDispatcher> dispatcher, List<LocalTrustedCapabilityHandler> handlers,
            ObjectMapper mapper, Clock clock) {
        this.submitter = submitter;
        this.jobs = jobs;
        this.capabilities = capabilities;
        this.identities = identities;
        this.dispatcher = dispatcher;
        this.handlers = List.copyOf(handlers);
        this.mapper = mapper;
        this.clock = clock;
    }

    public boolean supported(SecurityContext context, AgentCapabilityVersion version) {
        if (version == null || context.sessionId() == null || context.authMethod() != AuthenticationMethod.BEARER
                || !context.hasPermission("workflow:template:edit")
                || !context.hasDataScope("workflow:template", io.saasforge.security.DataScopeType.ALL)
                || context.actor().actorType() != PrincipalType.SYS_USER
                || version.riskLevel() != AgentCapabilityRiskLevel.READ_ONLY || version.minimumApprovalMode() != AgentApprovalMode.NONE
                || version.executionTarget() != AgentCapabilityExecutionTarget.LOCAL_TRUSTED || version.status() != AgentCapabilityVersionStatus.ACTIVE
                || !version.scope().appId().equals(context.appId())
                || version.scope().tenantId() != null && !version.scope().tenantId().equals(context.tenantId())
                || submitter.getIfAvailable() == null || jobs.getIfAvailable() == null || capabilities.getIfAvailable() == null
                || identities.getIfAvailable() == null || dispatcher.getIfAvailable() == null
                || !dispatcher.getIfAvailable().supportsStandaloneReadOnlySamples()) { return false; }
        List<LocalTrustedCapabilityHandler> matching = handlers.stream().filter(handler -> handler.supports(version)).toList();
        return matching.size() == 1 && matching.getFirst().supportsReadOnlySample(version);
    }

    @Transactional
    public WorkflowDesignerNodeTestResponse submit(SecurityContext context, AgentCapabilityVersion version, Long templateId,
            String authoringDigest, String nodeKey, Map<String, Object> arguments, String idempotencyKey) {
        if (!supported(context, version)) { throw new IllegalArgumentException("Read-only workflow sample execution is unavailable"); }
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 200) {
            throw new IllegalArgumentException("A bounded sample idempotency key is required");
        }
        ExpectedCapabilityBinding binding = new ExpectedCapabilityBinding(ExpectedCapabilityBinding.AGENT_CAPABILITY_FAMILY, 1,
                version.scope().appId(), version.scope().tenantId(), version.capabilityId(), version.id(), version.ref().capabilityCode(),
                version.ref().capabilityVersion(), version.contentHash());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateId", templateId.toString());
        payload.put("authoringDigest", authoringDigest);
        payload.put("nodeKey", nodeKey);
        payload.put("arguments", arguments);
        payload.put("binding", map(binding));
        Map<String, Object> request = new LinkedHashMap<>(payload);
        request.put("requester", Map.of("sourceAppId", context.appId(), "tenantId", context.tenantId(),
                "principalType", context.actor().actorType().name(), "principalId", context.actor().actorId(),
                "authMethod", context.authMethod().name(), "sessionId", context.sessionId()));
        // HTTP tracing and refreshable permission snapshots are execution context, not request identity.
        payload.put("requestDigest", hasher.canonicalJsonDigest(request));
        payload.put("identity", map(new AgentRunIdentitySnapshotFactory().snapshot(context)));
        String key = "workflow-sample:" + context.appId() + ":" + context.tenantId() + ":" + context.actor().actorId()
                + ":" + hasher.canonicalJsonDigest(Map.of("key", idempotencyKey));
        AsyncJob job = Objects.requireNonNull(submitter.getIfAvailable()).submitOrGet(new SubmitAsyncJobCommand(context.tenantId(), context.appId(), JOB_TYPE,
                "workflow_designer_sample", templateId.toString(), payload, 1, key, AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(2)),
                new AsyncJobRequester(context.actor().actorType(), context.actor().actorId()));
        if (!belongsTo(context, job) || !Objects.equals(job.bizId(), templateId.toString())) {
            throw new IllegalArgumentException("Stored sample scope or requester does not match trusted context");
        }
        if (!Objects.equals(job.payload().get("requestDigest"), payload.get("requestDigest"))) {
            throw new IllegalArgumentException("Sample idempotency key already belongs to different input");
        }
        return response(job);
    }

    @Override public String jobType() { return JOB_TYPE; }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        try {
            if (!JOB_TYPE.equals(job.jobType()) || !"workflow_designer_sample".equals(job.bizType())
                    || !job.bizId().equals(job.payload().get("templateId"))) { return failure(); }
            AgentRunIdentitySnapshot identity = mapper.convertValue(job.payload().get("identity"), AgentRunIdentitySnapshot.class);
            if (!job.sourceAppId().equals(identity.sourceAppId()) || !job.tenantId().equals(identity.tenantId())
                    || job.requestedBy().actorType() != identity.principalType()
                    || !job.requestedBy().actorId().equals(identity.principalId())) { return failure(); }
            SecurityContext context = Objects.requireNonNull(identities.getIfAvailable()).resolve(identity);
            if (!job.sourceAppId().equals(context.appId()) || !job.tenantId().equals(context.tenantId())
                    || !job.requestedBy().actorId().equals(context.actor().actorId())
                    || !context.hasPermission("workflow:template:edit")
                    || !context.hasDataScope("workflow:template", io.saasforge.security.DataScopeType.ALL)) { return failure(); }
            ExpectedCapabilityBinding binding = mapper.convertValue(job.payload().get("binding"), ExpectedCapabilityBinding.class);
            AgentCapabilityVersion current = Objects.requireNonNull(capabilities.getIfAvailable()).findVisibleVersionByRef(new io.saasforge.agent.core.scope.AgentMetadataLookup(context.appId(), context.tenantId()),
                    AgentCapabilityRef.of(binding.capabilityCode(), binding.capabilityVersion())).orElse(null);
            if (!supported(context, current) || !matches(current, binding)) { return failure(); }
            if (!WorkflowDesignerArgumentValidator.validate(job.payload().get("nodeKey").toString(), current,
                    mapper.valueToTree(job.payload().get("arguments"))).isEmpty()) { return failure(); }
            // These IDs are sample execution correlations; the opted-in handler does not require Agent/Workflow records.
            var result = Objects.requireNonNull(dispatcher.getIfAvailable()).dispatch(new CapabilityDispatchCommand(context, job.jobId(), job.jobId(), job.jobId(), job.jobId(),
                    job.jobId(), binding.capabilityCode(), binding.capabilityVersion(), mapper.valueToTree(job.payload().get("arguments")),
                    clock.instant().plusSeconds(60), job.idempotencyKey()), binding);
            if (!(result instanceof CapabilityExecuted executed) || !executed.output().isObject()) { return failure(); }
            Map<String, Object> output = Map.of("schemaVersion", io.saasforge.app.agent.workflow.AgentWorkflowToolNodeExecutorResolver.RESULT_SCHEMA_VERSION,
                    "toolCallId", executed.toolCallId().toString(), "outputDigest", executed.outputDigest(),
                    "output", map(executed.output()), "budgetOverrun", executed.budgetOverrun());
            if (hasher.canonicalJsonBytes(output).length > 65536) { return failure(); }
            return AsyncJobResult.success(Map.of("output", output));
        } catch (RuntimeException failure) { return failure(); }
    }

    public WorkflowDesignerNodeTestResponse get(SecurityContext context, Long jobId) {
        AsyncJobRepository repository = jobs.getIfAvailable();
        if (repository == null) { throw new ResourceNotFoundException("Workflow sample not found"); }
        AsyncJob job = repository.findById(context.tenantId(), context.appId(), jobId)
                .filter(value -> belongsTo(context, value))
                .orElseThrow(() -> new ResourceNotFoundException("Workflow sample not found"));
        return response(job);
    }

    private boolean belongsTo(SecurityContext context, AsyncJob job) {
        return context.appId().equals(job.sourceAppId()) && context.tenantId().equals(job.tenantId())
                && JOB_TYPE.equals(job.jobType()) && "workflow_designer_sample".equals(job.bizType())
                && job.requestedBy() != null && job.requestedBy().actorType() == context.actor().actorType()
                && Objects.equals(job.requestedBy().actorId(), context.actor().actorId());
    }

    private boolean matches(AgentCapabilityVersion current, ExpectedCapabilityBinding expected) {
        return current.id().equals(expected.capabilityVersionId()) && current.capabilityId().equals(expected.capabilityId())
                && current.scope().appId().equals(expected.appId()) && Objects.equals(current.scope().tenantId(), expected.tenantId())
                && current.contentHash().equals(expected.contentHash());
    }

    private WorkflowDesignerNodeTestResponse response(AsyncJob job) {
        String status = switch (job.status()) {
            case SUCCEEDED -> "SUCCEEDED";
            case FAILED, CANCELLED, TIMEOUT -> "FAILED";
            default -> "QUEUED";
        };
        Map<String, Object> output = job.resultPayload().get("output") instanceof Map<?, ?> ? map(job.resultPayload().get("output")) : Map.of();
        return new WorkflowDesignerNodeTestResponse("TOOL", status, Long.valueOf(job.payload().get("templateId").toString()),
                job.payload().get("authoringDigest").toString(), job.payload().get("nodeKey").toString(), null, job.jobId(),
                output, List.of(), List.of(), status.equals("FAILED") ? "WORKFLOW_TOOL_SAMPLE_EXECUTION_FAILED" : null);
    }

    private Map<String, Object> map(Object value) { return mapper.convertValue(value, new TypeReference<>() { }); }
    private AsyncJobResult failure() { return AsyncJobResult.permanentFailure("WORKFLOW_TOOL_SAMPLE_EXECUTION_FAILED"); }
}
