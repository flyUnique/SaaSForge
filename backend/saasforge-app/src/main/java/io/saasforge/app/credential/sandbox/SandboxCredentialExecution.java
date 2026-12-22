package io.saasforge.app.credential.sandbox;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmission;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequestContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/** Validates the Sandbox delivery origin in Job, instance, operation order. */
final class SandboxCredentialExecution {
    record Origin(SandboxControlRoutes.Route route, AsyncJob job, SandboxInstance instance,
            SandboxOperation operation, SecurityContext context, Instant deadline) { }

    private final SandboxControlRoutes routes;
    private final ObjectProvider<AsyncJobRepository> jobs;
    private final ObjectProvider<SandboxOperationRepository> operations;
    private final ObjectProvider<SandboxInstanceRepository> instances;
    private final IamTenantService tenants;
    private final IamAppClientRepository appClients;
    private final AppContextResolver apps;
    private final Clock clock;

    SandboxCredentialExecution(SandboxControlRoutes routes, ObjectProvider<AsyncJobRepository> jobs,
            ObjectProvider<SandboxOperationRepository> operations, ObjectProvider<SandboxInstanceRepository> instances,
            IamTenantService tenants, IamAppClientRepository appClients, AppContextResolver apps, Clock clock) {
        this.routes = routes;
        this.jobs = jobs;
        this.operations = operations;
        this.instances = instances;
        this.tenants = tenants;
        this.appClients = appClients;
        this.apps = apps;
        this.clock = clock;
    }

    Origin require(SandboxProviderRequestContext request, String provider, String reference, boolean lock) {
        var jobProof = request.jobProof();
        if (jobProof == null) throw denied();
        var scope = request.scope();
        var identity = jobProof.operation();
        var jobRepository = jobs.getObject();
        AsyncJob job = (lock ? jobRepository.findByIdForUpdate(scope.tenantId(), scope.sourceAppId(), jobProof.jobId())
                : jobRepository.findById(scope.tenantId(), scope.sourceAppId(), jobProof.jobId())).orElseThrow(SandboxCredentialExecution::denied);
        var deadline = job.timeoutAt() == null ? request.deadline() : earlier(request.deadline(), job.timeoutAt());
        if (job.executionScope() != ExecutionScope.APP || job.status() != AsyncJobStatus.RUNNING
                || job.attempts() != jobProof.attempt() || job.startedAt() == null
                || java.time.Duration.between(jobProof.startedAt(), job.startedAt()).abs().compareTo(java.time.Duration.ofNanos(1000)) >= 0
                || job.cancellationRequestedAt() != null || !clock.instant().isBefore(deadline)
                || !SandboxAsyncJobSubmission.JOB_TYPE.equals(job.jobType()) || !SandboxAsyncJobSubmission.BIZ_TYPE.equals(job.bizType())
                || !identity.operationId().toString().equals(job.bizId())
                || !identity.operationId().equals(SandboxAsyncJobSubmission.parseOnlyOperationId(job.payload()))
                || jobProof.reconciliation() != Boolean.TRUE.equals(job.payload().get("reconcile"))) throw denied();
        var instanceRepository = instances.getObject();
        var instance = (lock ? instanceRepository.findByIdForUpdate(scope, identity.sandboxId())
                : instanceRepository.findById(scope, identity.sandboxId())).orElseThrow(SandboxCredentialExecution::denied);
        var operationRepository = operations.getObject();
        var operation = (lock ? operationRepository.findByIdForUpdate(scope, identity.operationId())
                : operationRepository.findById(scope, identity.operationId())).orElseThrow(SandboxCredentialExecution::denied);
        var effective = request.operationIdentity();
        boolean restoreReadback = jobProof.reconciliation() && identity.operationType() == SandboxOperationType.SNAPSHOT_RESTORE
                && effective.operationType() == SandboxOperationType.SANDBOX_LIST
                && identity.operationId().equals(effective.operationId()) && identity.sandboxId().equals(effective.sandboxId());
        if (operation.status() != SandboxOperationStatus.IN_FLIGHT || operation.fencingToken() != jobProof.operationFence()
                || operation.versionNo() != jobProof.operationVersion()
                || !validDeliveryKey(job, identity.operationId(), operation.versionNo(), jobProof.reconciliation())
                || !operation.sandboxId().equals(identity.sandboxId()) || operation.operationType() != identity.operationType()
                || !operation.canonicalRequestDigest().equals(identity.canonicalRequestDigest())
                || !operation.idempotencyKey().equals(identity.idempotencyKey())
                || !identity.equals(effective) && !restoreReadback
                || !request.leaseId().equals("sandbox-operation-" + identity.operationId())) throw denied();
        if (instance.fencingToken() != request.fencingToken() || !instance.providerCode().equals(provider)
                || !instance.providerCode().equals(request.preparedBinding().providerCode())
                || !instance.protocolVersion().equals(request.preparedBinding().protocolVersion())
                || !instance.providerRouteDigest().equals(jobProof.routeDigest())
                || !instance.templateDigest().equals(request.templateDigest()) || !instance.profileDigest().equals(request.profileDigest())
                || !Objects.equals(instance.providerBindingDigest(), request.preparedBinding().digest())
                || !instance.providerScopeTag().filter(request.preparedBinding().providerScopeTag()::equals).isPresent()
                || !appClients.isTenantAppActive(scope.tenantId(), scope.sourceAppId())) throw denied();
        if (!java.util.Objects.equals(instance.providerBindingFormat().orElse(null), request.preparedBinding().format())
                || !io.saasforge.sandbox.provider.SandboxContentDigests.sha256(request.preparedBinding().canonicalPayload())
                        .equals(instance.providerBindingDigest())) throw denied();
        var route = routes.pinned(scope.sourceAppId(), instance.providerCode(), instance.protocolVersion(),
                instance.providerRouteDigest(), instance.templateDigest(), instance.providerRouteSnapshot(), lock)
                .orElseThrow(SandboxCredentialExecution::denied);
        var tenant = tenants.requireActiveTenantContext(scope.tenantId());
        var context = SecurityContext.systemExecution(tenant, apps.requireAppContext(scope.sourceAppId()), job.traceId(), reference);
        return new Origin(route, job, instance, operation, context, deadline);
    }

    String persistedRequest(SandboxProviderRequestContext request) {
        return operations.getObject().findTypedRequestJson(request.scope(), request.operationIdentity().operationId())
                .orElseThrow(SandboxCredentialExecution::denied);
    }

    private static boolean validDeliveryKey(AsyncJob job, Long operationId, long operationVersion, boolean reconciliation) {
        String key = reconciliation ? "sandbox-reconcile-" + operationId + "-" + (operationVersion - 1)
                : "sandbox-delivery-" + operationId;
        return job.idempotencyKey().equals(key);
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "SANDBOX_CONTROL_CREDENTIAL_ACCESS_DENIED");
    }
}
