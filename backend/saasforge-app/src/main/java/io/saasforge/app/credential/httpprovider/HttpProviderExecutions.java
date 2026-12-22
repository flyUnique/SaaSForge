package io.saasforge.app.credential.httpprovider;

import io.saasforge.agent.adapter.agentscope.model.AgentScopeModelObservation;
import io.saasforge.agent.core.run.AgentRunJobConstants;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.saasforge.ai.adapter.asynctask.AiAsyncJobHandler;
import io.saasforge.ai.adapter.provider.managedfunction.ManagedFunctionLocalModelCall;
import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.managedfunction.port.ManagedFunctionRouteRepository;
import io.saasforge.ai.application.AiHttpProviderAttempt;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.application.AiModelCatalogApplicationService;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.common.http.ProviderHttpCredentials.Request;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ErrorType;
import io.saasforge.file.application.FileContentTypeSupport;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.scheduling.FileParseHttpProviderAttempt;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrRecoveryAttempt;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiSource;
import io.saasforge.fileparsing.port.FormalFileParseAiAuthority;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.ocr.application.OcrRecognitionJobPayload;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

@Component
final class HttpProviderExecutions {
    record Identity(String kind, Long id, int attempt, Long jobId, String reference) { }
    record Locked(Identity identity, Instant deadline) { }
    record NativeOcrLocked(Identity identity, Instant deadline, String ownerKind, Long ownerId, String effectKey) { }

    private final JdbcTemplate jdbc;
    private final NativeOcrFileParseOwners nativeOcrFileParseOwners;
    private final ObjectProvider<AiProperties> aiProperties;
    private final ObjectProvider<ManagedFunctionRouteRepository> functionRoutes;
    private final AsyncJobRepository jobs;
    private final AppContextResolver apps;
    private final IamTenantService tenants;
    private final CurrentCredentialUser users;
    private final Clock clock;
    private final ObjectProvider<AiModelProfileRegistry> profiles;
    private final ObjectProvider<AiInvocationRepository> aiInvocations;
    private final ObjectProvider<AiInvocationLifecycleService> aiLifecycle;
    private final ObjectProvider<AgentRunRepository> agentRuns;
    private final ObjectProvider<AgentSessionLeaseRepository> agentLeases;
    private final ObjectProvider<AgentCurrentSecurityContextResolver> agentUsers;
    private final ObjectProvider<AgentReleaseRepository> agentReleases;
    private final ObjectProvider<FormalFileParseAiAuthority> formalAiAuthority;

    HttpProviderExecutions(JdbcTemplate jdbc, NativeOcrFileParseOwners nativeOcrFileParseOwners, AsyncJobRepository jobs, AppContextResolver apps, IamTenantService tenants,
            CurrentCredentialUser users, Clock clock, ObjectProvider<AiModelProfileRegistry> profiles,
            ObjectProvider<AiInvocationRepository> aiInvocations, ObjectProvider<AiInvocationLifecycleService> aiLifecycle,
            ObjectProvider<AgentRunRepository> agentRuns, ObjectProvider<AgentSessionLeaseRepository> agentLeases,
            ObjectProvider<AgentCurrentSecurityContextResolver> agentUsers, ObjectProvider<AgentReleaseRepository> agentReleases,
            ObjectProvider<AiProperties> aiProperties, ObjectProvider<ManagedFunctionRouteRepository> functionRoutes,
            ObjectProvider<FormalFileParseAiAuthority> formalAiAuthority) {
        this.jdbc = jdbc;
        this.nativeOcrFileParseOwners = nativeOcrFileParseOwners;
        this.aiProperties = aiProperties;
        this.functionRoutes = functionRoutes;
        this.jobs = jobs;
        this.apps = apps;
        this.tenants = tenants;
        this.users = users;
        this.clock = clock;
        this.profiles = profiles;
        this.aiInvocations = aiInvocations;
        this.aiLifecycle = aiLifecycle;
        this.agentRuns = agentRuns;
        this.agentLeases = agentLeases;
        this.agentUsers = agentUsers;
        this.agentReleases = agentReleases;
        this.formalAiAuthority = formalAiAuthority;
    }

    SecurityContext context(Request request, Identity identity) {
        var attempt = ownerAttempt(request);
        if (attempt instanceof ManagedAiGatewayModelSource.Attempt sync) {
            return gatewaySyncUser(sync);
        }
        if (identity.jobId() == null && attempt instanceof AiHttpProviderAttempt ai) {
            return users.requireSession(ai.requester());
        }
        return systemContext(attempt, identity);
    }

    private SecurityContext systemContext(ProviderHttpCredentials.Attempt attempt, Identity identity) {
        return SecurityContext.systemExecution(tenants.requireActiveTenantContext(attempt.tenantId()),
                apps.requireAppContext(attempt.sourceAppId()), identity.reference(), identity.reference());
    }

    SecurityContext nativeSdkOcrContext(OcrNativeCredentials.Request request, Identity identity) {
        if (!identifyNativeSdkOcr(request).equals(identity)) throw denied();
        return systemContext(request.owner(), identity);
    }

    Identity identifyNativeSdkOcr(OcrNativeCredentials.Request request) {
        return switch (request.owner()) {
            case NativeOcrRecognitionService.Attempt ocr -> identity("OCR_RECOGNITION", ocr.fact().id(),
                    ocr.fact().call().origin().jobAttempt(), ocr.fact().call().origin().jobId());
            case OcrAsyncJobHandler.Attempt ocr -> identity("OCR_RECOGNITION", ocr.recognitionId(), ocr.job().attempts(), ocr.job().jobId());
            case FileParseHttpProviderAttempt file -> identity("FILE_PARSE_RESOURCE", file.permit().leaseId(),
                    file.jobAttempt(), file.permit().context().asyncJobId());
            default -> throw denied();
        };
    }

    NativeOcrLocked lockNativeSdkOcr(OcrNativeCredentials.Request request) {
        var identity = identifyNativeSdkOcr(request);
        var owner = request.owner();
        String provider = request.target().vendor().name().toLowerCase(Locale.ROOT);
        String type = request.recognitionType().name();
        var profile = request.profile();
        if (profile != null && (!profile.sourceAppId().equals(owner.sourceAppId()) || !profile.providerCode().equals(provider))) throw denied();
        String profileDigest = profile == null ? null : profile.digest();
        var current = switch (owner) {
            case NativeOcrRecognitionService.Attempt ocr -> {
                Instant deadline = lockNativeOcr(ocr, provider, type, profileDigest);
                yield new NativeOcrFileParseOwners.Current("OCR_RECOGNITION", ocr.fact().id(),
                        NativeOcrDispatchJournal.nativeFactEffect(ocr.fact().call().digest()), deadline);
            }
            case OcrAsyncJobHandler.Attempt ocr -> {
                var job = lockAsyncOcr(ocr, provider, type, profileDigest);
                lockNativeAsyncSource(ocr, job);
                yield new NativeOcrFileParseOwners.Current("OCR_RECOGNITION", ocr.recognitionId(),
                        NativeOcrDispatchJournal.asyncEffect(ocr.recognitionId()), ocr.deadline());
            }
            case FileParseHttpProviderAttempt file -> {
                var fileOwner = nativeOcrFileParseOwners.lock(file, provider, profileDigest, type, request.sourceUrlDigest());
                yield new NativeOcrFileParseOwners.Current(fileOwner.kind(), fileOwner.ownerId(), fileOwner.effectKey(),
                        earlier(fileOwner.deadline(), lockFileResource(file)));
            }
            default -> throw denied();
        };
        return lockNativeInstallation(owner, identity, current);
    }

    NativeOcrLocked lockNativeSdkOcrRecovery(OcrNativeCredentials.Recovery request) {
        var owner = request.owner();
        String provider = request.target().vendor().name().toLowerCase(Locale.ROOT);
        var profile = request.profile();
        if (profile != null && (!profile.sourceAppId().equals(owner.sourceAppId()) || !profile.providerCode().equals(provider))) throw denied();
        String profileDigest = profile == null ? null : profile.digest();
        String type = request.recognitionType().name();
        if (owner instanceof OcrAsyncJobHandler.Attempt ocr) {
            var job = lockAsyncOcr(ocr, provider, type, profileDigest);
            lockNativeAsyncSource(ocr, job);
            var identity = identity("OCR_RECOGNITION", ocr.recognitionId(), job.attempts(), job.jobId());
            var installed = lockInstallation(ocr, identity, ocr.deadline());
            return new NativeOcrLocked(installed.identity(), installed.deadline(), identity.kind(), identity.id(),
                    NativeOcrDispatchJournal.asyncEffect(identity.id()));
        }
        if (!(owner instanceof FileParseNativeOcrRecoveryAttempt file)) throw denied();
        var owned = nativeOcrFileParseOwners.lockRecovery(file, provider, profileDigest, type);
        var identity = switch (file) {
            case FileParseNativeOcrRecoveryAttempt.Formal formal -> identity(owned.kind(), owned.ownerId(),
                    formal.source().execution().attempt(), formal.source().execution().jobId());
            case FileParseNativeOcrRecoveryAttempt.Debug debug -> identity(owned.kind(), owned.ownerId(),
                    debug.execution().jobAttempt(), debug.execution().asyncJobId());
        };
        return lockNativeInstallation(owner, identity, owned);
    }

    private NativeOcrLocked lockNativeInstallation(ProviderHttpCredentials.Attempt owner, Identity identity,
            NativeOcrFileParseOwners.Current current) {
        // Formal OCR has already locked the installation before locking its source File.
        var installed = "FILE_PARSE_REQUEST".equals(current.kind())
                ? requireLiveInstallation(owner, identity, current.deadline())
                : lockInstallation(owner, identity, current.deadline());
        return new NativeOcrLocked(installed.identity(), installed.deadline(), current.kind(), current.ownerId(), current.effectKey());
    }

    Identity identify(Request request) {
        return switch (ownerAttempt(request)) {
            case ManagedAiGatewayModelSource.Attempt sync -> identity("AI_MODEL_SYNC", sync.id(), 1, null);
            case AiHttpProviderAttempt ai -> {
                Long jobId = ai.nativeFact() != null ? ai.nativeFact().call().origin().jobId()
                        : ai.owner() instanceof FileParseHttpProviderAttempt file ? file.permit().context().asyncJobId() : null;
                yield identity("AI_INVOCATION", ai.invocationId(), ai.attemptNo(), jobId);
            }
            case AiAsyncJobHandler.Attempt ai -> identity("AI_INVOCATION", ai.claim().invocationId(), ai.claim().attemptNo(), ai.job().jobId());
            case AgentScopeModelObservation.HttpAttempt agent -> identity("AI_INVOCATION", agent.claim().invocationId(),
                    agent.claim().attemptNo(), agent.invocation().run().asyncJobId());
            case NativeOcrRecognitionService.Attempt ocr -> identity("OCR_RECOGNITION", ocr.fact().id(), 1,
                    ocr.fact().call().origin().jobId());
            case OcrAsyncJobHandler.Attempt ocr -> identity("OCR_RECOGNITION", ocr.recognitionId(), ocr.job().attempts(), ocr.job().jobId());
            case FileParseHttpProviderAttempt file -> identity("FILE_PARSE_RESOURCE", file.permit().leaseId(),
                    file.jobAttempt(), file.permit().context().asyncJobId());
            case null, default -> throw denied();
        };
    }

    Locked lock(Request request) {
        var identity = identify(request);
        var proof = ownerAttempt(request);
        Instant deadline = switch (proof) {
            case ManagedAiGatewayModelSource.Attempt sync -> {
                requireOperation(request, ProviderHttpCredentials.Operation.AI_LIST_MODELS);
                if (!MetadataOwner.global().equals(request.route().owner())) throw denied();
                gatewaySyncUser(sync);
                yield sync.deadline();
            }
            case AiHttpProviderAttempt ai -> lockAi(request, ai);
            case AiAsyncJobHandler.Attempt ai -> lockAsyncAi(request, ai);
            case AgentScopeModelObservation.HttpAttempt agent -> lockAgent(request, agent);
            case NativeOcrRecognitionService.Attempt ocr -> lockNativeOcr(request, ocr);
            case OcrAsyncJobHandler.Attempt ocr -> lockAsyncOcr(request, ocr);
            case FileParseHttpProviderAttempt file -> {
                requireOperation(request, ProviderHttpCredentials.Operation.OCR_RECOGNIZE);
                yield lockFile(request, file);
            }
            default -> throw denied();
        };
        return lockInstallation(proof, identity, deadline);
    }

    private SecurityContext gatewaySyncUser(ManagedAiGatewayModelSource.Attempt sync) {
        var current = users.requireSession(sync.context());
        AiModelCatalogApplicationService.requireGatewaySyncAccess(current);
        return current;
    }

    private Locked lockInstallation(ProviderHttpCredentials.Attempt proof, Identity identity, Instant deadline) {
        lockInstallationRows(jdbc, proof.tenantId(), proof.sourceAppId());
        return requireLiveInstallation(proof, identity, deadline);
    }

    static void lockInstallationRows(JdbcTemplate jdbc, Long tenantId, Long sourceAppId) {
        // This is also the existing explicit cross-owner authority for deployment-wide routes.
        jdbc.query("""
                select t.id from sys_tenant t join sys_tenant_app g on g.tenant_id=t.id
                    join sys_app a on a.id=g.app_id
                where t.id=? and a.id=? and t.status='ACTIVE' and a.status='ACTIVE' and g.status='ACTIVE'
                for share of t,g,a
                """, (row, index) -> row.getLong(1), tenantId, sourceAppId).stream().findFirst()
                .orElseThrow(HttpProviderExecutions::denied);
    }

    private Locked requireLiveInstallation(ProviderHttpCredentials.Attempt proof, Identity identity, Instant deadline) {
        deadline = earlier(deadline, proof.deadline());
        if (!clock.instant().isBefore(deadline)) throw denied();
        return new Locked(identity, deadline);
    }

    private record PreviousDispatch(int attempt, String operation, Long jobId, boolean returned, boolean ocrRetryConfirmed) { }

    void requireRetryAuthority(Request request, Identity current) {
        var proof = request.attempt();
        Long regionRequest = null;
        String regionCall = null;
        if (proof instanceof FileParseHttpProviderAttempt file) {
            var context = file.permit().context();
            String identity = context.callIdentity();
            if (identity.startsWith("ocr-region:")) {
                // A retried stage gets a new receipt, but it is still the same OCR effect on this source artifact.
                regionRequest = context.ownerId();
                regionCall = "ocr-region:%" + identity.substring(identity.lastIndexOf(':'));
            }
        }
        var previous = jdbc.query("""
                select d.attempt_no,d.operation,d.job_id,
                    bool_and(d.returned_at is not null) over () as returned,
                    l.ocr_retry_attempt=d.attempt_no as ocr_retry_confirmed
                from http_provider_dispatch d left join file_parse_resource_lease l on d.owner_kind='FILE_PARSE_RESOURCE'
                    and l.id=d.owner_id and l.tenant_id=d.tenant_id and l.source_app_id=d.source_app_id and l.async_job_id=d.job_id
                where d.tenant_id=? and d.source_app_id=? and d.owner_kind=? and
                    (d.owner_id=? or (l.owner_type='REQUEST' and l.owner_id=? and l.call_identity like ?))
                order by d.attempt_no desc limit 1
                """, (row, index) -> new PreviousDispatch(row.getInt("attempt_no"), row.getString("operation"),
                    row.getObject("job_id", Long.class), row.getBoolean("returned"), row.getBoolean("ocr_retry_confirmed")),
                proof.tenantId(), proof.sourceAppId(), current.kind(), current.id(), regionRequest, regionCall).stream().findFirst();
        if (previous.isEmpty()) return;
        var dispatch = previous.orElseThrow();
        if (dispatch.attempt() >= current.attempt() || !dispatch.returned()
                || !dispatch.operation().equals(request.operation().name()) || !Objects.equals(dispatch.jobId(), current.jobId())) throw denied();
        switch (request.operation()) {
            case AI_GENERATE, MANAGED_FUNCTION_AI -> {
                if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from ai_invocation_attempt where invocation_id=? and source_app_id=? and tenant_id=?
                            and attempt_no=? and status='RETRYABLE_FAILED'
                            and (safe_error_code ~ '^AI_PROVIDER_(HTTP_(429|5[0-9]{2})|OUTPUT_(INVALID|TRUNCATED))$'
                                or safe_error_code in ('AI_PLANNER_OUTPUT_INVALID','AI_FINAL_OUTPUT_SCHEMA_INVALID')))
                        """, Boolean.class, current.id(), proof.sourceAppId(), proof.tenantId(), dispatch.attempt()))) throw denied();
            }
            case OCR_RECOGNIZE -> {
                if (current.attempt() != dispatch.attempt() + 1 || current.jobId() == null) throw denied();
                var job = lockJob(proof, current.jobId(), current.attempt(), proof instanceof OcrAsyncJobHandler.Attempt);
                String error = job.lastError();
                if (error == null || (proof instanceof OcrAsyncJobHandler.Attempt
                        ? !error.matches("CUSTOM_HTTP_(429|5[0-9]{2})")
                        : !(proof instanceof FileParseHttpProviderAttempt && dispatch.ocrRetryConfirmed()
                                && error.matches("file parse stage failed: [A-Z_]+: OCR_PROVIDER_UNAVAILABLE")))) throw denied();
            }
            default -> throw denied();
        }
    }

    private Instant lockAi(Request request, AiHttpProviderAttempt proof) {
        requireAiOperation(request, proof.streaming());
        requireCurrentModel(request, proof.nativeFact() != null);
        if (proof.nativeFact() != null) {
            if (request.attempt() instanceof ManagedFunctionLocalModelCall) throw denied();
            var fact = proof.nativeFact();
            var call = fact.call();
            var target = call.target().profile();
            if (!target.code().equals(request.profile()) || !target.providerCode().equals(request.route().code())
                    || !target.modelName().equals(request.target())) throw denied();
            Instant jobDeadline = lockNativeFileJob(proof, call.origin().jobId(), call.origin().jobAttempt(),
                    "AI_INVOCATION", fact.id(), call.target().bindingDigest());
            required("""
                    select clock_timestamp() from ai_invocation where id=? and tenant_id=? and source_app_id=?
                      and native_state='DISPATCHED' and native_call_digest=? and native_producer_token=?
                      and provider_code=? and model_name=? and native_call_snapshot#>>'{origin,jobId}'=?
                      and native_call_snapshot#>>'{origin,jobAttempt}'=? for update
                    """, proof.invocationId(), proof.tenantId(), proof.sourceAppId(), call.digest(), fact.producerToken(),
                    request.route().code(), request.target(), call.origin().jobId().toString(), Integer.toString(call.origin().jobAttempt()));
            return jobDeadline;
        }
        Instant ownerDeadline = proof.deadline();
        if (proof.owner() instanceof FileParseHttpProviderAttempt file) {
            var source = file.formalAiSource();
            if (source != null) {
                var origin = source.execution();
                var owner = file.permit().context();
                if (owner.ownerType() != FileParseResourceContext.OwnerType.REQUEST || !origin.tenantId().equals(file.tenantId())
                        || !origin.sourceAppId().equals(file.sourceAppId()) || !origin.requestId().equals(owner.ownerId())
                        || !origin.jobId().equals(owner.asyncJobId()) || origin.attempt() != file.jobAttempt()
                        || !source.invocationKey().equals(owner.callIdentity())) throw denied();
                var authority = formalAiAuthority.getIfAvailable();
                if (authority == null) throw denied();
                ownerDeadline = earlier(ownerDeadline, authority.requireCurrent(source));
            }
            ownerDeadline = earlier(ownerDeadline, lockFile(request, file));
        } else {
            users.requireSession(proof.requester());
        }
        var deadline = lockAiInvocation(request, proof.invocationId(), proof.attemptNo(), null, ownerDeadline);
        requireLocalFunctionTarget(request);
        return deadline;
    }

    private Instant lockAsyncAi(Request request, AiAsyncJobHandler.Attempt proof) {
        requireAiOperation(request, false);
        requireCurrentModel(request, false);
        var job = lockJob(proof, proof.job().jobId(), proof.job().attempts(), true);
        var claim = proof.claim();
        if (!AiAsyncJobHandler.JOB_TYPE.equals(job.jobType()) || !"ai_invocation".equals(job.bizType())
                || !claim.invocationId().toString().equals(job.bizId())
                || !job.bizId().equals(job.payload().get("invocationId")) || !job.payload().equals(proof.job().payload())
                || !Objects.equals(job.startedAt(), proof.job().startedAt())) throw denied();
        Instant deadline = job.timeoutAt() == null ? proof.deadline() : earlier(proof.deadline(), job.timeoutAt());
        var invocationDeadline = lockAiInvocation(request, claim.invocationId(), claim.attemptNo(), job.jobId(), deadline);
        requireLocalFunctionTarget(request);
        return invocationDeadline;
    }

    private Instant lockAiInvocation(Request request, Long invocationId, int attempt, Long jobId, Instant ownerDeadline) {
        var proof = request.attempt();
        Instant invocationDeadline = required("""
                select i.lease_expires_at from ai_invocation i join ai_invocation_attempt a
                    on a.invocation_id=i.id and a.tenant_id=i.tenant_id and a.source_app_id=i.source_app_id
                    and a.attempt_no=i.attempt_count
                where i.id=? and i.tenant_id=? and i.source_app_id=? and i.attempt_count=? and i.status='RUNNING'
                    and a.status='RUNNING' and i.native_state is null and i.provider_code=? and i.model_name=?
                    and i.async_job_id is not distinct from cast(? as bigint)
                for update of i,a
                """, invocationId, proof.tenantId(), proof.sourceAppId(), attempt, request.route().code(),
                request.target(), jobId);
        var invocation = acceptedAiInvocation(proof, invocationId);
        var accepted = aiLifecycle.getObject().revealRequest(invocation);
        if (!request.profile().equals(accepted.path("modelProfileCode").asText())) throw denied();
        boolean formalKey = invocation.idempotencyKey() != null && invocation.idempotencyKey().startsWith(FormalFileParseAiSource.INVOCATION_PREFIX);
        if (ownerAttempt(request) instanceof AiHttpProviderAttempt ai && ai.owner() instanceof FileParseHttpProviderAttempt file) {
            var owner = file.permit().context();
            String type = switch (owner.ownerType()) {
                case REQUEST -> "FILE_PARSE_REQUEST";
                case DEBUG_RUN -> "FILE_PARSE_DEBUG_RUN";
                default -> throw denied();
            };
            if (!type.equals(invocation.bizType()) || !owner.ownerId().toString().equals(invocation.bizId())) throw denied();
            var formal = file.formalAiSource();
            if (formal != null && (attempt != 1 || !formal.invocationKey().equals(invocation.idempotencyKey())
                    || !formal.acceptedSnapshot().equals(accepted.path("ownerSnapshot")))) throw denied();
            if (formal == null && formalKey) throw denied();
        } else if (formalKey) throw denied();
        return earlier(ownerDeadline, invocationDeadline);
    }

    private Instant lockAgent(Request request, AgentScopeModelObservation.HttpAttempt proof) {
        requireOperation(request, ProviderHttpCredentials.Operation.AGENT_MODEL);
        requireCurrentModel(request, true);
        var invocation = proof.invocation();
        return agentLeases.getObject().withActiveLeaseDeadline(invocation.lease(), leaseDeadline -> {
            var run = agentRuns.getObject().findByIdForUpdate(invocation.run().scope(), invocation.run().id())
                    .orElseThrow(HttpProviderExecutions::denied);
            if (run.status() != AgentRunStatus.RUNNING || !run.asyncJobId().equals(invocation.lease().asyncJobId())
                    || !run.agentReleaseId().equals(invocation.lease().key().agentReleaseId())
                    || !run.threadId().equals(invocation.lease().key().threadId())) throw denied();
            var job = lockJob(proof, run.asyncJobId(), invocation.deliveryAttempt());
            if (!AgentRunJobConstants.JOB_TYPE.equals(job.jobType()) || !AgentRunJobConstants.BIZ_TYPE.equals(job.bizType())
                    || !run.id().toString().equals(job.bizId())) throw denied();
            invocation.requireCurrentIdentity(agentUsers.getObject().resolve(run.identitySnapshot()));
            var release = agentReleases.getObject().findVisibleById(
                    AgentMetadataLookup.forOwner(MetadataOwner.tenant(proof.sourceAppId(), proof.tenantId())), run.agentReleaseId())
                    .orElseThrow(HttpProviderExecutions::denied);
            if (!request.profile().equals(release.content().modelProfileCode())) throw denied();
            Instant attemptDeadline = required("""
                    select i.lease_expires_at from ai_invocation i join ai_invocation_attempt a
                        on a.invocation_id=i.id and a.source_app_id=i.source_app_id and a.tenant_id=i.tenant_id and a.attempt_no=i.attempt_count
                    join agent_run_step s on s.run_id::text=i.biz_id and s.tenant_id=i.tenant_id and s.source_app_id=i.source_app_id
                    where i.id=? and i.tenant_id=? and i.source_app_id=? and i.attempt_count=? and a.status='RUNNING'
                      and i.status='RUNNING' and i.biz_type='AGENT_RUN' and i.biz_id=? and i.provider_code=? and i.model_name=?
                      and s.id=? and s.status='RUNNING' and s.step_type='MODEL' and s.idempotency_key=i.idempotency_key
                    for update of i,a,s
                    """, proof.claim().invocationId(), proof.tenantId(), proof.sourceAppId(), proof.claim().attemptNo(), run.id().toString(),
                    request.route().code(), request.target(), proof.observationId());
            requireSettledAgentDispatches(proof, run.id());
            var accepted = acceptedAiRequest(proof, proof.claim().invocationId());
            if (!"agentscope".equals(accepted.path("engine").asText())
                    || !proof.observationId().toString().equals(accepted.path("observationId").asText())
                    || invocation.lease().fence() != accepted.path("leaseFence").asLong(-1)) throw denied();
            return earlier(earlier(leaseDeadline, run.deadlineAt()), earlier(job.timeoutAt(), attemptDeadline));
        });
    }

    private void requireSettledAgentDispatches(AgentScopeModelObservation.HttpAttempt proof, Long runId) {
        // A recovered engine can allocate a new observation ID. The live run still owns its earlier effects.
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(
                    select 1 from ai_invocation i join http_provider_dispatch d on d.owner_id=i.id
                        and d.tenant_id=i.tenant_id and d.source_app_id=i.source_app_id
                        and d.owner_kind='AI_INVOCATION' and d.operation='AGENT_MODEL'
                    where i.tenant_id=? and i.source_app_id=? and i.invocation_type='AGENT_MODEL_TURN'
                        and i.biz_type='AGENT_RUN' and i.biz_id=? and i.idempotency_key is not null and i.id<>?
                        and (d.returned_at is null or i.status not in ('SUCCEEDED','FAILED') or not exists(
                            select 1 from agent_run_step s where s.run_id=? and s.tenant_id=i.tenant_id and s.source_app_id=i.source_app_id
                                and s.step_type='MODEL' and s.status in ('SUCCEEDED','FAILED') and s.idempotency_key=i.idempotency_key
                                and i.result_summary_payload->>'observationId'=s.id::text)))
                """, Boolean.class, proof.tenantId(), proof.sourceAppId(), runId.toString(), proof.claim().invocationId(), runId))) {
            throw denied();
        }
    }

    private Instant lockNativeOcr(Request request, NativeOcrRecognitionService.Attempt proof) {
        requireOperation(request, ProviderHttpCredentials.Operation.OCR_RECOGNIZE);
        return lockNativeOcr(proof, request.route().code(), request.target(), request.profile());
    }

    private Instant lockNativeOcr(NativeOcrRecognitionService.Attempt proof, String provider, String type, String profileDigest) {
        var fact = proof.fact();
        var call = fact.call();
        var target = call.target();
        if (!target.recognitionType().name().equals(type) || !target.executionProfile().digest().equals(profileDigest)
                || !target.executionProfile().providerCode().equals(provider)) throw denied();
        Instant jobDeadline = lockNativeFileJob(proof, call.origin().jobId(), call.origin().jobAttempt(),
                "OCR_RECOGNITION", fact.id(), target.bindingDigest());
        required("""
                select clock_timestamp() from ocr_recognition where id=? and tenant_id=? and source_app_id=?
                  and native_state='DISPATCHED' and native_call_digest=? and native_producer_token=?
                  and provider_code=? and recognition_type=? and native_call_snapshot#>>'{origin,jobId}'=?
                  and native_call_snapshot#>>'{origin,jobAttempt}'=? for update
                """, fact.id(), proof.tenantId(), proof.sourceAppId(), call.digest(), fact.producerToken(), provider,
                type, call.origin().jobId().toString(), Integer.toString(call.origin().jobAttempt()));
        return jobDeadline;
    }

    private Instant lockAsyncOcr(Request request, OcrAsyncJobHandler.Attempt proof) {
        requireOperation(request, ProviderHttpCredentials.Operation.OCR_RECOGNIZE);
        lockAsyncOcr(proof, request.route().code(), request.target(), request.profile());
        return proof.deadline();
    }

    private AsyncJob lockAsyncOcr(OcrAsyncJobHandler.Attempt proof, String provider, String type, String profileDigest) {
        var job = lockJob(proof, proof.job().jobId(), proof.job().attempts(), true);
        if (!OcrAsyncJobHandler.JOB_TYPE.equals(job.jobType()) || !"ocr_recognition".equals(job.bizType())
                || !proof.recognitionId().toString().equals(job.bizId()) || !job.payload().equals(proof.job().payload())
                || !Objects.equals(job.startedAt(), proof.job().startedAt())) throw denied();
        required("""
                select clock_timestamp() from ocr_recognition where id=? and tenant_id=? and source_app_id=?
                  and async_job_id=? and completed_at is null and native_state is null
                  and provider_code=? and recognition_type=? and execution_profile_payload->>'digest' is not distinct from cast(? as text)
                for update
                """, proof.recognitionId(), proof.tenantId(), proof.sourceAppId(), job.jobId(), provider, type, profileDigest);
        return job;
    }

    private void lockNativeAsyncSource(OcrAsyncJobHandler.Attempt proof, AsyncJob job) {
        var source = OcrRecognitionJobPayload.from(job.payload());
        if (source.urlSource()) {
            required("""
                    select clock_timestamp() from ocr_recognition where id=? and tenant_id=? and source_app_id=?
                        and async_job_id=? and source_type='URL' and source_digest=? for update
                    """, proof.recognitionId(), proof.tenantId(), proof.sourceAppId(), job.jobId(), source.sourceDigest());
            return;
        }
        var binding = source.sourceBinding();
        String contentType = jdbc.query("""
                select f.content_type from ocr_recognition o join file_asset f on f.tenant_id=o.tenant_id and f.file_code=o.file_code
                    join file_binding b on b.file_id=f.id and b.tenant_id=f.tenant_id and b.source_app_id=o.source_app_id
                where o.id=? and o.tenant_id=? and o.source_app_id=? and o.async_job_id=? and o.source_type='FILE' and o.file_code=?
                    and f.status='AVAILABLE'
                    and b.id=? and b.biz_type=? and b.biz_id=? and b.biz_role=? and b.unbound_at is null
                for share of f,b
                """, (row, index) -> row.getString(1), proof.recognitionId(), proof.tenantId(), proof.sourceAppId(), job.jobId(),
                source.fileCode(), source.sourceBindingId(), binding.bizType(), binding.bizId(), binding.bizRole())
                .stream().findFirst().orElseThrow(HttpProviderExecutions::denied);
        if (!FileContentTypeSupport.acceptsProcessingDeclaration(contentType, OcrRecognitionJobPayload.ALLOWED_CONTENT_TYPES)) throw denied();
    }

    private Instant lockFile(Request request, FileParseHttpProviderAttempt proof) {
        if (!request.attempt().tenantId().equals(proof.tenantId()) || !request.attempt().sourceAppId().equals(proof.sourceAppId())) throw denied();
        String kind = request.operation() == ProviderHttpCredentials.Operation.OCR_RECOGNIZE ? "ocr" : "ai";
        return lockFile(proof, request.route().code(), request.profile(), request.target(), kind);
    }

    private Instant lockFile(FileParseHttpProviderAttempt proof, String provider, String profile, String target, String kind) {
        var permit = proof.permit();
        var owner = permit.context();
        if (!provider.equals(proof.provider()) || !Objects.equals(profile, proof.profile()) || !target.equals(proof.target())
                || !kind.equals(proof.kind())) throw denied();
        // Formal AI shares this request and Job with managed File storage, which locks the request first.
        boolean lockRequestFirst = owner.ownerType() == FileParseResourceContext.OwnerType.REQUEST && "ai".equals(kind);
        if (lockRequestFirst) lockFileRequest(proof, owner);
        var job = lockJob(proof, owner.asyncJobId(), proof.jobAttempt());
        Instant deadline = earlier(job.timeoutAt(), proof.deadline());
        switch (owner.ownerType()) {
            case REQUEST -> {
                if (!FileParseRequestSubmissionService.JOB_TYPE.equals(job.jobType())
                        || !owner.ownerId().toString().equals(job.payload().get("requestId"))) throw denied();
                if (!lockRequestFirst) lockFileRequest(proof, owner);
            }
            case DEBUG_RUN -> {
                var debug = owner.debugExecution();
                if (debug == null || !"file-parsing.debug".equals(job.jobType())
                        || !"FILE_PARSE_DEBUG_RUN".equals(job.bizType()) || !owner.ownerId().toString().equals(job.bizId())) throw denied();
                deadline = earlier(deadline, required("""
                        select least(r.deadline,c.lease_until) from file_parse_debug_run r join file_parse_debug_run_case c
                            on c.run_id=r.id and c.tenant_id=r.tenant_id and c.source_app_id=r.source_app_id
                        where r.id=? and r.tenant_id=? and r.source_app_id=? and r.async_job_id=? and r.mode='PARSE_COMPARE'
                          and r.state='RUNNING' and r.generation=? and c.id=? and c.attempt=? and c.lease_token=? and c.state='RUNNING'
                        for update of r,c
                        """, owner.ownerId(), proof.tenantId(), proof.sourceAppId(), job.jobId(), debug.generation(),
                        debug.runCaseId(), debug.attempt(), debug.leaseToken()));
                if (kind.equals("ocr")) {
                    var intent = proof.ocrIntent();
                    if (intent == null || !owner.callIdentity().endsWith(":" + intent.logicalKey())) throw denied();
                    required("""
                            select clock_timestamp() from file_parse_debug_ocr_call where id=? and tenant_id=? and source_app_id=?
                              and run_id=? and run_case_id=? and async_job_id=? and generation=? and case_attempt=?
                              and native_job_attempt=? and logical_key=? and state='UNKNOWN' for update
                            """, intent.id(), proof.tenantId(), proof.sourceAppId(), owner.ownerId(), debug.runCaseId(), job.jobId(),
                            debug.generation(), debug.attempt(), job.attempts(), intent.logicalKey());
                }
            }
            default -> throw denied();
        }
        return earlier(deadline, lockFileResource(proof));
    }

    private void lockFileRequest(FileParseHttpProviderAttempt proof, FileParseResourceContext owner) {
        required("""
                select clock_timestamp() from file_parse_request where id=? and tenant_id=? and source_app_id=?
                    and async_job_id=? and status='PROCESSING' for update
                """, owner.ownerId(), proof.tenantId(), proof.sourceAppId(), owner.asyncJobId());
    }

    private Instant lockFileResource(FileParseHttpProviderAttempt proof) {
        var permit = proof.permit();
        var owner = permit.context();
        return required("""
                select deadline from file_parse_resource_lease where id=? and pool_id=? and tenant_id=? and source_app_id=?
                    and owner_type=? and owner_id=? and async_job_id=? and call_identity=? and lease_token=?
                    and state='ACTIVE' and lease_until>clock_timestamp() for update
                """, permit.leaseId(), permit.poolId(), proof.tenantId(), proof.sourceAppId(), owner.ownerType().name(), owner.ownerId(),
                owner.asyncJobId(), owner.callIdentity(), permit.token());
    }

    private Instant lockNativeFileJob(ProviderHttpCredentials.Attempt proof, Long jobId, int attempt,
            String kind, Long nativeId, String bindingDigest) {
        var job = lockJob(proof, jobId, attempt);
        Instant ownerDeadline = switch (job.jobType()) {
            case "file-parsing.flow-node" -> earlier(job.timeoutAt(), required("""
                    select least(a.deadline,a.lease_until,r.deadline) from file_parse_flow_attempt a
                        join file_parse_flow_node n on n.id=a.node_id and n.tenant_id=a.tenant_id and n.source_app_id=a.source_app_id
                        join file_parse_flow_run r on r.id=a.flow_run_id and r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id
                        join async_job parent on parent.job_id=r.parent_job_id and parent.tenant_id=r.tenant_id and parent.source_app_id=r.source_app_id
                    where a.job_id=? and a.job_attempt=? and a.tenant_id=? and a.source_app_id=? and a.outcome='RUNNING'
                        and n.state='RUNNING' and n.current_job_id=a.job_id and n.current_attempt=a.attempt_no
                        and r.state in ('RUNNING','WAITING') and r.generation=a.flow_generation and r.purpose<>'RULE_REPLAY'
                        and r.owner_generation=a.owner_generation and r.execution_window_no=a.execution_window_no
                        and parent.status in ('RUNNING','PENDING','WAITING_RETRY') and parent.cancellation_requested_at is null
                        and parent.timeout_at=r.deadline
                    for update of a,n,r for share of parent
                    """, jobId, attempt, proof.tenantId(), proof.sourceAppId()));
            case "file-parsing.tool-debug" -> earlier(job.timeoutAt(), required("""
                    select deadline from file_parse_tool_debug_run where async_job_id=? and job_attempt=? and tenant_id=?
                        and source_app_id=? and state='RUNNING' for update
                    """, jobId, attempt, proof.tenantId(), proof.sourceAppId()));
            default -> throw denied();
        };
        Instant resourceDeadline = required("""
                select deadline from file_parse_resource_lease where tenant_id=? and source_app_id=? and async_job_id=?
                    and native_ref_kind=? and native_ref_id=? and native_target_binding_digest=?
                    and outcome_unknown and state='ACTIVE' and lease_until>clock_timestamp() for update
                """, proof.tenantId(), proof.sourceAppId(), jobId, kind, nativeId, bindingDigest);
        return earlier(ownerDeadline, resourceDeadline);
    }

    private AsyncJob lockJob(ProviderHttpCredentials.Attempt proof, Long id, int attempt) {
        return lockJob(proof, id, attempt, false);
    }

    private AsyncJob lockJob(ProviderHttpCredentials.Attempt proof, Long id, int attempt, boolean allowNoDeadline) {
        if (attempt < 1 || id == null) throw denied();
        var job = jobs.lockById(ExecutionScope.APP, proof.tenantId(), proof.sourceAppId(), id).orElseThrow(HttpProviderExecutions::denied);
        if (job.status() != AsyncJobStatus.RUNNING || job.attempts() != attempt || job.cancellationRequestedAt() != null
                || job.startedAt() == null
                || (job.timeoutAt() == null ? !allowNoDeadline : !clock.instant().isBefore(job.timeoutAt()))) throw denied();
        return job;
    }

    private tools.jackson.databind.JsonNode acceptedAiRequest(ProviderHttpCredentials.Attempt proof, Long id) {
        return aiLifecycle.getObject().revealRequest(acceptedAiInvocation(proof, id));
    }

    private io.saasforge.ai.core.AiInvocation acceptedAiInvocation(ProviderHttpCredentials.Attempt proof, Long id) {
        return aiInvocations.getObject().findById(proof.sourceAppId(), proof.tenantId(), id)
                .orElseThrow(HttpProviderExecutions::denied);
    }

    private void requireCurrentModel(Request request, boolean exactCurrentModel) {
        try {
            jdbc.query("""
                    select id from ai_model_profile where metadata_scope='APP' and app_id=? and code=? for share
                    """, rows -> { }, request.attempt().sourceAppId(), request.profile());
            var profile = profiles.getObject().resolve(request.attempt().sourceAppId(), request.profile());
            if (!request.route().code().equals(profile.providerCode()) || exactCurrentModel && !request.target().equals(profile.modelName())) throw denied();
        } catch (IllegalArgumentException rejected) {
            throw denied();
        }
    }

    private static ProviderHttpCredentials.Attempt ownerAttempt(Request request) {
        if (request.attempt() instanceof ManagedFunctionLocalModelCall local) {
            requireOperation(request, ProviderHttpCredentials.Operation.MANAGED_FUNCTION_AI);
            if (!(local.attempt() instanceof AiHttpProviderAttempt) && !(local.attempt() instanceof AiAsyncJobHandler.Attempt)) {
                throw denied();
            }
            return local.attempt();
        }
        if (request.operation() == ProviderHttpCredentials.Operation.MANAGED_FUNCTION_AI) throw denied();
        return request.attempt();
    }

    private static void requireAiOperation(Request request, boolean streaming) {
        if (request.attempt() instanceof ManagedFunctionLocalModelCall) {
            if (streaming) throw denied();
            requireOperation(request, ProviderHttpCredentials.Operation.MANAGED_FUNCTION_AI);
        } else {
            requireOperation(request, streaming ? ProviderHttpCredentials.Operation.AI_STREAM
                    : ProviderHttpCredentials.Operation.AI_GENERATE);
        }
    }

    private void requireLocalFunctionTarget(Request request) {
        if (!(request.attempt() instanceof ManagedFunctionLocalModelCall local)) return;
        if (!"ai.chat-completion".equals(local.functionCode())
                || !aiProperties.getObject().getManagedFunction().getFunctionCode().equals(local.functionCode())) throw denied();
        required("""
                select clock_timestamp() from managed_function_route
                where ((metadata_scope='APP' and app_id=?) or (metadata_scope='GLOBAL' and app_id is null))
                    and function_code=? and route_config_version=? for share
                """, local.sourceAppId(), local.functionCode(), local.target().routeConfigVersion());
        var route = functionRoutes.getObject().findByAppIdAndFunctionCode(local.sourceAppId(), local.functionCode())
                .orElseThrow(HttpProviderExecutions::denied);
        if (!route.targets().contains(local.target())) throw denied();
    }

    private static void requireOperation(Request request, ProviderHttpCredentials.Operation operation) {
        var expected = switch (operation) {
            case AI_LIST_MODELS -> ProviderHttpCredentials.Protocol.OPENAI_COMPATIBLE_MODELS;
            case OCR_RECOGNIZE -> ProviderHttpCredentials.Protocol.CUSTOM_OCR;
            case MANAGED_FUNCTION_AI -> ProviderHttpCredentials.Protocol.MANAGED_FUNCTION_OPENAI;
            default -> ProviderHttpCredentials.Protocol.OPENAI_COMPATIBLE;
        };
        if (request.operation() != operation || request.route().protocol() != expected) throw denied();
    }

    private Instant required(String query, Object... arguments) {
        return jdbc.query(query, (row, index) -> row.getTimestamp(1).toInstant(), arguments)
                .stream().findFirst().orElseThrow(HttpProviderExecutions::denied);
    }

    private static Identity identity(String kind, Long id, int attempt, Long jobId) {
        if (id == null || id < 1 || attempt < 1) throw denied();
        return new Identity(kind, id, attempt, jobId, kind.toLowerCase(java.util.Locale.ROOT) + ":" + id + ":attempt:" + attempt
                + (jobId == null ? "" : ":job:" + jobId));
    }

    static Instant earlier(Instant first, Instant second) { return first.isBefore(second) ? first : second; }

    static CredentialException denied() { return new CredentialException(ErrorType.FORBIDDEN, "HTTP_PROVIDER_EXECUTION_DENIED"); }
}
