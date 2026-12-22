package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.port.FileParseDebugRequesterResolver;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.util.List;
import java.util.Objects;

/** Current source and target Handler authorization is independent of debug capability permission. */
public final class FileParseDebugAuthorization {
    private final FileParseDebugRequesterResolver requesters;
    private final FileParseRequestRepository requests;
    private final java.util.function.Supplier<FileParseBusinessHandlerRegistry> handlers;
    private final java.util.function.Supplier<FileParseDebugTargetService> targets;
    public FileParseDebugAuthorization(FileParseDebugRequesterResolver requesters, FileParseRequestRepository requests,
            FileParseBusinessHandlerRegistry handlers) {
        this(requesters, requests, () -> handlers);
    }
    public FileParseDebugAuthorization(FileParseDebugRequesterResolver requesters, FileParseRequestRepository requests,
            java.util.function.Supplier<FileParseBusinessHandlerRegistry> handlers) {
        this(requesters, requests, handlers, () -> { throw new IllegalStateException("debug target verification unavailable"); });
    }
    public FileParseDebugAuthorization(FileParseDebugRequesterResolver requesters, FileParseRequestRepository requests,
            java.util.function.Supplier<FileParseBusinessHandlerRegistry> handlers, java.util.function.Supplier<FileParseDebugTargetService> targets) {
        this.targets = Objects.requireNonNull(targets);
        this.requesters = Objects.requireNonNull(requesters); this.requests = Objects.requireNonNull(requests);
        this.handlers = Objects.requireNonNull(handlers);
    }
    public SecurityContext forExecution(Scope scope, Long requester, String executionReference, Long sourceRequestId,
            List<String> targetHandlerCodes) {
        var current = Objects.requireNonNull(requesters.resolve(scope, requester), "debug requester unavailable");
        requireIdentity(current, scope, requester);
        requireAccess(scope, sourceRequestId, targetHandlerCodes, FileParseBusinessContext.forExecution(
                scope.sourceAppId(), scope.tenantId(), requester, current.traceId(), executionReference));
        return current;
    }
    public void forHttp(SecurityContext current, Long sourceRequestId, List<String> targetHandlerCodes) {
        var scope = new Scope(current.tenantId(), current.appId());
        requireIdentity(current, scope, current.actor().actorId());
        if (current.authMethod() != AuthenticationMethod.BEARER || current.sessionId() == null)
            throw new SecurityException("debug HTTP access requires a real Bearer session");
        requireAccess(scope, sourceRequestId, targetHandlerCodes, new FileParseBusinessContext(current.appId(), current.tenantId(),
                current.actor().actorId(), current.sessionId().toString(), current.traceId()));
    }
    public SecurityContext forExecutionTargets(Scope scope, Long requester, String executionReference, Long sourceRequestId,
            List<FileParseDebugTarget> frozenTargets) {
        var context = forExecution(scope, requester, executionReference, sourceRequestId,
                frozenTargets.stream().map(FileParseDebugTarget::businessHandlerCode).toList());
        frozenTargets.forEach(target -> targets.get().revalidate(context, target));
        return context;
    }
    /** Also valid after run completion: output reads do not require a live worker lease. */
    public void forHttpTargets(SecurityContext current, Long sourceRequestId, List<FileParseDebugTarget> frozenTargets) {
        forHttp(current, sourceRequestId, frozenTargets.stream().map(FileParseDebugTarget::businessHandlerCode).toList());
        frozenTargets.forEach(target -> targets.get().revalidate(current, target));
    }
    /** Current business authority for immutable evidence; does not admit an implementation for execution. */
    public void forHttpHistoricalTargets(SecurityContext current, Long sourceRequestId, List<FileParseDebugTarget> frozenTargets) {
        forHttp(current, sourceRequestId, frozenTargets.stream().map(FileParseDebugTarget::businessHandlerCode).toList());
        frozenTargets.forEach(target -> targets.get().revalidateHistorical(current, target));
    }
    /** Source closure is independent of the two executable Compare targets. Every Profile is revalidated. */
    public void forHttpSourceProfiles(SecurityContext current, Long sourceRequestId, List<FileParseDebugTarget> profiles) {
        authorizeHttpSourceProfiles(current, sourceRequestId, profiles);
        profiles.forEach(profile -> targets.get().revalidate(current, profile));
    }
    public void forHttpHistoricalSourceProfiles(SecurityContext current, Long sourceRequestId, List<FileParseDebugTarget> profiles) {
        authorizeHttpSourceProfiles(current, sourceRequestId, profiles);
        profiles.forEach(profile -> targets.get().revalidateHistorical(current, profile));
    }
    private void authorizeHttpSourceProfiles(SecurityContext current, Long sourceRequestId, List<FileParseDebugTarget> profiles) {
        if (profiles == null || profiles.isEmpty() || profiles.size() > 20_000)
            throw new IllegalArgumentException("bounded source Profile closure required");
        var scope = new Scope(current.tenantId(), current.appId());
        requireIdentity(current, scope, current.actor().actorId());
        if (current.authMethod() != AuthenticationMethod.BEARER || current.sessionId() == null)
            throw new SecurityException("debug HTTP access requires a real Bearer session");
        requireHandlers(scope, sourceRequestId, profiles.stream().map(FileParseDebugTarget::businessHandlerCode).toList(),
                new FileParseBusinessContext(current.appId(), current.tenantId(),current.actor().actorId(),current.sessionId().toString(),current.traceId()));
    }
    private void requireAccess(Scope scope, Long requestId, List<String> targets, FileParseBusinessContext context) {
        if (targets == null || targets.isEmpty() || targets.size() > 2) throw new IllegalArgumentException("exact candidate/baseline handlers required");
        requireHandlers(scope, requestId, targets, context);
    }
    private void requireHandlers(Scope scope, Long requestId, List<String> targets, FileParseBusinessContext context) {
        var request = requests.findSnapshotById(scope.tenantId(), scope.sourceAppId(), requestId).orElseThrow();
        if (!scope.tenantId().equals(request.tenantId()) || !scope.sourceAppId().equals(request.sourceAppId())
                || !requestId.equals(request.requestId())) throw new SecurityException("debug source scope mismatch");
        var reference = new FileParseBusinessReference(request.bizType(), request.bizId());
        handlers.get().require(request.businessHandlerCode()).requireAccess(context, reference, FileParseBusinessAction.READ_SENSITIVE);
        for (String target : targets.stream().distinct().toList())
            handlers.get().require(target).requireAccess(context, reference, FileParseBusinessAction.READ_SENSITIVE);
    }
    private static void requireIdentity(SecurityContext context, Scope scope, Long requester) {
        if (!scope.tenantId().equals(context.tenantId()) || !scope.sourceAppId().equals(context.appId())
                || context.actor().actorType() != PrincipalType.SYS_USER || !requester.equals(context.actor().actorId()))
            throw new SecurityException("current debug requester scope mismatch");
    }
}
