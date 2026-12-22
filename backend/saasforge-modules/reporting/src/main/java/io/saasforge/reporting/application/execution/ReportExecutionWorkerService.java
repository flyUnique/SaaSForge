package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingEventContexts;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.compilation.ReportDependencySnapshotIdentity;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionContextPort;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportMetricContract;

import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportParameterProtector;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;

import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.execution.ReportComputationResult;
import io.saasforge.reporting.domain.event.ReportingEventPayloads;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotManifest;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotStorageType;
import io.saasforge.reporting.domain.formula.ReportFunction;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.core.routing.RouteModels.Binding;
import io.saasforge.metadatarelease.core.routing.RouteModels.Origin;
import io.saasforge.security.SecurityContextHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public final class ReportExecutionWorkerService {

    private static final String RUN_PERMISSION = "report:execution:run";
    private static final Logger LOGGER = LoggerFactory.getLogger(ReportExecutionWorkerService.class);

    private final ReportDefinitionRepository definitions;
    private final ReportVersionRepository versions;
    private final ReportVersionDependencyRepository dependencies;
    private final ReportExecutionRepository executions;
    private final ReportResultSnapshotRepository snapshots;
    private final ReportExecutionContextPort executionContexts;
    private final ReportParameterProtector parameterProtector;
    private final ReportPlanCache planCache;
    private final ReportBiReadPort biReadPort;
    private final ReportFunctionRegistry functions;
    private final ReportRendererCatalog renderers;
    private final ReportPlanExecutor executor;
    private final ReportSnapshotStore snapshotStore;
    private final ReportCanonicalJson canonicalJson;
    private final ReportDigestService planDigests;
    private final ReportSecurityDigests securityDigests;
    private final ReportingProperties properties;
    private final ReportingMetrics metrics;
    private final ReportNotificationPort notifications;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final LongSupplier idSupplier;
    private final Supplier<RouteService> routes;

    public ReportExecutionWorkerService(
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportVersionDependencyRepository dependencies,
            ReportExecutionRepository executions,
            ReportResultSnapshotRepository snapshots,
            ReportExecutionContextPort executionContexts,
            ReportParameterProtector parameterProtector,
            ReportPlanCache planCache,
            ReportBiReadPort biReadPort,
            ReportFunctionRegistry functions,
            ReportPlanExecutor executor,
            ReportSnapshotStore snapshotStore,
            ReportCanonicalJson canonicalJson,
            ReportDigestService planDigests,
            ReportSecurityDigests securityDigests,
            ReportingProperties properties,
            ReportingMetrics metrics,
            ReportNotificationPort notifications,
            TransactionOperations transactions,
            Clock clock,
            LongSupplier idSupplier,
            Supplier<RouteService> routes,
            ReportRendererCatalog renderers
    ) {
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.dependencies = Objects.requireNonNull(dependencies, "dependencies");
        this.executions = Objects.requireNonNull(executions, "executions");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.executionContexts = Objects.requireNonNull(executionContexts, "executionContexts");
        this.parameterProtector = Objects.requireNonNull(parameterProtector, "parameterProtector");
        this.planCache = Objects.requireNonNull(planCache, "planCache");
        this.biReadPort = Objects.requireNonNull(biReadPort, "biReadPort");
        this.functions = Objects.requireNonNull(functions, "functions");
        this.renderers = Objects.requireNonNull(renderers, "renderers");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.snapshotStore = Objects.requireNonNull(snapshotStore, "snapshotStore");
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
        this.planDigests = Objects.requireNonNull(planDigests, "planDigests");
        this.securityDigests = Objects.requireNonNull(securityDigests, "securityDigests");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
        this.routes = Objects.requireNonNull(routes,"routes");
    }

    public WorkerResult execute(Long executionId, Long asyncJobId, String sourceAppCode) {
        SecurityContext trustedScope = SecurityContextHolder.requireContext();
        return execute(trustedScope.appId(), trustedScope.tenantId(), executionId, asyncJobId, sourceAppCode);
    }

    public WorkerResult execute(Long sourceAppId, Long tenantId, Long executionId,
                                Long asyncJobId, String sourceAppCode) {
        return execute(sourceAppId, tenantId, executionId, asyncJobId, sourceAppCode, 0);
    }

    public WorkerResult execute(Long sourceAppId, Long tenantId, Long executionId,
            Long asyncJobId, String sourceAppCode, int attempt) {
        Instant attemptStartedAt = clock.instant();
        ReportExecution currentExecution = null;
        String traceId = null;
        try {
            String requiredSourceAppCode = requiredText(sourceAppCode);
            StartResult started = start(sourceAppId, tenantId, executionId, asyncJobId);
            if (started.result() != null) return started.result();
            ReportExecution execution = started.execution();
            currentExecution = execution;
            if (!started.retry()) {
                metric(() -> metrics.queueWait(execution.triggerType(),
                        nonNegativeDuration(execution.submittedAt(), execution.startedAt())));
            }
            metric(() -> metrics.execution(ReportExecutionStatus.RUNNING, execution.triggerType()));
            SecurityContext context;
            context = reloadAndValidate(execution, requiredSourceAppCode);
            traceId = context.traceId();
            Binding routeBinding = routeBinding(context,execution);
            if (routeBinding != null) {
                verifyRouteBinding(context, execution, routeBinding);
            }
            logStart(context, execution);
            Map<String, io.saasforge.reporting.domain.formula.ReportScalar> parameters =
                    parameterProtector.restore(execution.parameterEnvelope());
            if (!Objects.equals(execution.parameterDigest(), securityDigests.parameters(parameters))) {
                throw permanent("REPORT_PARAMETER_DIGEST_MISMATCH");
            }
            ReportDefinition definition = definitions.findById(execution.sourceAppId(), execution.reportDefinitionId())
                    .orElseThrow(() -> permanent("REPORT_DEFINITION_NOT_FOUND"));
            boolean installed = installedBinding(routeBinding);
            if ((!definition.enabled() && !installed)
                    || !Objects.equals(definition.appId(), execution.sourceAppId())) {
                throw permanent("REPORT_DEFINITION_DISABLED");
            }
            ReportVersion version = (installed
                    ? versions.findForRuntime(execution.sourceAppId(), execution.reportVersionId())
                    : versions.findById(execution.sourceAppId(), execution.reportVersionId()))
                    .orElseThrow(() -> permanent("REPORT_VERSION_NOT_FOUND"));
            if (!Objects.equals(version.appId(), execution.sourceAppId())
                    || !Objects.equals(version.reportDefinitionId(), definition.id())
                    || (installed ? version.status() != ReportVersionStatus.SEALED
                        : version.status() != ReportVersionStatus.PUBLISHED && version.status() != ReportVersionStatus.ARCHIVED)) {
                throw permanent("REPORT_VERSION_STATE_CONFLICT");
            }
            if (!Objects.equals(installed ? version.installedDigest() : version.currentDefinitionContentDigest(),routeBinding.decision().version().digest())) throw permanent("REPORT_ROUTE_BINDING_MISMATCH");
            CompiledReportPlan plan = loadPlan(version, execution.compiledPlanDigest());
            verifyPinnedDependencies(context, execution.reportVersionId(), plan, routeBinding);
            var queryContext = attempt > 0 ? executionContexts.forDatasetExecution(context, execution, attempt) : context;
            ReportComputationResult computation = executor.execute(queryContext, plan, parameters,
                    runContext(execution, version, routeBinding),
                    ReportExecutionLimits.formal(properties), cancellation(execution));
            WorkerResult result = persistSuccess(context, execution, version, plan, computation);
            if (result.succeeded()) {
                String eventTraceId = ReportingEventContexts.effectiveTraceId(context.traceId());
                notifications.publish(ReportingEventContexts.from(context),
                        ReportingEventPayloads.executionSucceeded(execution, result.snapshotId(), eventTraceId));
                recordSuccess(context, execution, computation, attemptStartedAt);
            } else {
                recordFailure(sourceAppId, tenantId, executionId, asyncJobId, result.errorCode(),
                        attemptStartedAt, execution, context.traceId());
            }
            return result;
        } catch (WorkerFailure failure) {
            recordFailure(sourceAppId, tenantId, executionId, asyncJobId, failure.code(), attemptStartedAt,
                    currentExecution, traceId);
            return failure(executionId, failure.code(), failure.retryable());
        } catch (ReportExecutionFailure failure) {
            recordFailure(sourceAppId, tenantId, executionId, asyncJobId, failure.code(), attemptStartedAt,
                    currentExecution, traceId);
            return failure(executionId, failure.code(), retryable(failure.code()));
        } catch (ReportingRuntimeException failure) {
            recordFailure(sourceAppId, tenantId, executionId, asyncJobId, stableCode(failure), attemptStartedAt,
                    currentExecution, traceId);
            return failure(executionId, stableCode(failure), false);
        } catch (RuntimeException failure) {
            recordFailure(sourceAppId, tenantId, executionId, asyncJobId,
                    "REPORT_INTERNAL_FAILURE", attemptStartedAt, currentExecution, traceId);
            return failure(executionId, "REPORT_INTERNAL_FAILURE", false);
        }
    }

    private Binding routeBinding(SecurityContext context,ReportExecution execution) {
        RouteService authority=routes.get();
        if(authority==null || execution.routeBindingId()==null) throw permanent("REPORT_ROUTE_BINDING_REQUIRED");
        return authority.binding(context,execution.routeBindingId());
    }
    private void verifyRouteBinding(SecurityContext context,ReportExecution execution,Binding binding) {
        if(!binding.sourceAppId().equals(execution.sourceAppId()) || !binding.tenantId().equals(execution.tenantId())
                || !binding.decision().version().version().equals(execution.reportVersionId().toString())) throw permanent("REPORT_ROUTE_BINDING_MISMATCH");
        routes.get().verify(context,binding);
    }
    private static boolean installedBinding(Binding binding) { return binding.decision().version().reference().origin()==Origin.PREPARED; }
    private static Long installationId(Binding binding) { return binding.decision().version().reference().preparation().installationId(); }
    private static ReportRunContext runContext(ReportExecution execution,ReportVersion version,Binding binding) {
        return new ReportRunContext(execution.startedAt(),version.payload().zoneId(),version.payload().locale(),binding.id(),binding.decision().policyRevision());
    }

    public void failTerminal(Long sourceAppId, Long tenantId, Long executionId, Long asyncJobId,
                             String errorCode, String errorMessage, String sourceAppCode) {
        failTerminal(sourceAppId, tenantId, executionId, asyncJobId, errorCode, errorMessage, null, sourceAppCode);
    }

    public void failTerminal(Long sourceAppId, Long tenantId, Long executionId, Long asyncJobId,
                             String errorCode, String errorMessage, String traceId, String sourceAppCode) {
        inTransaction(() -> {
            Long requiredSourceAppId = requiredId(sourceAppId);
            Long requiredTenantId = requiredId(tenantId);
            Long requiredExecutionId = requiredId(executionId);
            String requiredSourceAppCode = requiredText(sourceAppCode);
            ReportExecution current = executions.findByIdForUpdate(
                            requiredSourceAppId, requiredTenantId, requiredExecutionId)
                    .orElse(null);
            if (current == null) {
                return Boolean.FALSE;
            }
            if (!Objects.equals(current.sourceAppId(), requiredSourceAppId)
                    || !Objects.equals(current.tenantId(), requiredTenantId)
                    || !Objects.equals(current.id(), requiredExecutionId)
                    || !Objects.equals(current.asyncJobId(), requiredId(asyncJobId))) {
                throw new WorkerFailure("REPORT_ASYNC_JOB_IDENTITY_MISMATCH", false);
            }
            if (current.status() == ReportExecutionStatus.CANCELLED
                    || current.status() == ReportExecutionStatus.SUCCEEDED
                    || current.status() == ReportExecutionStatus.FAILED) {
                return Boolean.FALSE;
            }
            if (current.status() != ReportExecutionStatus.RUNNING) return Boolean.FALSE;
            ReportExecution failed = current.fail(safeErrorCode(errorCode), safeMessage(errorMessage), clock.instant());
            executions.transition(current, failed);
            String eventTraceId = ReportingEventContexts.effectiveTraceId(traceId);
            notifications.publish(ReportingEventContexts.fallback(
                            failed.sourceAppId(), failed.tenantId(), requiredSourceAppCode, PrincipalType.SYS_USER,
                            failed.executionPrincipalId(), null, eventTraceId),
                    ReportingEventPayloads.executionFailed(failed, failed.errorCode(), eventTraceId));
            return Boolean.TRUE;
        });
    }

    private StartResult start(Long sourceAppId, Long tenantId, Long executionId, Long asyncJobId) {
        return inTransaction(() -> {
            Long requiredSourceAppId = requiredId(sourceAppId);
            Long requiredTenantId = requiredId(tenantId);
            Long requiredExecutionId = requiredId(executionId);
            ReportExecution current = executions.findByIdForUpdate(
                            requiredSourceAppId, requiredTenantId, requiredExecutionId)
                    .orElse(null);
            if (current == null) {
                throw new WorkerFailure("REPORT_EXECUTION_NOT_READY", true);
            }
            if (!Objects.equals(current.sourceAppId(), requiredSourceAppId)
                    || !Objects.equals(current.tenantId(), requiredTenantId)
                    || !Objects.equals(current.id(), requiredExecutionId)
                    || !Objects.equals(current.asyncJobId(), requiredId(asyncJobId))) {
                throw new WorkerFailure("REPORT_ASYNC_JOB_IDENTITY_MISMATCH", false);
            }
            if (current.status() == ReportExecutionStatus.SUCCEEDED) {
                return new StartResult(current, existingSnapshot(current), false);
            }
            if (current.status() == ReportExecutionStatus.CANCELLED) {
                return new StartResult(current, failure(current.id(), "REPORT_EXECUTION_CANCELLED", false), false);
            }
            if (current.status() == ReportExecutionStatus.FAILED) {
                return new StartResult(current, failure(current.id(), safeErrorCode(current.errorCode()), false), false);
            }
            if (current.status() == ReportExecutionStatus.QUEUED) {
                ReportExecution running = current.start(asyncJobId, clock.instant());
                executions.transition(current, running);
                return new StartResult(running, null, false);
            }
            if (current.status() != ReportExecutionStatus.RUNNING) {
                throw new WorkerFailure("REPORT_EXECUTION_STATE_CONFLICT", false);
            }
            return new StartResult(current, null, true);
        });
    }

    private SecurityContext reloadAndValidate(ReportExecution execution, String sourceAppCode) {
        SecurityContext context = executionContexts.reload(execution.executionPrincipalId(), execution.tenantId(),
                execution.sourceAppId(), requiredText(sourceAppCode));
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !Objects.equals(context.actor().actorId(), execution.executionPrincipalId())
                || !Objects.equals(context.appId(), execution.sourceAppId())
                || !Objects.equals(context.appCode(), sourceAppCode)
                || !Objects.equals(context.tenantId(), execution.tenantId())) {
            throw new WorkerFailure("REPORT_SECURITY_CONTEXT_CHANGED", false);
        }
        if (!context.hasPermission(RUN_PERMISSION)) {
            throw new WorkerFailure("REPORT_FORBIDDEN", false);
        }
        if (!Objects.equals(execution.dataScopeDigest(), securityDigests.dataScope(context))
                || !Objects.equals(execution.securityDigest(), securityDigests.securityContext(context))) {
            throw new WorkerFailure("REPORT_SECURITY_CONTEXT_CHANGED", false);
        }
        return context;
    }

    private CompiledReportPlan loadPlan(ReportVersion version, String expectedDigest) {
        ReportPlanCacheKey cacheKey = new ReportPlanCacheKey(version.appId(), version.id(), expectedDigest);
        Optional<CompiledReportPlan> cached = planCache.get(cacheKey);
        if (cached.isPresent()) return requirePlanDigest(cached.orElseThrow(), expectedDigest);
        CompiledReportPlan plan = version.compiledPlan();
        if (plan == null) throw new WorkerFailure("REPORT_COMPILED_PLAN_MISSING", false);
        requirePlanDigest(plan, expectedDigest);
        planCache.put(cacheKey, plan);
        return plan;
    }

    private CompiledReportPlan requirePlanDigest(CompiledReportPlan plan, String expectedDigest) {
        Map<String, Object> provisional = new LinkedHashMap<>();
        provisional.put("compilerVersion", plan.compilerVersion());
        provisional.put("schemaVersion", plan.schemaVersion());
        provisional.put("canonicalDefinition", plan.canonicalDefinition());
        provisional.put("definitionContentDigest", plan.definitionContentDigest());
        provisional.put("nodes", plan.nodes());
        provisional.put("layers", plan.layers());
        provisional.put("dependencies", plan.dependencies());
        String actual = planDigests.compiledPlanDigest(canonicalJson.write(provisional));
        if (!Objects.equals(expectedDigest, plan.compiledPlanDigest()) || !Objects.equals(expectedDigest, actual)) {
            throw new WorkerFailure("REPORT_DEPENDENCY_CHANGED", false);
        }
        return plan;
    }

    private void verifyPinnedDependencies(SecurityContext context, Long versionId, CompiledReportPlan plan,
                                          Binding binding) {
        List<ReportDependency> persisted = ReportDependencySnapshotIdentity.persistedIdentities(
                dependencies.findByVersion(context.appId(), versionId));
        List<ReportDependency> planned = ReportDependencySnapshotIdentity.persistedIdentities(plan.dependencies());
        if (!persisted.equals(planned)) throw new WorkerFailure("REPORT_DEPENDENCY_CHANGED", false);
        for (ReportDependency dependency : plan.dependencies()) {
            verifyPinnedDependency(context, dependency, binding);
        }
    }

    private void verifyPinnedDependency(SecurityContext context, ReportDependency dependency,
                                        Binding binding) {
        try {
            switch (dependency.dependencyType()) {
                case BI_DATASET_VERSION -> {
                    ReportDatasetContract current = !installedBinding(binding)
                            ? biReadPort.verifyDatasetVersionForExecution(context, dependency.resourceId())
                            : biReadPort.verifyDatasetVersionForInstallation(
                                    context, installationId(binding), dependency.resourceId(), false);
                    if (!Objects.equals(current.contentDigest(), dependency.contentDigest())
                            || !Objects.equals(Integer.toString(current.revisionNo()), dependency.version())) {
                        throw new WorkerFailure("REPORT_DEPENDENCY_CHANGED", false);
                    }
                }
                case BI_METRIC_VERSION -> {
                    ReportMetricContract current = !installedBinding(binding)
                            ? biReadPort.verifyMetricVersionForExecution(context, dependency.resourceId())
                            : biReadPort.verifyMetricVersionForInstallation(
                                    context, installationId(binding), dependency.resourceId(), false);
                    if (!Objects.equals(current.contentDigest(), dependency.contentDigest())
                            || !Objects.equals(Integer.toString(current.revisionNo()), dependency.version())) {
                        throw new WorkerFailure("REPORT_DEPENDENCY_CHANGED", false);
                    }
                }
                case REPORT_FUNCTION -> {
                    ReportFunction function = functions.require(dependency.resourceKey());
                    if (!Objects.equals(function.version(), dependency.version())
                            || !Objects.equals(function.contentDigest(), dependency.contentDigest())) {
                        throw new WorkerFailure("REPORT_DEPENDENCY_CHANGED", false);
                    }
                }
                case REPORT_RENDERER -> {
                    if (!renderers.matchesContract(dependency.resourceKey(), dependency.version(),
                            dependency.contentDigest())) throw new WorkerFailure("REPORT_DEPENDENCY_CHANGED", false);
                }
            }
        } catch (WorkerFailure failure) {
            throw failure;
        } catch (RuntimeException exception) {
            throw new WorkerFailure("REPORT_DEPENDENCY_CHANGED", false);
        }
    }

    private ReportCancellationProbe cancellation(ReportExecution execution) {
        return () -> {
            ReportExecution current = executions.findById(
                            execution.sourceAppId(), execution.tenantId(), execution.id())
                    .orElseThrow(() -> new ReportExecutionFailure(
                            "REPORT_EXECUTION_CANCELLED", "execution no longer exists"));
            if (current.status() == ReportExecutionStatus.CANCELLED) {
                throw new ReportExecutionFailure("REPORT_EXECUTION_CANCELLED", "execution was cancelled");
            }
        };
    }

    private WorkerResult persistSuccess(SecurityContext context, ReportExecution execution, ReportVersion version,
                                        CompiledReportPlan plan, ReportComputationResult computation) {
        Instant snapshotStartedAt = clock.instant();
        ReportSnapshotPayload payload = new ReportSnapshotPayload(computation.cellValues(),
                computation.regionResults(), computation.slotResults());
        SnapshotFileWrite fileWrite = new SnapshotFileWrite();
        try {
            WorkerResult result = withSecurityContext(context, () -> inTransaction(() -> {
                ReportExecution current = executions.findByIdForUpdate(
                                execution.sourceAppId(), execution.tenantId(), execution.id())
                        .orElseThrow(() -> new WorkerFailure("REPORT_EXECUTION_NOT_READY", true));
                if (current.status() == ReportExecutionStatus.SUCCEEDED) return existingSnapshot(current);
                if (current.status() == ReportExecutionStatus.CANCELLED) {
                    return failure(current.id(), "REPORT_EXECUTION_CANCELLED", false);
                }
                if (current.status() != ReportExecutionStatus.RUNNING
                        || !Objects.equals(current.asyncJobId(), execution.asyncJobId())) {
                    throw new WorkerFailure("REPORT_EXECUTION_STATE_CONFLICT", false);
                }
                ReportExecution succeeded = current.succeed(clock.instant());
                Long snapshotId = requiredId(idSupplier.getAsLong());
                fileWrite.begin(snapshotId);
                ReportSnapshotStore.SnapshotWriteRequest writeRequest =
                        new ReportSnapshotStore.SnapshotWriteRequest(succeeded.sourceAppId(), succeeded.tenantId(),
                                snapshotId, properties.getLimits().getInlineSnapshotBytes(),
                                "report-snapshot-" + snapshotId);
                requireExternalPayloadLimit(snapshotStore.estimateExternalPayloadCount(payload, writeRequest));
                ReportSnapshotStore.StoredPayload stored = snapshotStore.store(payload,
                        writeRequest, fileWrite::capture);
                metric(() -> metrics.resources(ReportingMetrics.Resource.SNAPSHOT_FILES,
                        stored.externalPayloads().size()));
                requireExternalPayloadLimit(stored.externalPayloads().size());
                fileWrite.captureEncodedPayloadBytes(stored.encodedPayloadBytes());
                ReportSnapshotManifest manifest = manifest(succeeded, version, plan, computation,
                        stored.externalPayloads(), manifestPayload(stored), stored.encodedPayloadBytes());
                ReportResultSnapshot snapshot = stored.storageType() == ReportSnapshotStorageType.INLINE
                        ? ReportResultSnapshot.inline(snapshotId, succeeded, manifest, stored.inlinePayload(),
                        stored.encodedManifestPayload(), clock.instant(),
                        properties.getLimits().getInlineSnapshotBytes())
                        : ReportResultSnapshot.fileBacked(snapshotId, succeeded, manifest, stored.payloadDigest(),
                        clock.instant());
                ReportExecution completed = succeeded.attachSnapshot(snapshotId);
                snapshots.insert(snapshot);
                executions.transition(current, completed);
                return WorkerResult.success(completed.id(), snapshot.id(), snapshot.payloadDigest());
            }));
            metric(() -> metrics.snapshotBytes(fileWrite.encodedPayloadBytes()));
            return result;
        } catch (RuntimeException exception) {
            fileWrite.logOrphans(context.traceId());
            throw exception;
        } finally {
            metric(() -> metrics.stageDuration(ReportingMetrics.Stage.SNAPSHOT_WRITE,
                    nonNegativeDuration(snapshotStartedAt, clock.instant())));
        }
    }

    private static ReportSnapshotManifest manifest(ReportExecution execution, ReportVersion version,
                                                   CompiledReportPlan plan,
                                                   ReportComputationResult computation,
                                                   List<io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload> externalPayloads,
                                                   ReportSnapshotPayload manifestPayload,
                                                   long encodedPayloadBytes) {
        Map<String, List<String>> slotSchemas = new TreeMap<>();
        for (Map.Entry<String, ReportSlotResult> entry : computation.slotResults().entrySet()) {
            Object value = entry.getValue().value();
            if (value instanceof ReportTable table) {
                slotSchemas.put(entry.getKey(), table.columns().stream().map(column -> column.columnKey()).toList());
            } else if (value instanceof ReportRepeatRegionResult region && !region.rows().isEmpty()) {
                List<String> columns = new ArrayList<>(region.rows().getFirst().sourceValues().keySet());
                columns.addAll(region.rows().getFirst().calculatedCells().keySet());
                slotSchemas.put(entry.getKey(), List.copyOf(columns));
            } else {
                slotSchemas.put(entry.getKey(), List.of());
            }
        }
        Map<String, Long> rowCounts = new TreeMap<>();
        computation.regionResults().forEach((key, value) -> rowCounts.put(key, (long) value.totalRows()));
        return new ReportSnapshotManifest(1, execution.id(), execution.reportDefinitionId(),
                execution.reportVersionId(), execution.sourceAppId(), execution.tenantId(),
                plan.definitionContentDigest(), plan.compiledPlanDigest(), execution.parameterDigest(),
                execution.dataScopeDigest(), execution.securityDigest(), plan.compilerVersion(),
                execution.startedAt(), version.payload().zoneId(), version.payload().locale(),
                computation.datasetExecutionStamps(), slotSchemas, rowCounts, externalPayloads, manifestPayload,
                encodedPayloadBytes);
    }

    private ReportSnapshotPayload manifestPayload(ReportSnapshotStore.StoredPayload stored) {
        if (stored.storageType() == ReportSnapshotStorageType.INLINE) {
            return new ReportSnapshotPayload(Map.of(), Map.of(), Map.of());
        }
        return canonicalJson.read(canonicalJson.readTree(
                new String(stored.encodedManifestPayload(), java.nio.charset.StandardCharsets.UTF_8)),
                ReportSnapshotPayload.class);
    }

    private void requireExternalPayloadLimit(long count) {
        if (count > properties.getRuntime().getMaximumFileBackedPayloadsPerSnapshot()) {
            throw new ReportingRuntimeException(ReportingErrorCode.LIMIT_EXCEEDED,
                    "REPORT_SNAPSHOT_FILE_PAYLOAD_LIMIT_EXCEEDED");
        }
    }

    private static <T> T withSecurityContext(SecurityContext context, java.util.function.Supplier<T> action) {
        SecurityContext previous = SecurityContextHolder.getContext().orElse(null);
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            if (previous == null) {
                SecurityContextHolder.clear();
            } else {
                SecurityContextHolder.setContext(previous);
            }
        }
    }

    private static final class SnapshotFileWrite {
        private Long snapshotId;
        private final List<io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload> externalPayloads =
                new ArrayList<>();
        private long encodedPayloadBytes;

        void begin(Long snapshotId) {
            this.snapshotId = snapshotId;
        }

        void capture(io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload payload) {
            externalPayloads.add(payload);
        }

        void captureEncodedPayloadBytes(long encodedPayloadBytes) {
            this.encodedPayloadBytes = encodedPayloadBytes;
        }

        long encodedPayloadBytes() {
            return encodedPayloadBytes;
        }

        void logOrphans(String traceId) {
            for (io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload payload : externalPayloads) {
                LOGGER.warn("report snapshot file orphan candidate snapshotId={} fileCode={} checksumSha256={} traceId={}",
                        snapshotId, payload.fileCode(), payload.checksumSha256(), traceId);
            }
        }
    }

    private WorkerResult existingSnapshot(ReportExecution execution) {
        ReportResultSnapshot snapshot = snapshots.findByExecution(
                        execution.sourceAppId(), execution.tenantId(), execution.id())
                .orElseThrow(() -> new WorkerFailure("REPORT_SNAPSHOT_CORRUPT", false));
        if (execution.snapshotId() != null && !Objects.equals(execution.snapshotId(), snapshot.id())) {
            throw new WorkerFailure("REPORT_SNAPSHOT_CORRUPT", false);
        }
        return WorkerResult.success(execution.id(), snapshot.id(), snapshot.payloadDigest());
    }

    private static boolean retryable(String code) {
        return "REPORT_BI_TIMEOUT".equals(code)
                || "REPORT_BI_CONNECTIVITY".equals(code)
                || "REPORT_BI_UNAVAILABLE".equals(code);
    }

    private void recordSuccess(SecurityContext context, ReportExecution execution,
                               ReportComputationResult computation, Instant attemptStartedAt) {
        long outputRows = computation.regionResults().values().stream()
                .mapToLong(ReportRepeatRegionResult::totalRows)
                .sum();
        metric(() -> metrics.execution(ReportExecutionStatus.SUCCEEDED, execution.triggerType()));
        metric(() -> metrics.executionDuration(ReportExecutionStatus.SUCCEEDED, execution.triggerType(),
                nonNegativeDuration(attemptStartedAt, clock.instant())));
        metric(() -> metrics.repeatRows(outputRows));
        LOGGER.info("report worker finish traceId={} executionId={} asyncJobId={} reportDefinitionId={} "
                        + "reportVersionId={} tenantId={} triggerType={} durationMs={} outputRows={} errorCode={}",
                context.traceId(), execution.id(), execution.asyncJobId(), execution.reportDefinitionId(),
                execution.reportVersionId(), execution.tenantId(), execution.triggerType(),
                nonNegativeDuration(attemptStartedAt, clock.instant()).toMillis(), outputRows, null);
    }

    private void recordFailure(Long sourceAppId, Long tenantId, Long executionId, Long asyncJobId,
                               String errorCode, Instant attemptStartedAt,
                               ReportExecution knownExecution, String traceId) {
        if (knownExecution != null) {
            recordFailure(knownExecution, asyncJobId, errorCode, attemptStartedAt, traceId);
            return;
        }
        try {
            executions.findById(sourceAppId, tenantId, executionId).ifPresentOrElse(execution ->
                            recordFailure(execution, asyncJobId, errorCode, attemptStartedAt, traceId),
                    () -> LOGGER.warn("report worker failure traceId={} executionId={} asyncJobId={} reportDefinitionId={} "
                                    + "reportVersionId={} tenantId={} triggerType={} durationMs={} outputRows={} errorCode={}",
                            traceId, executionId, asyncJobId, null, null, tenantId, null,
                            nonNegativeDuration(attemptStartedAt, clock.instant()).toMillis(), 0,
                            safeErrorCode(errorCode)));
        } catch (RuntimeException ignored) {
            LOGGER.warn("report worker failure traceId={} executionId={} asyncJobId={} reportDefinitionId={} "
                            + "reportVersionId={} tenantId={} triggerType={} durationMs={} outputRows={} errorCode={}",
                    traceId, executionId, asyncJobId, null, null, tenantId, null,
                    nonNegativeDuration(attemptStartedAt, clock.instant()).toMillis(), 0,
                    safeErrorCode(errorCode));
        }
    }

    private void recordFailure(ReportExecution execution, Long asyncJobId, String errorCode,
                               Instant attemptStartedAt, String traceId) {
        ReportExecutionStatus outcome = execution.status() == ReportExecutionStatus.CANCELLED
                ? ReportExecutionStatus.CANCELLED : ReportExecutionStatus.FAILED;
        Duration duration = nonNegativeDuration(attemptStartedAt, clock.instant());
        metric(() -> metrics.execution(outcome, execution.triggerType()));
        metric(() -> metrics.executionDuration(outcome, execution.triggerType(), duration));
        LOGGER.warn("report worker failure traceId={} executionId={} asyncJobId={} reportDefinitionId={} "
                        + "reportVersionId={} tenantId={} triggerType={} durationMs={} outputRows={} errorCode={}",
                traceId, execution.id(), asyncJobId, execution.reportDefinitionId(), execution.reportVersionId(),
                execution.tenantId(), execution.triggerType(), duration.toMillis(), 0,
                safeErrorCode(errorCode));
    }

    private static void logStart(SecurityContext context, ReportExecution execution) {
        LOGGER.info("report worker start traceId={} executionId={} asyncJobId={} reportDefinitionId={} "
                        + "reportVersionId={} tenantId={} triggerType={} durationMs={} outputRows={} errorCode={}",
                context.traceId(), execution.id(), execution.asyncJobId(), execution.reportDefinitionId(),
                execution.reportVersionId(), execution.tenantId(), execution.triggerType(), 0, 0, null);
    }

    private static Duration nonNegativeDuration(Instant startedAt, Instant completedAt) {
        return completedAt.isBefore(startedAt) ? Duration.ZERO : Duration.between(startedAt, completedAt);
    }

    private static void metric(Runnable operation) {
        try {
            operation.run();
        } catch (RuntimeException ignored) {
            // Metrics cannot alter a worker result.
        }
    }

    private static String stableCode(ReportingRuntimeException failure) {
        if (failure.getErrorCode() == ReportingErrorCode.SECURITY_CONTEXT_CHANGE) {
            return "REPORT_SECURITY_CONTEXT_CHANGED";
        }
        return failure.getExternalCode();
    }

    private static WorkerFailure permanent(String code) {
        return new WorkerFailure(code, false);
    }

    private static WorkerResult failure(Long executionId, String code, boolean retryable) {
        String stable = safeErrorCode(code);
        return WorkerResult.failure(executionId, stable, stable, retryable);
    }

    private static Long requiredId(Long value) {
        if (value == null || value <= 0) throw new WorkerFailure("REPORT_ASYNC_JOB_IDENTITY_MISMATCH", false);
        return value;
    }

    private static String requiredText(String value) {
        if (value == null || value.isBlank()) throw new WorkerFailure("REPORT_ASYNC_JOB_IDENTITY_MISMATCH", false);
        return value;
    }

    private static String safeErrorCode(String value) {
        return value != null && value.matches("REPORT_[A-Z0-9_]{1,120}")
                ? value : "REPORT_INTERNAL_FAILURE";
    }

    private static String safeMessage(String value) {
        if (value == null || value.isBlank()) return "REPORT_INTERNAL_FAILURE";
        String normalized = value.strip().replaceAll("[\\r\\n\\t]+", " ");
        if (!normalized.matches("REPORT_[A-Z0-9_ ]{1,480}")) return "REPORT_INTERNAL_FAILURE";
        return normalized.substring(0, Math.min(normalized.length(), 500));
    }

    private <T> T inTransaction(java.util.function.Supplier<T> operation) {
        T result = transactions.execute(status -> operation.get());
        if (result == null) throw new IllegalStateException("report transaction returned no result");
        return result;
    }

    private record StartResult(ReportExecution execution, WorkerResult result, boolean retry) { }

    private static final class WorkerFailure extends RuntimeException {
        private final String code;
        private final boolean retryable;

        private WorkerFailure(String code, boolean retryable) {
            super(code);
            this.code = code;
            this.retryable = retryable;
        }

        private String code() { return code; }
        private boolean retryable() { return retryable; }
    }

    public record WorkerResult(Long executionId, Long snapshotId, String payloadDigest,
                               String errorCode, String errorMessage, boolean retryable) {

        public WorkerResult {
            if (executionId == null || executionId <= 0) {
                throw new IllegalArgumentException("executionId is required");
            }
            if (snapshotId != null && snapshotId <= 0) {
                throw new IllegalArgumentException("snapshotId must be positive");
            }
            if (snapshotId != null && (payloadDigest == null || payloadDigest.isBlank())) {
                throw new IllegalArgumentException("payloadDigest is required for success");
            }
            if (snapshotId == null && (errorCode == null || errorCode.isBlank())) {
                throw new IllegalArgumentException("errorCode is required for failure");
            }
        }

        public static WorkerResult success(Long executionId, Long snapshotId, String payloadDigest) {
            return new WorkerResult(executionId, snapshotId, payloadDigest, null, null, false);
        }

        public static WorkerResult failure(Long executionId, String errorCode,
                                           String errorMessage, boolean retryable) {
            return new WorkerResult(executionId, null, null, errorCode, errorMessage, retryable);
        }

        public boolean succeeded() {
            return snapshotId != null;
        }
    }
}
