package io.saasforge.reporting.application.execution;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportParameterNormalizer;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionDispatchPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;

import io.saasforge.reporting.application.port.ReportParameterProtector;

import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.security.SecurityContext;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.core.routing.RouteModels.Binding;
import io.saasforge.metadatarelease.core.routing.RouteModels.Mode;
import io.saasforge.metadatarelease.core.routing.RouteModels.Origin;
import io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import io.saasforge.reporting.application.port.ReportReferenceAdmissionPort;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public final class ReportExecutionApplicationService {

    private static final int MAXIMUM_IDEMPOTENCY_KEY_BYTES = 128;

    private final ReportAccessPolicy accessPolicy;
    private final ReportDefinitionRepository definitions;
    private final ReportVersionRepository versions;
    private final ReportExecutionRepository executions;
    private final ReportExecutionDispatchPort dispatch;
    private final ReportParameterProtector parameterProtector;
    private final ReportSecurityDigests digests;
    private final ReportingProperties properties;
    private final ReportRuntimeQuotaPolicy quotaPolicy;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final Supplier<ReportReferenceAdmissionPort> referenceAdmission;
    private final LongSupplier idSupplier;
    private final Supplier<RouteService> routes;
    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();

    public ReportExecutionApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportExecutionRepository executions,
            ReportExecutionDispatchPort dispatch,
            ReportParameterProtector parameterProtector,
            ReportSecurityDigests digests,
            ReportingProperties properties,
            ReportRuntimeQuotaPolicy quotaPolicy,
            TransactionOperations transactions,
            Clock clock,
            LongSupplier idSupplier,
            Supplier<RouteService> routes
    ) {
        this(accessPolicy, definitions, versions, executions, dispatch, parameterProtector, digests, properties,
                quotaPolicy, transactions, clock, idSupplier, routes, () -> null);
    }

    public ReportExecutionApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportExecutionRepository executions,
            ReportExecutionDispatchPort dispatch,
            ReportParameterProtector parameterProtector,
            ReportSecurityDigests digests,
            ReportingProperties properties,
            ReportRuntimeQuotaPolicy quotaPolicy,
            TransactionOperations transactions,
            Clock clock,
            LongSupplier idSupplier,
            Supplier<RouteService> routes,
            Supplier<ReportReferenceAdmissionPort> referenceAdmission
    ) {
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.executions = Objects.requireNonNull(executions, "executions");
        this.dispatch = Objects.requireNonNull(dispatch, "dispatch");
        this.parameterProtector = Objects.requireNonNull(parameterProtector, "parameterProtector");
        this.digests = Objects.requireNonNull(digests, "digests");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.quotaPolicy = Objects.requireNonNull(quotaPolicy, "quotaPolicy");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
        this.routes = Objects.requireNonNull(routes, "routes");
        this.referenceAdmission = Objects.requireNonNull(referenceAdmission, "referenceAdmission");
    }

    public ReportExecution submit(SecurityContext context, SubmitReportCommand command) {
        SubmitReportCommand required = Objects.requireNonNull(command, "command");
        authorize(context, ReportingPermissionCodes.EXECUTION_RUN, "SUBMIT", null);
        ReportExecution execution = inTransaction(() -> submitInTransaction(context, required,
                requireIdempotencyKey(required.idempotencyKey()), false));
        return execution;
    }

    /** The scheduler supplies the persisted schedule after reloading its current IAM principal. */
    public ReportExecution submitScheduled(SecurityContext context, ReportSchedule schedule, SubmitReportCommand command) {
        Objects.requireNonNull(schedule, "schedule");
        Objects.requireNonNull(command, "command");
        accessPolicy.requireScheduledExecution(context);
        if (!Objects.equals(schedule.sourceAppId(), context.appId())
                || !Objects.equals(schedule.tenantId(), context.tenantId())
                || !Objects.equals(schedule.executionPrincipalId(), context.actor().actorId())) {
            throw new ReportingRuntimeException(ReportingErrorCode.FORBIDDEN, "REPORT_FORBIDDEN");
        }
        String clientKey = requireIdempotencyKey(command.idempotencyKey());
        if (command.triggerType() != ReportTriggerType.SCHEDULED || command.reportVersionId() != null
                || !Objects.equals(schedule.reportCode(), command.reportCode())
                || !clientKey.startsWith("schedule:" + schedule.id() + ":")) invalidRequest();
        try {
            LongValueContract.positiveString(clientKey.substring(("schedule:" + schedule.id() + ":").length()), "triggerRecordId");
        } catch (IllegalArgumentException failure) {
            invalidRequest();
        }
        ReportExecution result = inTransaction(() -> {
            ReportDefinition definition = definitions.findByCode(context.appId(), schedule.reportCode()).orElseThrow(ReportExecutionApplicationService::notFound);
            if (!Objects.equals(definition.id(), schedule.reportDefinitionId())) invalidRequest();
            Binding anchor = schedule.selectionMode() == ReportSchedule.SelectionMode.FIXED
                    ? routes().binding(context, schedule.routeBindingId()) : null;
            if (anchor != null) requireScheduleAnchor(context, schedule, anchor);
            return submitRouted(context, command, clientKey, anchor);
        });
        return result;
    }

    private void requireScheduleAnchor(SecurityContext context, ReportSchedule schedule, Binding anchor) {
        String prefix = "report-schedule:" + schedule.id() + ":";
        if (!anchor.decision().identity().equals(identity(context, schedule.reportCode()))
                || !Objects.equals(anchor.sourceAppId(), schedule.sourceAppId())
                || !Objects.equals(anchor.tenantId(), schedule.tenantId())
                || !Objects.equals(anchor.id(), schedule.routeBindingId())
                || anchor.decision().mode() != Mode.FIXED
                || !Objects.equals(anchor.decision().version().version(), schedule.reportVersionId().toString())
                || !anchor.idempotencyKey().startsWith(prefix)) idempotencyConflict();
        long revision;
        try {
            revision = LongValueContract.nonNegativeString(anchor.idempotencyKey().substring(prefix.length()), "scheduleRevision");
        } catch (IllegalArgumentException failure) {
            idempotencyConflict();
            return;
        }
        String fingerprint = new PortableArtifactJson().digestValue(Map.of("scheduleId", schedule.id().toString(),
                "revision", Long.toString(revision), "triggerType", "SCHEDULED"));
        if (revision > schedule.versionNo() || !io.saasforge.metadatarelease.core.routing.RouteRequestFingerprint.matchesFixedRequest(anchor, fingerprint)) idempotencyConflict();
    }

    private RouteService routes() { return Objects.requireNonNull(routes.get(),"REPORT_ROUTE_AUTHORITY_REQUIRED"); }
    public static MetadataIdentity identity(SecurityContext context,String code) { return new MetadataIdentity(MetadataScope.APP,context.appId(),"REPORT_VERSION",requiredText(code)); }

    public ReportExecution get(SecurityContext context, Long executionId) {
        authorize(context, ReportingPermissionCodes.EXECUTION_READ, "READ", executionId);
        return executions.findById(context.appId(), context.tenantId(), requiredId(executionId))
                .orElseThrow(ReportExecutionApplicationService::notFound);
    }

    public ReportExecution cancel(SecurityContext context, Long executionId) {
        authorize(context, ReportingPermissionCodes.EXECUTION_CANCEL, "CANCEL", executionId);
        ReportExecution cancelled = inTransaction(() -> {
            ReportExecution current = executions.findByIdForUpdate(
                            context.appId(), context.tenantId(), requiredId(executionId))
                    .orElseThrow(ReportExecutionApplicationService::notFound);
            if (current.status() == ReportExecutionStatus.CANCELLED) {
                return current;
            }
            if (current.status() == ReportExecutionStatus.SUCCEEDED
                    || current.status() == ReportExecutionStatus.FAILED) {
                throw conflict();
            }
            ReportExecution updated;
            try {
                updated = current.cancel(clock.instant());
            } catch (IllegalStateException exception) {
                throw conflict(exception);
            }
            executions.transition(current, updated);
            dispatch.cancel(current.tenantId(), current.sourceAppId(), current.asyncJobId());
            return updated;
        });
        return cancelled;
    }

    private void authorize(SecurityContext context, String permission, String action, Long resourceId) {
        accessPolicy.requireRuntime(context, permission);
    }

    private ReportExecution submitInTransaction(SecurityContext context,SubmitReportCommand command,String clientKey,boolean allowFixedVersion) {
        if(command.reportVersionId()!=null && !allowFixedVersion && command.triggerType()!=ReportTriggerType.SCHEDULED) invalidRequest();
        return submitRouted(context,command,clientKey,null);
    }
    private ReportExecution submitRouted(SecurityContext context,SubmitReportCommand command,String clientKey,Binding anchor) {
        MetadataIdentity identity=identity(context,command.reportCode());
        if(anchor!=null && (!anchor.decision().identity().equals(identity))) idempotencyConflict();
        VersionReference reference=anchor!=null ? anchor.decision().version().reference() : command.reportVersionId()==null ? null : VersionReference.nativeVersion(requiredId(command.reportVersionId()).toString());
        Mode mode=reference==null?Mode.FOLLOW:Mode.FIXED;
        Map<String,Object> request=new LinkedHashMap<>(); request.put("reportCode",command.reportCode());request.put("parameters",command.parameters());request.put("triggerType",command.triggerType().name());
        if(anchor!=null) request.put("anchorBindingId",anchor.id().toString());
        Binding binding=io.saasforge.reporting.application.common.ReportRouteErrors.selection(()->routes().bind(context,identity,mode,reference,clientKey,sha256(canonicalJson.write(request))));
        if(anchor!=null && !anchor.decision().version().sameContent(binding.decision().version())) idempotencyConflict();
        return submitInTransaction(context,command,clientKey,true,Long.valueOf(binding.decision().version().version()),binding.decision().version().reference().origin()==Origin.PREPARED,binding.id());
    }
    private static void idempotencyConflict() { throw new ReportingRuntimeException(ReportingErrorCode.IDEMPOTENCY_CONFLICT,"REPORT_IDEMPOTENCY_CONFLICT"); }

    private ReportExecution submitInTransaction(
            SecurityContext context,
            SubmitReportCommand command,
            String clientKey,
            boolean allowFixedVersion,
            Long selectedVersionId,
            boolean allowSealedVersion,
            Long routeBindingId
    ) {
        ReportDefinition definition = definitions.findByCode(context.appId(), requiredText(command.reportCode()))
                .orElseThrow(ReportExecutionApplicationService::notFound);
        if (!definition.enabled() && !allowSealedVersion
                || selectedVersionId == null && definition.currentPublishedVersionId() == null) {
            throw conflict();
        }
        boolean fixedVersion = command.reportVersionId() != null || selectedVersionId != null;
        Long versionId = selectedVersionId != null
                ? requiredId(selectedVersionId)
                : command.reportVersionId() == null
                        ? definition.currentPublishedVersionId() : requiredId(command.reportVersionId());
        if (!allowFixedVersion && !Objects.equals(versionId, definition.currentPublishedVersionId())) {
            if (!allowSealedVersion) {
                throw conflict();
            }
        }
        var admission = allowSealedVersion ? null : referenceAdmission.get();
        if (admission != null) {
            admission.lockAndVerify(context, versionId);
            var locked = definitions.findById(context.appId(), definition.id()).orElseThrow(ReportExecutionApplicationService::notFound);
            if (!locked.equals(definition)) throw conflict();
        }
        ReportVersion version = (allowSealedVersion
                ? versions.findForRuntime(context.appId(), versionId)
                : versions.findById(context.appId(), versionId))
                .orElseThrow(ReportExecutionApplicationService::notFound);
        if (!Objects.equals(version.appId(), context.appId())
                || !Objects.equals(version.reportDefinitionId(), definition.id())
                || !definition.enabled() && version.status() != ReportVersionStatus.SEALED
                || !canExecuteVersion(version, definition.currentPublishedVersionId(), fixedVersion,
                        allowFixedVersion, allowSealedVersion)
                || version.compiledPlanDigest() == null) {
            throw conflict();
        }

        Map<String, ReportScalar> parameters = ReportParameterNormalizer.normalize(
                version.payload().parameters(), command.parameters());
        requireParameterBytes(parameters);
        String parameterDigest = digests.parameters(parameters);
        String dataScopeDigest = digests.dataScope(context);
        String securityDigest = digests.securityContext(context);
        Optional<ReportExecution> existing = executions.findByIdempotency(
                context.appId(), context.tenantId(), version.id(), clientKey);
        if (existing.isPresent()) {
            return requireMatching(existing.orElseThrow(), version.id(), parameterDigest,
                    context.actor().actorId(), command.triggerType());
        }

        ReportParameterEnvelope envelope = parameterProtector.protect(version.payload().parameters(), parameters);
        executions.lockTenantSubmission(context.appId(), context.tenantId());
        existing = executions.findByIdempotency(
                context.appId(), context.tenantId(), version.id(), clientKey);
        if (existing.isPresent()) {
            return requireMatching(existing.orElseThrow(), version.id(), parameterDigest,
                    context.actor().actorId(), command.triggerType());
        }
        quotaPolicy.requireAllowed(quotaPolicy.checkExecutionSubmission(context));

        Long executionId = requiredId(idSupplier.getAsLong());
        ReportExecutionDispatchPort.Submission submission = dispatch.submit(new ReportExecutionDispatchPort.SubmitRequest(
                executionId, context.appId(), context.appCode(), context.tenantId(),
                context.actor().actorId(), version.id(), namespacedKey(version.id(), clientKey),
                command.triggerType(), 3, properties.getRuntime().getExecutionTimeout()));
        if (!Objects.equals(submission.executionId(), executionId)) {
            ReportExecution winner = executions.findById(
                            context.appId(), context.tenantId(), submission.executionId())
                    .orElseThrow(() -> new ReportingRuntimeException(
                            ReportingErrorCode.EXECUTION_NOT_READY, "REPORT_EXECUTION_NOT_READY"));
            return requireMatching(winner, version.id(), parameterDigest,
                    context.actor().actorId(), command.triggerType());
        }

        ReportExecution queued = ReportExecution.queue(executionId, context.appId(), context.tenantId(),
                definition.id(), version.id(), context.actor().actorId(),
                context.actor().actorId(), submission.asyncJobId(), clientKey, command.triggerType(),
                envelope, parameterDigest, dataScopeDigest, securityDigest, version.compiledPlanDigest(),
                clock.instant(), routeBindingId);
        try {
            executions.insert(queued);
            return queued;
        } catch (RuntimeException exception) {
            return executions.findByIdempotency(
                            context.appId(), context.tenantId(), version.id(), clientKey)
                    .map(winner -> requireMatching(winner, version.id(), parameterDigest,
                            context.actor().actorId(), command.triggerType()))
                    .orElseThrow(() -> exception);
        }
    }

    private static boolean canExecuteVersion(
            ReportVersion version,
            Long currentPublishedVersionId,
            boolean fixedVersion,
            boolean allowFixedVersion,
            boolean allowSealedVersion
    ) {
        if (allowSealedVersion) {
            return version.status() == ReportVersionStatus.SEALED
                    || version.status() == ReportVersionStatus.PUBLISHED
                    || version.status() == ReportVersionStatus.ARCHIVED;
        }
        if (version.status() == ReportVersionStatus.PUBLISHED) {
            return Objects.equals(version.id(), currentPublishedVersionId);
        }
        return fixedVersion && allowFixedVersion && version.status() == ReportVersionStatus.ARCHIVED;
    }

    private void requireParameterBytes(Map<String, ReportScalar> parameters) {
        int bytes = canonicalJson.write(parameters).getBytes(StandardCharsets.UTF_8).length;
        if (bytes > properties.getLimits().getParameterBytes()) {
            throw new ReportingRuntimeException(ReportingErrorCode.LIMIT_EXCEEDED,
                    "REPORT_PARAMETER_LIMIT_EXCEEDED");
        }
    }

    private static ReportExecution requireMatching(ReportExecution execution, Long versionId,
                                                   String parameterDigest, Long principalId,
                                                   ReportTriggerType triggerType) {
        if (!Objects.equals(execution.reportVersionId(), versionId)
                || !Objects.equals(execution.parameterDigest(), parameterDigest)
                || !Objects.equals(execution.executionPrincipalId(), principalId)
                || execution.triggerType() != triggerType) {
            throw new ReportingRuntimeException(ReportingErrorCode.IDEMPOTENCY_CONFLICT,
                    "REPORT_IDEMPOTENCY_CONFLICT");
        }
        return execution;
    }

    private static String namespacedKey(Long reportVersionId, String clientKey) {
        return "report-execution:" + reportVersionId + ":" + sha256(clientKey);
    }

    private static String sha256(String value) {
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String requireIdempotencyKey(String value) {
        String required = requiredText(value);
        if (required.getBytes(StandardCharsets.UTF_8).length > MAXIMUM_IDEMPOTENCY_KEY_BYTES) {
            invalidRequest();
        }
        return required;
    }

    private static Long requiredId(Long value) {
        if (value == null || value <= 0) invalidRequest();
        return value;
    }

    private static String requiredText(String value) {
        if (value == null || value.isBlank()) invalidRequest();
        return value;
    }

    private static void invalidRequest() {
        throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST, "REPORT_INVALID_REQUEST");
    }

    private static ReportingRuntimeException notFound() {
        return new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
    }

    private static ReportingRuntimeException conflict() {
        return new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
    }

    private static ReportingRuntimeException conflict(Throwable cause) {
        return new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT,
                "REPORT_STATE_CONFLICT", cause);
    }

    private static ReportingRuntimeException releaseUnavailable() {
        return new ReportingRuntimeException(
                ReportingErrorCode.RELEASE_UNAVAILABLE, "REPORT_RELEASE_UNAVAILABLE");
    }

    private <T> T inTransaction(java.util.function.Supplier<T> operation) {
        T result = transactions.execute(status -> operation.get());
        if (result == null) throw new IllegalStateException("report transaction returned no result");
        return result;
    }

    public record SubmitReportCommand(String reportCode, Long reportVersionId,
                                      Map<String, ReportScalar> parameters,
                                      String idempotencyKey, ReportTriggerType triggerType) {
        public SubmitReportCommand {
            parameters = Map.copyOf(Objects.requireNonNull(parameters, "parameters"));
            Objects.requireNonNull(triggerType, "triggerType");
        }
    }
}
