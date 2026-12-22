package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.asynctask.core.AsyncJobExecutionResources;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.function.Function;

/** Dispatch bridges supply the final route; blocking calls run outside every coordination transaction. */
public final class FileParseResourceCalls implements AutoCloseable {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(FileParseResourceCalls.class);
    private final FileParseResourceAdmission admission;
    private final io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner debugOwners;
    private final FileParseRequestRepository requests;
    private final FileParsingProperties properties;
    private final Clock clock;
    private final List<FileParseResourceRegistration> registrations;
    private final ExecutorService calls = Executors.newVirtualThreadPerTaskExecutor();
    private FileParseExecutionDeadline executionDeadline;

    public FileParseResourceCalls withExecutionDeadline(FileParseExecutionDeadline deadline) {
        executionDeadline = Objects.requireNonNull(deadline);
        return this;
    }
    public FileParseResourceCalls(FileParseResourceAdmission admission, FileParseRequestRepository requests,
            FileParsingProperties properties, Clock clock, List<FileParseResourceRegistration> registrations) {
        this(admission, requests, properties, clock, registrations, null);
    }
    public FileParseResourceCalls(FileParseResourceAdmission admission, FileParseRequestRepository requests,
            FileParsingProperties properties, Clock clock, List<FileParseResourceRegistration> registrations,
            io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner debugOwners) {
        this.debugOwners = debugOwners;
        this.admission = Objects.requireNonNull(admission); this.requests = Objects.requireNonNull(requests);
        this.properties = Objects.requireNonNull(properties); this.clock = Objects.requireNonNull(clock);
        this.registrations = List.copyOf(registrations);
    }
    public <T> T execute(Long tenantId, Long appId, Long requestId, String identity, String kind, String provider,
            String profile, Duration timeout, Supplier<T> operation) {
        return execute(tenantId,appId,requestId,identity,kind,provider,profile,timeout,operation,ignored -> true);
    }
    public <T> T execute(Long tenantId, Long appId, Long requestId, String identity, String kind, String provider,
            String profile, Duration timeout, Supplier<T> operation, java.util.function.Predicate<T> confirmedCompleted) {
        return executeOwned(tenantId, appId, requestId, identity, kind, provider, profile, profile, null, timeout,
                ignored -> operation.get(), confirmedCompleted);
    }

    public <T> T executeOwned(Long tenantId, Long appId, Long requestId, String identity, String kind, String provider,
            String resourceProfile, String credentialProfile, String target, Duration timeout,
            Function<FileParseHttpProviderAttempt, T> operation, java.util.function.Predicate<T> confirmedCompleted) {
        Objects.requireNonNull(confirmedCompleted);
        var request = requests.findSnapshotById(tenantId, appId, requestId).orElseThrow();
        if (request.status() != FileParseRequestStatus.PROCESSING) {
            throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_REQUEST_INACTIVE", false);
        }
        if (executionDeadline == null) throw new IllegalStateException("file parse execution deadline resolver is unavailable");
        var job = executionDeadline.requireJob(request);
        Instant deadline = job.timeoutAt();
        if (!deadline.isAfter(clock.instant()))
            throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_WAIT_EXPIRED", false);
        return dispatch(new FileParseResourceContext(tenantId, appId, requestId, request.asyncJobId(), identity),
                deadline, job.attempts(), kind, provider, resourceProfile, credentialProfile, target, timeout, operation, confirmedCompleted, () -> { });
    }
    public <T> T executeDebug(io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection selection, String logicalCall, String kind, String provider, String profile, Duration timeout,
            Supplier<T> operation, java.util.function.Predicate<T> confirmedCompleted) {
        var route = new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Route(kind, provider, profile);
        return executeDebugRoute(execution, selection, logicalCall, route, profile, profile, null, timeout,
                ignored -> operation.get(), confirmedCompleted);
    }
    /** Native OCR freezes the profile digest, while the shared native resource pool uses code.version. */
    public <T> T executeDebugOcr(io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection selection,String logicalCall,String provider,
            io.saasforge.ocr.domain.OcrExecutionProfile profile,Duration timeout,Supplier<T> operation,java.util.function.Predicate<T> confirmedCompleted) {
        return executeDebugOcrOwned(execution, selection, logicalCall, provider, profile, null, timeout,
                ignored -> operation.get(), confirmedCompleted);
    }

    public <T> T executeDebugOcrOwned(io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection selection, String logicalCall, String provider,
            io.saasforge.ocr.domain.OcrExecutionProfile profile, String target, Duration timeout,
            Function<FileParseHttpProviderAttempt, T> operation, java.util.function.Predicate<T> confirmedCompleted) {
        if (profile != null && (!profile.sourceAppId().equals(execution.scope().sourceAppId()) || !profile.providerCode().equals(provider))) {
            throw new IllegalArgumentException("DEBUG_OCR_RESOURCE_PROFILE_SCOPE");
        }
        var route = new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Route("ocr", provider, profile == null ? "default" : profile.digest());
        return executeDebugRoute(execution, selection, logicalCall, route, profile == null ? "default" : profile.code()+"."+profile.version(),
                profile == null ? null : profile.digest(), target, timeout, operation, confirmedCompleted);
    }

    public <T> T executeDebugAiOwned(io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection selection, String logicalCall, String provider,
            String profile, String model, Duration timeout, Function<FileParseHttpProviderAttempt, T> operation,
            java.util.function.Predicate<T> confirmedCompleted) {
        var route = new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Route("ai", provider, profile);
        return executeDebugRoute(execution, selection, logicalCall, route, profile, profile, model, timeout, operation, confirmedCompleted);
    }

    private <T> T executeDebugRoute(io.saasforge.fileparsing.application.debug.FileParseDebugExecution execution,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Selection selection, String logicalCall,
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Route route, String resourceProfile,
            String credentialProfile, String target, Duration timeout, Function<FileParseHttpProviderAttempt, T> operation,
            java.util.function.Predicate<T> confirmedCompleted) {
        if (debugOwners == null) throw new IllegalStateException("DEBUG_RUN owner verification is required");
        var run = debugOwners.requireProvider(execution, selection, route).run();
        if (run.mode() != io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.PARSE_COMPARE)
            throw new IllegalStateException("RULE_REPLAY forbids provider calls");
        return dispatch(execution.resourceContext(selection.side().name() + ":" + selection.planDigest() + ":" + logicalCall),
                run.deadline(), execution.jobAttempt(), route.kind(), route.provider(), resourceProfile, credentialProfile, target, timeout,
                operation, confirmedCompleted, () -> debugOwners.requireProvider(execution, selection, route));
    }
    private <T> T dispatch(FileParseResourceContext context, Instant ownerDeadline, int jobAttempt, String kind, String provider,
            String profile, String credentialProfile, String target, Duration timeout, Function<FileParseHttpProviderAttempt, T> operation,
            java.util.function.Predicate<T> confirmedCompleted, Runnable revalidate) {
        Objects.requireNonNull(confirmedCompleted);
        Long appId = context.sourceAppId();
        Instant now = clock.instant();
        if (!ownerDeadline.isAfter(now)) throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_WAIT_EXPIRED", false);
        Instant deadline = now.plus(timeout);
        if (deadline.isAfter(ownerDeadline)) deadline = ownerDeadline;
        var policy=FileParseResourcePolicies.resolve(appId,kind,provider,profile,registrations,properties);
        var owner=Objects.requireNonNull(admission.tryAcquireOwner(context,properties.getOwnerConcurrency(),properties.getResourcePolicyGeneration(),deadline));
        FileParseResourcePermit permit;
        try {permit=Objects.requireNonNull(admission.tryAcquire(context, policy, deadline));}
        catch (RuntimeException unavailable) {release(owner,() -> true);throw unavailable;}
        if ("ocr".equals(kind) && context.ownerType() == FileParseResourceContext.OwnerType.REQUEST) {
            try {admission.markOcrDispatched(permit);}
            catch(RuntimeException notDispatched) {releaseBoth(permit,owner,() -> true);throw notDispatched;}
        }
        java.util.concurrent.Future<T> future;
        try {
            future = calls.submit(AsyncJobExecutionResources.carry(() -> {
                revalidate.run();
                return operation.apply(new FileParseHttpProviderAttempt(permit, kind, provider, credentialProfile, target, jobAttempt));
            }));
        }
        catch (java.util.concurrent.RejectedExecutionException notSubmitted) {releaseBoth(permit,owner,() -> true);throw notSubmitted;}
        try {
            T result = future.get(Math.max(1, Duration.between(clock.instant(), deadline).toMillis()), TimeUnit.MILLISECONDS);
            releaseBoth(permit,owner,() -> confirmedCompleted.test(result));
            return result;
        } catch (InterruptedException interrupted) {
            future.cancel(true); Thread.currentThread().interrupt();
            throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_CALL_INTERRUPTED", true);
        } catch (TimeoutException timeoutFailure) {
            future.cancel(true);
            throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_CALL_TIMEOUT", true);
        } catch (ExecutionException failure) {
            if ("ocr".equals(kind)
                    && failure.getCause() instanceof io.saasforge.ocr.application.OcrCapabilityException ocrFailure
                    && ocrFailure.outcomeKnown()) {
                if (context.ownerType() == FileParseResourceContext.OwnerType.REQUEST && ocrFailure.retryable()) {
                    try {
                        admission.confirmOcrRetryableFailure(permit, jobAttempt);
                    } catch (RuntimeException unavailable) {
                        LOG.warn("File parse OCR failure confirmation deferred to expiry; leaseId={}", permit.leaseId());
                    }
                    release(owner, () -> true);
                } else {
                    releaseBoth(permit,owner,() -> true);
                }
            }
            if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_CALL_FAILED", true);
        }
        // Unknown, interrupted and timed-out calls retain occupancy through the fixed deadline plus grace.
    }
    private void releaseBoth(FileParseResourcePermit provider,FileParseResourcePermit owner,java.util.function.BooleanSupplier confirmed) {
        final boolean known;
        try {known=confirmed.getAsBoolean();}
        catch (RuntimeException unavailable) {return;}
        release(provider,() -> known);release(owner,() -> known);
    }
    private void release(FileParseResourcePermit permit, java.util.function.BooleanSupplier confirmedCompleted) {
        try {
            admission.release(permit, confirmedCompleted.getAsBoolean());
        } catch (RuntimeException releaseFailure) {
            // Fixed expiry still fences this permit; retain the original confirmed result or failure.
            LOG.warn("File parse resource release deferred to expiry; leaseId={}", permit.leaseId());
        }
    }

    /** Admitted Flow work keeps the original deadline. Effect adapters commit their own reservation before dispatch. */
    public <T> T executeAdmitted(Instant originalDeadline,Supplier<T> operation) {
        Objects.requireNonNull(originalDeadline);Objects.requireNonNull(operation);
        if(!originalDeadline.isAfter(clock.instant()))throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_WAIT_EXPIRED",false);
        var future=calls.submit(operation::get);
        try {return future.get(Math.max(1,Duration.between(clock.instant(),originalDeadline).toMillis()),TimeUnit.MILLISECONDS);}
        catch(InterruptedException interrupted) {Thread.currentThread().interrupt();throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_CALL_INTERRUPTED",true);}
        catch(TimeoutException timeout) {throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_CALL_TIMEOUT",true);}
        catch(ExecutionException failed) {
            if(failed.getCause() instanceof RuntimeException runtime)throw runtime;
            throw new FileParseStageExecutionException("FILE_PARSE_RESOURCE_CALL_FAILED",true);
        } finally {future.cancel(true);}
    }

    @Override public void close() { calls.shutdownNow(); }
}
