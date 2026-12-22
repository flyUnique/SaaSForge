package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import java.time.Instant;

public interface FileParseResourceAdmission {
    default FileParseResourcePermit tryAcquireOwner(FileParseResourceContext context,int concurrency,long generation,Instant deadline) {
        if (concurrency<1 || concurrency>32) throw new IllegalArgumentException("owner concurrency must be 1 to 32");
        String owner=io.saasforge.common.crypto.Sha256Digests.framed(context.tenantId().toString(),context.sourceAppId().toString(),context.ownerType().name(),context.ownerId().toString());
        var policy=new FileParseResourcePolicy(false,java.util.Set.of(),"budget-owner:"+owner,concurrency,concurrency,100000,java.time.Duration.ofMinutes(1),java.time.Duration.ofSeconds(30),generation);
        return tryAcquire(context.withCallIdentity("owner-budget:"+io.saasforge.common.crypto.Sha256Digests.framed(context.callIdentity())),policy,deadline);
    }
    default FileParseResourcePermit tryAcquireFlow(FileParseResourceContext context,int concurrency,long generation,Instant deadline) {
        if (context.flowOrigin()==null || concurrency<1 || concurrency>32) throw new IllegalArgumentException("actual bounded Flow source is required");
        var policy=new FileParseResourcePolicy(false,java.util.Set.of(),"budget-flow:"+context.flowOrigin().run().runId(),concurrency,concurrency,100000,java.time.Duration.ofMinutes(1),java.time.Duration.ofSeconds(30),generation);
        return tryAcquire(context.withCallIdentity("flow-budget:"+io.saasforge.common.crypto.Sha256Digests.framed(context.callIdentity())),policy,deadline);
    }
    default FileParseResourcePermit tryAcquire(FileParseResourceContext context, FileParseResourcePolicy resolvedResource, Instant deadline) {
        return resolvedResource.global() ? tryAcquireGlobal(context, resolvedResource, deadline) : tryAcquireApp(context, resolvedResource, deadline);
    }
    FileParseResourcePermit tryAcquireApp(FileParseResourceContext context, FileParseResourcePolicy resolvedResource, Instant deadline);
    FileParseResourcePermit tryAcquireGlobal(FileParseResourceContext context, FileParseResourcePolicy resolvedResource, Instant deadline);
    /** Only a confirmed completed call may release early; timeout/unknown retains occupancy to deadline plus grace. */
    boolean release(FileParseResourcePermit permit, boolean completed);

    /** Commit the formal OCR owner's completed retryable failure against its exact lease and Job attempt. */
    boolean confirmOcrRetryableFailure(FileParseResourcePermit permit, int jobAttempt);

    /** Persist uncertainty before a formal OCR dispatch; quota expiry cannot authorize redispatch. */
    void markOcrDispatched(FileParseResourcePermit permit);

    /** Registered native adapters bind their real reference before I/O; ordinary boolean release cannot clear it. */
    void markNativeDispatched(FileParseResourcePermit permit,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference reference);
    /** Only authoritative known native outcomes clear uncertainty, including after quota expiry, without changing its deadline. */
    boolean confirmNativeOutcome(FileParseResourcePermit permit,io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome outcome);

    /** Owned ledger inspection can confirm the original native pointer after process/permit loss. */
    int confirmOwnedNativeOutcome(Long tenantId,Long appId,io.saasforge.fileparsing.application.scheduling.FileParseResourceContext.OwnerType ownerType,
            Long ownerId,io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan plan,
            io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome outcome);

    /** Includes unresolved calls whose quota lease already expired. */
    boolean hasUnknownCalls(Long tenantId, Long sourceAppId, Long requestId);
}
