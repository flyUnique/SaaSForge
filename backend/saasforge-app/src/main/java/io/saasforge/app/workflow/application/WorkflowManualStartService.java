package io.saasforge.app.workflow.application;

import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.app.workflow.authority.WorkflowRunExecutionAuthority.ManualStart;
import io.saasforge.app.workflow.authority.persistence.WorkflowManualStartReceipts;
import io.saasforge.app.workflow.authority.persistence.WorkflowManualStartReceipts.Key;
import io.saasforge.common.json.JsonValues;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.WorkflowDataContractException;
import io.saasforge.workflow.core.graph.WorkflowDataField;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.graph.WorkflowStartInputContractAttestor;
import io.saasforge.workflow.core.graph.WorkflowStartInputValidator;
import io.saasforge.workflow.core.runtime.StartGraphWorkflowCommand;
import io.saasforge.workflow.core.runtime.WorkflowRuntimeException;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class WorkflowManualStartService {
    private static final Set<WorkflowNodeType> EFFECTS = Set.of(WorkflowNodeType.HTTP, WorkflowNodeType.AGENT,
            WorkflowNodeType.TOOL, WorkflowNodeType.SANDBOX, WorkflowNodeType.SUB_WORKFLOW,
            WorkflowNodeType.APPROVAL, WorkflowNodeType.FORM);
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();
    private final WorkflowStartInputContractAttestor attestor = new WorkflowStartInputContractAttestor(hasher);
    private final WorkflowStartInputValidator inputs = new WorkflowStartInputValidator(hasher);
    private final WorkflowTemplateRepository templates;
    private final WorkflowRunApplicationService runs;
    private final WorkflowManualStartReceipts receipts;
    private final AgentRunIdentitySnapshotFactory snapshots;
    private final AgentCurrentSecurityContextResolver current;

    public WorkflowManualStartService(WorkflowTemplateRepository templates, WorkflowRunApplicationService runs,
            WorkflowManualStartReceipts receipts, AgentRunIdentitySnapshotFactory snapshots,
            AgentCurrentSecurityContextResolver current) {
        this.templates = templates;
        this.runs = runs;
        this.receipts = receipts;
        this.snapshots = snapshots;
        this.current = current;
    }

    public record WorkflowStartInputField(String path, WorkflowDataType type, WorkflowDataType elementType,
                             boolean required, boolean nullable) {
        static WorkflowStartInputField from(WorkflowDataField field) {
            return new WorkflowStartInputField(field.path(), field.type(), field.elementType(), field.required(), field.nullable());
        }
    }

    public record WorkflowStartPreview(Long appId, String appName, Long tenantId, String tenantName, String tenantCode,
                          String flowCode, String flowName, String metadataScope, int version, String confirmationDigest,
                          WorkflowStartInputContractAttestor.Mode inputMode, List<WorkflowStartInputField> fields,
                          List<WorkflowNodeType> effects) { }

    public record WorkflowStartRequest(String requestId, String flowCode, int version, String confirmationDigest,
                          Map<String, Object> input) {
        public WorkflowStartRequest {
            if (flowCode == null || flowCode.isBlank() || flowCode.length() > 256 || version < 1 || input == null
                    || confirmationDigest == null || !confirmationDigest.matches("sha256:[a-f0-9]{64}")) {
                throw new IllegalArgumentException("Invalid manual workflow request");
            }
            input = JsonValues.immutableJsonMap(input, "input");
        }
    }

    public record WorkflowStartReceipt(String requestId, Long runId, String flowCode, int version, Instant startedAt) {
        static WorkflowStartReceipt from(String requestId, WorkflowInstance run) {
            return new WorkflowStartReceipt(requestId, run.instanceId(), run.flowCode(), run.flowVersion(), run.startedAt());
        }
    }

    @Transactional(readOnly = true)
    public WorkflowStartPreview preview(SecurityContext context, String flowCode) {
        var user = live(context);
        var template = published(user, flowCode);
        var contract = contract(template);
        return new WorkflowStartPreview(user.appId(), user.appContext().appName(), user.tenantId(), user.tenantContext().tenantName(),
                user.tenantContext().tenantCode(), template.flowCode(), template.flowName(),
                template.appShared() ? "APP" : "TENANT", template.version(), binding(user, template), contract.mode(),
                contract.projection().stream().map(WorkflowStartInputField::from).toList(),
                template.nodes().stream().map(node -> node.nodeType()).filter(EFFECTS::contains).distinct().sorted().toList());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WorkflowStartReceipt submit(SecurityContext context, WorkflowStartRequest request) {
        Key key = key(context, request.requestId());
        receipts.lock(key);
        var user = live(context);
        String digest = hasher.canonicalJsonDigest(Map.of("flowCode", request.flowCode(), "version", request.version(),
                "confirmationDigest", request.confirmationDigest(), "input", request.input()));
        var accepted = receipts.find(key);
        if (accepted.isPresent()) {
            if (!digest.equals(accepted.get().digest())) {
                throw new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_START_REQUEST_CONFLICT",
                        "The workflow start request was already accepted with different parameters");
            }
            return WorkflowStartReceipt.from(request.requestId(), runs.get(user, accepted.get().runId()));
        }
        var template = published(user, request.flowCode());
        if (request.version() != template.version() || !binding(user, template).equals(request.confirmationDigest())) {
            throw WorkflowRuntimeException.templateBindingInvalid();
        }
        inputs.validate(contract(template), request.input());
        // The engine compares the same immutable release again under its normal runtime selection lock.
        var publication = new StartGraphWorkflowCommand.Publication(template.id(), template.version(), template.contentHash());
        var run = runs.start(user, template.flowCode(), request.input(),
                publication, new ManualStart(request.requestId(), digest));
        // A template lock may have blocked. Roll back the run, authority and dispatch if access changed while waiting.
        live(context);
        return WorkflowStartReceipt.from(request.requestId(), run);
    }

    @Transactional(readOnly = true)
    public WorkflowStartReceipt receipt(SecurityContext context, String requestId) {
        var user = live(context);
        var accepted = receipts.find(key(user, requestId)).orElseThrow(() ->
                new ApplicationException(ErrorType.NOT_FOUND, "WORKFLOW_START_NOT_FOUND",
                        "No committed workflow start receipt for this caller"));
        return WorkflowStartReceipt.from(requestId, runs.get(user, accepted.runId()));
    }

    private WorkflowTemplate published(SecurityContext user, String flowCode) {
        if (flowCode == null || flowCode.isBlank() || flowCode.length() > 256) {
            throw new IllegalArgumentException("Workflow code is required");
        }
        return templates.findCurrentPublished(user.appId(), user.tenantId(), flowCode)
                .orElseThrow(WorkflowRuntimeException::templateNotFound);
    }

    private WorkflowStartInputContractAttestor.Attestation contract(WorkflowTemplate template) {
        try {
            return attestor.attest(template);
        } catch (WorkflowDataContractException invalid) {
            throw new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_START_DECLARATION_INVALID",
                    "The published workflow must declare its start inputs");
        }
    }

    private String binding(SecurityContext user, WorkflowTemplate template) {
        return hasher.canonicalJsonDigest(Map.of("sourceApp", user.appId(), "tenant", user.tenantId(),
                "user", user.actor().actorId(), "template", template.id(), "version", template.version(),
                "hash", template.contentHash()));
    }

    private SecurityContext live(SecurityContext context) {
        requireStart(context);
        try {
            var user = current.resolve(snapshots.snapshot(context));
            requireStart(user);
            return user;
        } catch (AgentIdentityUnavailableException unavailable) {
            throw forbidden();
        }
    }

    private static Key key(SecurityContext context, String requestId) {
        requireStart(context);
        ManualStart.requireRequestId(requestId);
        return new Key(context.appId(), context.tenantId(), context.actor().actorId(), requestId);
    }

    private static void requireStart(SecurityContext context) {
        if (context == null || context.authMethod() != AuthenticationMethod.BEARER || context.sessionId() == null
                || context.actor().actorType() != PrincipalType.SYS_USER || !context.hasPermission("workflow:run:start")
                || !context.hasDataScope("workflow:run", DataScopeType.ALL)) {
            throw forbidden();
        }
    }

    private static ApplicationException forbidden() {
        return new ApplicationException(ErrorType.FORBIDDEN, "WORKFLOW_START_FORBIDDEN",
                "Workflow start is not available to this caller");
    }
}
