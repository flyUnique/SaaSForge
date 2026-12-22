package io.saasforge.managedfunction.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobInvocationFence;
import io.saasforge.asynctask.core.AsyncJobInvocationLease;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionService;

import java.net.URI;
import java.time.Clock;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

public final class TaskScopedManagedFunctionAsyncInvocationSupport implements ManagedFunctionService.AsyncInvocationSupport {

    private final AsyncJobRepository jobRepository;
    private final AsyncJobWritebackTokenService writebackTokenService;
    private final URI writebackBaseUrl;
    private final String writebackKeyId;
    private final Clock clock;
    private final LocalAsyncInvocationSupport localAsyncInvocationSupport;

    public TaskScopedManagedFunctionAsyncInvocationSupport(
            AsyncJobRepository jobRepository,
            AsyncJobWritebackTokenService writebackTokenService,
            URI writebackBaseUrl,
            String writebackKeyId,
            Clock clock,
            LocalAsyncInvocationSupport localAsyncInvocationSupport
    ) {
        this.jobRepository = Objects.requireNonNull(jobRepository, "jobRepository must not be null");
        this.writebackTokenService = Objects.requireNonNull(
                writebackTokenService,
                "writebackTokenService must not be null"
        );
        this.writebackBaseUrl = Objects.requireNonNull(writebackBaseUrl, "writebackBaseUrl must not be null");
        this.writebackKeyId = requireText(writebackKeyId, "writebackKeyId");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.localAsyncInvocationSupport = Objects.requireNonNull(
                localAsyncInvocationSupport,
                "localAsyncInvocationSupport must not be null"
        );
    }

    @Override
    public ManagedFunctionEnvelopeCodec.Writeback createWriteback(ManagedFunctionInvokeCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        Long tenantId = parseLong(command.tenantId(), "tenantId");
        Long sourceAppId = parseLong(command.appId(), "appId");
        Long jobId = parseLong(command.jobId(), "jobId");
        String invocationCode = requireText(command.invocationCode(), "invocationCode");
        AsyncJob job = jobRepository.findByIdForUpdate(tenantId, sourceAppId, jobId)
                .orElseThrow(() -> new IllegalStateException("async job does not exist in source app for managed function writeback"));
        if (!sourceAppId.equals(job.sourceAppId())) {
            throw new IllegalStateException("async job source app does not match managed function command");
        }
        if (job.status() != AsyncJobStatus.RUNNING) {
            throw new IllegalStateException("async invocation requires a running async job");
        }
        if (job.attempts() < 1) {
            throw new IllegalStateException("async invocation requires a current job attempt");
        }
        if (job.timeoutAt() == null || !job.timeoutAt().isAfter(clock.instant())) {
            throw new IllegalStateException("async invocation requires a future job timeout");
        }
        if (!AsyncJobInvocationFence.hasInvocationEvidence(job, invocationCode)) {
            throw new IllegalStateException("async invocation evidence is required before writeback token issue");
        }
        AsyncJobInvocationFence.requireIdentity(job, new AsyncJobInvocationLease(tenantId, sourceAppId, jobId,
                job.attempts(), invocationCode, clock.instant(), job.timeoutAt()), clock.instant());
        return issue(new AsyncJobInvocationLease(tenantId, sourceAppId, jobId, job.attempts(),
                invocationCode, clock.instant(), job.timeoutAt()));
    }

    @Override
    public ManagedFunctionEnvelopeCodec.Writeback createOwnedWriteback(ManagedFunctionInvokeCommand command,
            Supplier<AsyncJobInvocationLease> ownerAdmission) {
        Long tenantId = parseLong(command.tenantId(), "tenantId");
        Long sourceAppId = parseLong(command.appId(), "appId");
        Long jobId = parseLong(command.jobId(), "jobId");
        String invocationCode = requireText(command.invocationCode(), "invocationCode");
        AsyncJobInvocationLease lease = Objects.requireNonNull(ownerAdmission.get(), "owner admission");
        if (!tenantId.equals(lease.tenantId()) || !sourceAppId.equals(lease.sourceAppId())
                || !jobId.equals(lease.jobId()) || !invocationCode.equals(lease.invocationCode()))
            throw new IllegalStateException("owned async writeback does not match the invocation");
        AsyncJob job = jobRepository.findById(tenantId, sourceAppId, jobId)
                .orElseThrow(() -> new IllegalStateException("owned async job is unavailable"));
        if (job.status() != AsyncJobStatus.WAITING_CALLBACK)
            throw new IllegalStateException("owned async writeback requires its waiting callback job");
        AsyncJobInvocationFence.requireIdentity(job, lease, clock.instant());
        return issue(lease);
    }

    private ManagedFunctionEnvelopeCodec.Writeback issue(AsyncJobInvocationLease lease) {
        String token = writebackTokenService.issue(new AsyncJobWritebackContext(
                lease.tenantId(), lease.sourceAppId(), lease.jobId(), lease.attempt(), lease.invocationCode(),
                EnumSet.of(AsyncJobWritebackOperation.PROGRESS, AsyncJobWritebackOperation.STEP_RESULT, AsyncJobWritebackOperation.RESULT),
                lease.issuedAt(), lease.expiresAt(), writebackKeyId
        ));
        return new ManagedFunctionEnvelopeCodec.Writeback(writebackUrl(lease.jobId()), token, lease.expiresAt());
    }

    @Override
    public void executeLocalAsync(
            ManagedFunctionInvokeCommand command,
            FunctionDefinition definition,
            Callable<Map<String, Object>> task
    ) {
        localAsyncInvocationSupport.executeLocalAsync(command, definition, task);
    }

    private String writebackUrl(Long jobId) {
        String base = writebackBaseUrl.toString();
        String normalizedBase = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        return normalizedBase + "/api/v1/async-jobs/" + jobId;
    }

    private static Long parseLong(String value, String field) {
        return io.saasforge.common.json.LongValueContract.positiveString(value, field);
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
