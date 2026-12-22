package io.saasforge.agent.application.capability;

import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentCapabilityPublicationValidator;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;

import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Resource-owned lifecycle. External target bindings continue to use their dedicated verified publication flows. */
public final class AgentCapabilityPublicationService {
    public record StageCommand(@com.fasterxml.jackson.annotation.JsonProperty("metadataScope") MetadataScope scope,
            String code, String name, int version, ObjectNode specification) {
        public StageCommand {
            io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
            if (code == null || !code.matches("[A-Za-z][A-Za-z0-9._-]{0,139}") || name == null || name.isBlank()
                    || name.length() > 200 || version <= 0) throw new IllegalArgumentException("Invalid capability identity");
            specification = Objects.requireNonNull(specification, "specification").deepCopy();
        }
        @Override public ObjectNode specification() { return specification.deepCopy(); }
    }

    private final AgentCapabilityRepository repository;
    private final List<LocalTrustedCapabilityHandler> handlers;
    private final List<AgentCapabilityPublicationValidator> targetValidators;
    private final ObjectMapper mapper;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final AgentPublicationSelectionPort selections;
    private final AgentManagementAccess access;

    public AgentCapabilityPublicationService(AgentCapabilityRepository repository, List<LocalTrustedCapabilityHandler> handlers,
            List<AgentCapabilityPublicationValidator> targetValidators,
            ObjectMapper mapper, TransactionOperations transactions, Supplier<Long> ids, Clock clock, AgentPublicationSelectionPort selections,
            AgentManagementAccess access) {
        this.repository = repository;
        this.handlers = List.copyOf(handlers);
        this.targetValidators = List.copyOf(targetValidators);
        this.mapper = mapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        this.transactions = transactions;
        this.ids = ids;
        this.clock = clock;
        this.selections = Objects.requireNonNull(selections);
        this.access = Objects.requireNonNull(access);
    }

    public List<AgentCapabilityExecutionTarget> supportedStageTargets(SecurityContext context) {
        requireContext(context, "agent:capability:manage");
        var targets = new LinkedHashSet<AgentCapabilityExecutionTarget>();
        if (!handlers.isEmpty()) targets.add(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
        targetValidators.stream().map(AgentCapabilityPublicationValidator::executionTarget)
                .filter(target -> target == AgentCapabilityExecutionTarget.SANDBOX).forEach(targets::add);
        return List.copyOf(targets);
    }

    public AgentCapabilityVersion stage(SecurityContext context, StageCommand command) {
        requireContext(context, "agent:capability:manage");
        Objects.requireNonNull(command, "command");
        var scope = scope(context, command.scope());
        var compensation = command.specification().get("compensationCapabilityVersionId");
        if (compensation != null && !compensation.isNull()
                && (!compensation.isTextual() || !compensation.textValue().matches("[1-9][0-9]*"))) {
            throw failure(ErrorType.BAD_REQUEST, "AGENT_CAPABILITY_REFERENCE_INVALID", "Internal references must be positive ID strings");
        }
        io.saasforge.agent.core.capability.AgentCapabilitySpecification spec;
        try {
            spec = mapper.treeToValue(command.specification(), io.saasforge.agent.core.capability.AgentCapabilitySpecification.class);
        } catch (tools.jackson.core.JacksonException invalid) {
            throw failure(ErrorType.BAD_REQUEST, "AGENT_CAPABILITY_SPECIFICATION_INVALID", "Invalid capability specification");
        }
        if (spec.executionTarget() != AgentCapabilityExecutionTarget.LOCAL_TRUSTED
                && spec.executionTarget() != AgentCapabilityExecutionTarget.SANDBOX) {
            throw failure(ErrorType.BAD_REQUEST, "AGENT_CAPABILITY_DEDICATED_PUBLICATION_REQUIRED",
                    "This execution target requires its dedicated verified publication flow");
        }
        return transactions.execute(status -> {
            selections.lock(selectionKey(scope, command.code()));
            var parent = repository.findExactByCode(scope, command.code()).filter(row -> row.scope().equals(scope)).orElse(null);
            var ref = AgentCapabilityRef.of(command.code(), command.version());
            if (repository.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), ref).filter(row -> row.scope().equals(scope)).isPresent()) {
                throw conflict();
            }
            Instant now = clock.instant();
            boolean newParent = parent == null;
            if (newParent) parent = new AgentCapability(ids.get(), scope, command.code(), command.name(),
                    AgentCapabilityKind.TOOL, AgentCapabilityStatus.ACTIVE, context.actor().actorId(), now, null, now, 0L);
            if (parent.kind() != AgentCapabilityKind.TOOL || parent.status() != AgentCapabilityStatus.ACTIVE) {
                throw failure(ErrorType.CONFLICT, "AGENT_CAPABILITY_PARENT_UNAVAILABLE", "Capability definition is unavailable");
            }
            var row = new AgentCapabilityVersion(ids.get(), scope, parent.id(), ref, AgentCapabilityKind.TOOL,
                    spec.executionTarget(), AgentCapabilityVersionStatus.STAGED, spec.inputSchema(), spec.outputSchema(),
                    spec.dataClassification(), spec.requiredPermissions(), spec.allowedPrincipalTypes(),
                    spec.allowedAuthenticationMethods(), spec.audiences(), spec.riskLevel(), spec.minimumApprovalMode(),
                    spec.idempotencyMode(), spec.retryPolicyPayload(), spec.costModelPayload(), spec.timeoutMillis(),
                    spec.maxInputBytes(), spec.maxOutputBytes(), spec.compensationCapabilityVersionId(),
                    io.saasforge.agent.core.capability.AgentCapabilityContentHasher.sha256Hex(spec), context.actor().actorId(), null, null, null, now, now, 0L);
            validate(context, row);
            access.recheckCapability(context, "manage", false);
            if (newParent) repository.insert(parent);
            repository.insertVersion(row);
            return row;
        });
    }

    public AgentCapabilityVersion publish(SecurityContext context, MetadataScope owner, Long versionId, long expectedVersionNo) {
        requireContext(context, "agent:capability:publish");
        return transactions.execute(status -> {
            var row = exact(scope(context, owner), versionId);
            var key = selectionKey(row.scope(), row.ref().capabilityCode());
            selections.lock(key);
            row = exact(scope(context, owner), versionId);
            if (row.versionNo() != expectedVersionNo || row.status() != AgentCapabilityVersionStatus.STAGED) throw conflict();
            var parent = repository.findExactByCode(row.scope(), row.ref().capabilityCode()).orElseThrow(
                    AgentCapabilityPublicationService::conflict);
            if (!parent.id().equals(row.capabilityId()) || parent.status() != AgentCapabilityStatus.ACTIVE) throw conflict();
            validate(context, row);
            // MCP validation may itself wait for the exact connection row lock.
            access.recheckCapability(context, "publish", row.executionTarget() == AgentCapabilityExecutionTarget.MCP);
            var next = row.activate(clock.instant());
            if (!repository.updateVersionStatusIfVersionMatches(next, expectedVersionNo)) throw conflict();
            selections.select(context, key, row.capabilityId(), next.id(), false);
            return next;
        });
    }

    private static NativeInstallationJournal.Key selectionKey(MetadataOwner scope, String code) {
        return new NativeInstallationJournal.Key("AGENT_CAPABILITY", new NativeMetadataOwner((scope.scope() == io.saasforge.metadata.MetadataScope.APP) ? MetadataScope.APP : MetadataScope.TENANT, scope.appId(), scope.tenantId()), code);
    }
    private AgentCapabilityVersion exact(MetadataOwner scope, Long id) {
        return repository.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id).filter(row -> row.id().equals(id) && row.scope().equals(scope))
                .orElseThrow(() -> failure(ErrorType.NOT_FOUND, "AGENT_CAPABILITY_VERSION_NOT_FOUND", "Capability version not found"));
    }

    private void validate(SecurityContext context, AgentCapabilityVersion row) {
        if (row.executionTarget() != AgentCapabilityExecutionTarget.LOCAL_TRUSTED
                && row.executionTarget() != AgentCapabilityExecutionTarget.MCP
                && row.executionTarget() != AgentCapabilityExecutionTarget.SANDBOX) {
            throw failure(ErrorType.BAD_REQUEST, "AGENT_CAPABILITY_DEDICATED_PUBLICATION_REQUIRED", "Use dedicated target publication");
        }
        validateSchema(row.inputSchema());
        validateSchema(row.outputSchema());
        if (row.executionTarget() == AgentCapabilityExecutionTarget.LOCAL_TRUSTED) {
            if (handlers.stream().filter(handler -> handler.supports(row)).count() != 1) {
                throw failure(ErrorType.CONFLICT, "AGENT_CAPABILITY_HANDLER_UNAVAILABLE", "Exactly one registered local handler is required");
            }
        } else {
            var validators = targetValidators.stream().filter(validator -> validator.executionTarget() == row.executionTarget()).toList();
            if (validators.size() != 1) {
                throw failure(ErrorType.CONFLICT, "AGENT_CAPABILITY_TARGET_UNAVAILABLE", "Exactly one registered target validator is required");
            }
            validators.getFirst().validate(context, row);
        }
        if (row.compensationCapabilityVersionId() != null) {
            var compensation = repository.findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(row.scope()), row.compensationCapabilityVersionId())
                    .filter(candidate -> candidate.scope().equals(row.scope())
                            || row.scope().appId().equals(candidate.scope().appId()) && (candidate.scope().scope() == io.saasforge.metadata.MetadataScope.APP))
                    .filter(candidate -> candidate.status() == AgentCapabilityVersionStatus.ACTIVE)
                    .orElseThrow(() -> failure(ErrorType.CONFLICT, "AGENT_CAPABILITY_COMPENSATION_UNAVAILABLE", "Compensation capability unavailable"));
            if (compensation.id().equals(row.id())) throw conflict();
            if (repository.findExactByCode(compensation.scope(), compensation.ref().capabilityCode())
                    .filter(parent -> parent.id().equals(compensation.capabilityId()) && parent.status() == AgentCapabilityStatus.ACTIVE)
                    .isEmpty()) {
                throw failure(ErrorType.CONFLICT, "AGENT_CAPABILITY_COMPENSATION_UNAVAILABLE", "Compensation capability unavailable");
            }
        }
    }

    private static void validateSchema(JsonNode schema) {
        try { io.saasforge.agent.core.capability.AgentCapabilityDefinitions.schema(schema); }
        catch (RuntimeException invalid) {
            throw failure(ErrorType.BAD_REQUEST, "AGENT_CAPABILITY_SCHEMA_INVALID", "Invalid capability JSON Schema");
        }
    }

    private static MetadataOwner scope(SecurityContext context, MetadataScope owner) {
        return io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(context.appId(), io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(owner) == MetadataScope.APP ? null : context.tenantId());
    }

    private static void requireContext(SecurityContext context, String permission) {
        if (context == null || context.actor().actorType() != PrincipalType.SYS_USER
                || context.authMethod() != AuthenticationMethod.BEARER || context.sessionId() == null
                || !"ADMIN".equals(context.tenantContext().tenantType()) || !context.hasPermission(permission)
                || !context.hasDataScope("agent:capability", DataScopeType.ALL)) {
            throw failure(ErrorType.FORBIDDEN, "AGENT_CAPABILITY_ACCESS_DENIED", "Capability administration permission required");
        }
        AgentCallerContexts.requireAuthenticated(context);
    }

    private static ApplicationException conflict() {
        return failure(ErrorType.CONFLICT, "AGENT_CAPABILITY_VERSION_CONFLICT", "Capability version changed or already exists");
    }

    private static ApplicationException failure(ErrorType type, String code, String message) {
        return new ApplicationException(type, code, message);
    }
}
