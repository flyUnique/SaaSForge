package io.saasforge.app.credential.esignbao;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.adapter.messaging.ContractGenerateJobHandler;
import io.saasforge.contract.adapter.messaging.ContractTemplatePreviewJobHandler;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.esign.adapter.messaging.EsignArchiveSignedFileJobHandler;
import io.saasforge.esign.adapter.messaging.EsignPrepareFlowJobHandler;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderExecution;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import static io.saasforge.app.credential.esignbao.JdbcEsignbaoCredentials.Operation;
import static io.saasforge.app.credential.esignbao.JdbcEsignbaoCredentials.Owner;
import static io.saasforge.app.credential.esignbao.JdbcEsignbaoCredentials.OwnerKind;
import static io.saasforge.app.credential.esignbao.JdbcEsignbaoCredentials.Provenance;

final class EsignbaoExecutionAuthority {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String UPLOAD_STEP = "esign-document-upload";
    private static final String FILES = "/v3/files/";
    private static final String FLOWS = "/v3/sign-flow/";
    private static final String KEYWORDS = "/keyword-positions";

    enum Call {
        UPLOAD_FILE(Operation.UPLOAD_FILE), UPLOAD_PUT(Operation.UPLOAD_PUT), CREATE_FLOW(Operation.CREATE_FLOW), SIGN_URL(Operation.SIGN_URL),
        CANCEL_FLOW(Operation.CANCEL_FLOW), FILE_STATUS(null), KEYWORD_POSITIONS(null), ARCHIVE(null);

        private final Operation operation;
        Call(Operation operation) { this.operation = operation; }
        Operation operation() { return operation; }

        static Call identify(String method, String path) {
            if ("POST".equals(method)) {
                if ((FILES + "file-upload-url").equals(path)) return UPLOAD_FILE;
                if ((FLOWS + "create-by-file").equals(path)) return CREATE_FLOW;
                if (path.startsWith(FLOWS) && path.endsWith("/sign-url")) return SIGN_URL;
                if (path.startsWith(FLOWS) && path.endsWith("/revoke")) return CANCEL_FLOW;
                if (path.startsWith(FILES) && path.endsWith(KEYWORDS)) return KEYWORD_POSITIONS;
            } else if ("GET".equals(method)) {
                if (path.startsWith(FILES)) return FILE_STATUS;
                if (path.startsWith(FLOWS) && path.endsWith("/file-download-url")) return ARCHIVE;
            }
            throw EsignException.fileAccessDenied();
        }
    }

    record Flow(String status, String providerFlowId, String providerFileId, Instant expiresAt) {
        boolean preparing() { return "PREPARING".equals(status); }
        boolean canSign() { return preparing() || "SIGN_URL_READY".equals(status) || "SIGNING".equals(status); }
    }

    record Admitted(Owner owner, Instant deadline, Provenance provenance) { }

    private final JdbcTemplate jdbc;
    private final AsyncJobRepository jobs;
    private final IamTenantService tenants;
    private final AppContextResolver apps;
    private final CurrentCredentialUser users;
    private final JdbcEsignbaoCredentials store;
    private final ContractInstallationPreviewRepository previews;
    private final ContractInstallationPreviewExecutionAccessPort previewAccess;
    private final Clock clock;

    EsignbaoExecutionAuthority(JdbcTemplate jdbc, AsyncJobRepository jobs, IamTenantService tenants,
            AppContextResolver apps, CurrentCredentialUser users, JdbcEsignbaoCredentials store,
            ContractInstallationPreviewRepository previews, ContractInstallationPreviewExecutionAccessPort previewAccess,
            Clock clock) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.tenants = tenants;
        this.apps = apps;
        this.users = users;
        this.store = store;
        this.previews = previews;
        this.previewAccess = previewAccess;
        this.clock = clock;
    }

    static Owner owner(EsignProviderExecution execution) {
        return switch (execution) {
            case EsignProviderExecution.FlowJob flow -> new Owner(
                    flow.claim().tenantId(), flow.claim().sourceAppId(), OwnerKind.FLOW, flow.flowId());
            case EsignProviderExecution.DocumentJob document -> new Owner(document.claim().tenantId(),
                    document.claim().sourceAppId(), OwnerKind.DOCUMENT_JOB, document.claim().jobId());
            case EsignProviderExecution.Cancellation cancel -> new Owner(
                    cancel.actor().tenantId(), cancel.actor().appId(), OwnerKind.FLOW, cancel.flowId());
        };
    }

    SecurityContext security(EsignProviderExecution execution, String reference) {
        if (execution instanceof EsignProviderExecution.Cancellation cancel) return cancel.actor();
        Owner owner = owner(execution);
        AsyncJob job = job(claim(execution), false);
        return SecurityContext.systemExecution(tenants.requireActiveTenantContext(owner.tenantId()),
                apps.requireAppContext(owner.sourceAppId()), job.traceId(), reference);
    }

    Instant requestedDeadline(EsignProviderExecution execution) {
        Instant maximum = clock.instant().plus(Duration.ofSeconds(60));
        return execution instanceof EsignProviderExecution.Cancellation
                ? maximum : earlier(maximum, claim(execution).deadline());
    }

    boolean requiresExistingPin(EsignProviderExecution execution, Call call) {
        if (call == Call.UPLOAD_PUT) return true;
        return switch (execution) {
            case EsignProviderExecution.Cancellation ignored -> true;
            case EsignProviderExecution.FlowJob job -> job.operation() == EsignProviderExecution.FlowOperation.ARCHIVE
                    || call == Call.SIGN_URL || flow(owner(execution), false).providerFlowId() != null;
            case EsignProviderExecution.DocumentJob ignored -> call != Call.UPLOAD_FILE;
        };
    }

    EsignProviderPort.PendingCreation inspectPendingCreation(EsignProviderExecution execution, Long prepareJobId) {
        if (!(execution instanceof EsignProviderExecution.Cancellation cancel)) throw EsignException.fileAccessDenied();
        Owner owner = owner(execution);
        var user = users.requireSession(cancel.actor());
        if (!user.hasPermission("contract:instance:cancel")) throw EsignException.fileAccessDenied();
        var job = jobs.findByIdForUpdate(owner.tenantId(), owner.sourceAppId(), prepareJobId)
                .filter(value -> value.executionScope() == ExecutionScope.APP
                        && EsignPrepareFlowJobHandler.JOB_TYPE.equals(value.jobType())
                        && owner.id().equals(id(value.payload().get("flowId"))))
                .orElseThrow(EsignException::fileAccessDenied);
        requireBusiness(job, "esign_flow", owner.id());
        requireInstallation(owner);
        Flow flow = flow(owner, false);
        if (!flow.canSign()) throw EsignException.invalidState();
        boolean active = switch (job.status()) {
            case PENDING, RUNNING, WAITING_RETRY, WAITING_INPUT, WAITING_CALLBACK -> true;
            case SUCCEEDED, FAILED, CANCELLED, TIMEOUT -> false;
        };
        if (flow.providerFlowId() != null && flow.providerFileId() != null) {
            return new EsignProviderPort.PendingCreation(active, flow.providerFlowId(), flow.providerFileId());
        }
        var creation = store.effect(owner, Operation.CREATE_FLOW, owner.id()).orElse(null);
        if (creation == null || "REJECTED".equals(creation.status())) return new EsignProviderPort.PendingCreation(active, null, null);
        if (!"CONFIRMED".equals(creation.status()) || creation.providerResourceId() == null) throw EsignException.providerResultUnknown();
        String file = store.confirmedResource(owner, Operation.UPLOAD_PUT).orElseThrow(EsignException::providerResultUnknown);
        return new EsignProviderPort.PendingCreation(active, creation.providerResourceId(), file);
    }

    Admitted authorize(EsignProviderExecution execution, Call call, String path, Long signerId, String fileFromBody,
            Instant requestedDeadline) {
        Owner owner = owner(execution);
        Provenance provenance;
        Instant deadline;
        switch (execution) {
            case EsignProviderExecution.FlowJob source -> {
                AsyncJob job = job(source.claim(), true);
                requireFlowJob(source, job);
                Flow flow = flow(owner, true);
                deadline = job.timeoutAt();
                if (source.operation() == EsignProviderExecution.FlowOperation.PREPARE) {
                    if (!flow.canSign()) throw EsignException.fileAccessDenied();
                    requirePrepareCall(owner, flow, call, path, signerId, fileFromBody);
                    deadline = earlier(deadline, flow.expiresAt());
                } else if (call != Call.ARCHIVE || !"COMPLETED_PENDING_ARCHIVE".equals(flow.status())
                        || !flowPath(flow.providerFlowId(), "/file-download-url").equals(path)) {
                    throw EsignException.fileAccessDenied();
                }
                provenance = new Provenance(job.jobId(), job.attempts(), null, null);
            }
            case EsignProviderExecution.DocumentJob source -> {
                AsyncJob job = job(source.claim(), true);
                deadline = verifyDocumentOwner(job);
                requireDocumentCall(job, call, path);
                provenance = new Provenance(job.jobId(), job.attempts(), null, null);
            }
            case EsignProviderExecution.Cancellation source -> {
                if (call != Call.CANCEL_FLOW) throw EsignException.fileAccessDenied();
                var user = users.requireSession(source.actor());
                if (!user.hasPermission("contract:instance:cancel")) throw EsignException.fileAccessDenied();
                deadline = lockSession(user);
                Flow flow = flow(owner, true);
                String remoteId = flow.providerFlowId();
                if (remoteId == null && flow.preparing() && flow.providerFileId() == null) {
                    remoteId = store.confirmedResource(owner, Operation.CREATE_FLOW).orElseThrow(EsignException::fileAccessDenied);
                }
                if (!flow.canSign() || !flowPath(remoteId, "/revoke").equals(path)) {
                    throw EsignException.fileAccessDenied();
                }
                provenance = new Provenance(null, null, user.actor().actorId(), user.sessionId());
            }
        }
        requireInstallation(owner);
        return new Admitted(owner, requiredDeadline(earlier(requestedDeadline, deadline)), provenance);
    }

    void requireCallbackOwner(EsignProviderCallback callback, EsignbaoCredentialTarget callbackTarget, boolean previous) {
        Optional<Owner> owner = jdbc.query("""
                select tenant_id,source_app_id,id from esign_flow where provider='ESIGNBAO' and provider_flow_id=?
                """, (r, i) -> new Owner(r.getLong(1), r.getLong(2), OwnerKind.FLOW, r.getLong(3)), callback.providerFlowId())
                .stream().findFirst();
        if (owner.isEmpty()) {
            if (previous) throw EsignException.callbackInvalid();
            return;
        }
        var pin = store.pin(owner.get());
        if (pin.isEmpty()) {
            if (previous) throw EsignException.callbackInvalid();
            // A historical terminal flow can acknowledge the same already verified event without assigning it new authority.
            boolean duplicate = Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from esign_callback_record where provider='ESIGNBAO' and tenant_id=? and flow_id=?
                        and provider_event_id=? and provider_flow_id=? and payload_digest=?)
                    """, Boolean.class, owner.get().tenantId(), owner.get().id(), callback.providerEventId(),
                    callback.providerFlowId(), callback.payloadDigest()));
            if (!duplicate) throw EsignException.callbackInvalid();
            return;
        }
        var target = store.target(pin.orElseThrow().revisionId(), false).orElseThrow(EsignException::callbackInvalid);
        if (!callbackTarget.providerAppId().equals(target.providerAppId()) || !callbackTarget.callbackUrl().equals(target.callbackUrl())
                || previous && !callbackTarget.id().equals(target.id())) throw EsignException.callbackInvalid();
    }

    private void requirePrepareCall(Owner owner, Flow flow, Call call, String path, Long signerId, String fileFromBody) {
        switch (call) {
            case UPLOAD_FILE, UPLOAD_PUT -> {
                if (!flow.preparing() || flow.providerFlowId() != null || flow.providerFileId() != null) {
                    throw EsignException.fileAccessDenied();
                }
            }
            case CREATE_FLOW -> {
                if (!flow.preparing() || flow.providerFlowId() != null || flow.providerFileId() != null
                        || !store.confirmedResource(owner, Operation.UPLOAD_PUT).filter(id -> id.equals(fileFromBody)).isPresent()) {
                    throw EsignException.fileAccessDenied();
                }
            }
            case FILE_STATUS, KEYWORD_POSITIONS -> {
                String file = flow.providerFileId() != null ? flow.providerFileId()
                        : uploadStatusFile(owner, call);
                requireFilePath(call, path, file);
            }
            case SIGN_URL -> {
                if (signerId == null || !flowPath(flow.providerFlowId(), "/sign-url").equals(path)) {
                    throw EsignException.fileAccessDenied();
                }
                required("""
                        select id from esign_signer where id=? and flow_id=? and tenant_id=? and source_app_id=?
                            and status='PENDING' for share
                        """, signerId, owner.id(), owner.tenantId(), owner.sourceAppId());
            }
            default -> throw EsignException.fileAccessDenied();
        }
    }

    private Instant verifyDocumentOwner(AsyncJob job) {
        switch (job.jobType()) {
            case ContractGenerateJobHandler.JOB_TYPE -> {
                Long id = id(job.payload().get("contractInstanceId"));
                requireBusiness(job, ContractGenerateJobHandler.BIZ_TYPE, id);
                required("""
                        select id from contract_instance where id=? and tenant_id=? and source_app_id=?
                            and status='PREPARING' for share
                        """, id, job.tenantId(), job.sourceAppId());
            }
            case ContractTemplatePreviewJobHandler.JOB_TYPE -> {
                if (!ContractTemplatePreviewJobHandler.BIZ_TYPE.equals(job.bizType()) || job.idempotencyKey() == null
                        || !job.idempotencyKey().matches("ctpa-[0-9a-f]{64}")) throw EsignException.fileAccessDenied();
                required("""
                        select id from contract_template_version where id=? and template_id=? and app_id=?
                            and row_version_no=? for share
                        """, id(job.payload().get("versionId")), id(job.payload().get("templateId")), job.sourceAppId(),
                        version(job.payload().get("versionNo")));
            }
            case ContractInstallationPreviewSubmissionService.JOB_TYPE -> {
                var request = previews.findByJob(job.sourceAppId(), job.jobId()).orElseThrow(EsignException::fileAccessDenied);
                requireBusiness(job, ContractInstallationPreviewSubmissionService.BIZ_TYPE, request.id());
                required("""
                        select id from contract_installation_preview_request where id=? and app_id=?
                            and operation_tenant_id=? and async_job_id=? and expires_at>clock_timestamp() for share
                        """, request.id(), job.sourceAppId(), job.tenantId(), job.jobId());
                SecurityContext requester = previewAccess.resolve(request);
                previewAccess.requireCurrent(requester, request.purpose());
                Instant cutoff = lockSession(requester);
                return earlier(job.timeoutAt(), earlier(cutoff, request.expiresAt()));
            }
            default -> throw EsignException.fileAccessDenied();
        }
        return job.timeoutAt();
    }

    private void requireDocumentCall(AsyncJob job, Call call, String path) {
        var step = job.steps().stream().filter(current -> UPLOAD_STEP.equals(current.stepName())).findFirst()
                .orElseThrow(EsignException::fileAccessDenied);
        if (call == Call.UPLOAD_FILE || call == Call.UPLOAD_PUT) {
            if (step.status() != AsyncJobStepStatus.RUNNING || !step.resultPayload().isEmpty()
                    || !("reservation-attempt:" + job.attempts()).equals(step.errorMessage())) throw EsignException.fileAccessDenied();
            return;
        }
        if (call == Call.FILE_STATUS && step.status() == AsyncJobStepStatus.RUNNING
                && ("reservation-attempt:" + job.attempts()).equals(step.errorMessage())) {
            requireFilePath(call, path, uploadStatusFile(new Owner(job.tenantId(), job.sourceAppId(), OwnerKind.DOCUMENT_JOB, job.jobId()), call));
            return;
        }
        if (step.status() != AsyncJobStepStatus.SUCCEEDED || step.resultPayload().size() != 1
                || !(step.resultPayload().get("providerFileId") instanceof String id)) {
            throw EsignException.fileAccessDenied();
        }
        requireFilePath(call, path, id);
    }

    private String uploadStatusFile(Owner owner, Call call) {
        var uploaded = store.confirmedResource(owner, Operation.UPLOAD_PUT);
        if (uploaded.isPresent()) return uploaded.get();
        if (call == Call.FILE_STATUS && store.effect(owner, Operation.UPLOAD_PUT, owner.id()).isPresent()) {
            return store.confirmedResource(owner, Operation.UPLOAD_FILE).orElseThrow(EsignException::fileAccessDenied);
        }
        return store.confirmedResource(owner, Operation.UPLOAD_PUT).orElseThrow(EsignException::fileAccessDenied);
    }

    private AsyncJob job(EsignProviderExecution.JobClaim claim, boolean lock) {
        var job = (lock ? jobs.findByIdForUpdate(claim.tenantId(), claim.sourceAppId(), claim.jobId())
                : jobs.findById(claim.tenantId(), claim.sourceAppId(), claim.jobId())).orElseThrow(EsignException::fileAccessDenied);
        if (job.executionScope() != ExecutionScope.APP || !job.tenantId().equals(claim.tenantId())
                || !job.sourceAppId().equals(claim.sourceAppId()) || job.status() != AsyncJobStatus.RUNNING
                || job.attempts() != claim.attempt() || job.attempts() < 1 || job.cancellationRequestedAt() != null
                || !Objects.equals(job.timeoutAt(), claim.deadline())) throw EsignException.fileAccessDenied();
        if (job.timeoutAt() != null) requiredDeadline(job.timeoutAt());
        return job;
    }

    private void requireFlowJob(EsignProviderExecution.FlowJob source, AsyncJob job) {
        String type = source.operation() == EsignProviderExecution.FlowOperation.PREPARE
                ? EsignPrepareFlowJobHandler.JOB_TYPE : EsignArchiveSignedFileJobHandler.JOB_TYPE;
        if (!type.equals(job.jobType()) || !source.flowId().equals(id(job.payload().get("flowId")))) {
            throw EsignException.fileAccessDenied();
        }
        requireBusiness(job, "esign_flow", source.flowId());
    }

    Flow flow(Owner owner, boolean lock) {
        return jdbc.query("""
                select status,provider_flow_id,provider_file_id,expires_at from esign_flow
                where id=? and tenant_id=? and source_app_id=? and provider='ESIGNBAO'
                """ + (lock ? " for update" : ""), (r, i) -> new Flow(r.getString(1), r.getString(2), r.getString(3),
                r.getTimestamp(4) == null ? null : r.getTimestamp(4).toInstant()),
                owner.id(), owner.tenantId(), owner.sourceAppId()).stream().findFirst().orElseThrow(EsignException::fileAccessDenied);
    }

    private void requireInstallation(Owner owner) {
        required("""
                select t.id from sys_tenant t join sys_tenant_app g on g.tenant_id=t.id join sys_app a on a.id=g.app_id
                where t.id=? and a.id=? and t.status='ACTIVE' and a.status='ACTIVE' and g.status='ACTIVE' for share of t,g,a
                """, owner.tenantId(), owner.sourceAppId());
    }

    private Instant lockSession(SecurityContext actor) {
        return jdbc.query("""
                select least(absolute_expires_at,idle_expires_at) from auth_refresh_session
                where id=? and tenant_id=? and app_id=? and principal_type='SYS_USER' and principal_id=?
                    and status='ACTIVE' for share
                """, (r, i) -> r.getTimestamp(1).toInstant(), actor.sessionId(), actor.tenantId(), actor.appId(),
                actor.actor().actorId()).stream().findFirst().map(this::requiredDeadline).orElseThrow(EsignException::fileAccessDenied);
    }

    static String createFileReference(Call call, byte[] body) {
        if (call != Call.CREATE_FLOW) return null;
        try {
            var file = JSON.readTree(body).at("/docs/0/fileId");
            if (file.isTextual()) return file.asText();
        } catch (RuntimeException ignored) { }
        throw EsignException.fileAccessDenied();
    }

    private static EsignProviderExecution.JobClaim claim(EsignProviderExecution execution) {
        return switch (execution) {
            case EsignProviderExecution.FlowJob flow -> flow.claim();
            case EsignProviderExecution.DocumentJob document -> document.claim();
            case EsignProviderExecution.Cancellation ignored -> throw EsignException.fileAccessDenied();
        };
    }

    private Instant requiredDeadline(Instant deadline) {
        if (deadline == null || !clock.instant().isBefore(deadline)) throw EsignException.fileAccessDenied();
        return deadline;
    }

    private void required(String sql, Object... values) {
        List<Long> selected = jdbc.queryForList(sql, Long.class, values);
        if (selected.size() != 1) throw EsignException.fileAccessDenied();
    }

    private static void requireBusiness(AsyncJob job, String type, Long id) {
        if (!type.equals(job.bizType()) || !id.toString().equals(job.bizId())) throw EsignException.fileAccessDenied();
    }

    private static Long id(Object value) {
        if (!(value instanceof String text) || !text.matches("[1-9][0-9]{0,18}")) throw EsignException.fileAccessDenied();
        try { return Long.valueOf(text); }
        catch (NumberFormatException denied) { throw EsignException.fileAccessDenied(); }
    }

    private static Long version(Object value) {
        if (value instanceof Long version && version >= 0) return version;
        if (value instanceof Integer version && version >= 0) return version.longValue();
        throw EsignException.fileAccessDenied();
    }

    private static String flowPath(String id, String suffix) {
        if (id == null || id.isBlank()) throw EsignException.fileAccessDenied();
        return FLOWS + URLEncoder.encode(id, StandardCharsets.UTF_8) + suffix;
    }

    private static void requireFilePath(Call call, String path, String id) {
        if (id == null || id.isBlank() || (call != Call.FILE_STATUS && call != Call.KEYWORD_POSITIONS)
                || !(FILES + URLEncoder.encode(id, StandardCharsets.UTF_8)
                + (call == Call.KEYWORD_POSITIONS ? KEYWORDS : "")).equals(path)) {
            throw EsignException.fileAccessDenied();
        }
    }

    private static Instant earlier(Instant first, Instant second) {
        if (first == null) return second;
        if (second == null) return first;
        return first.isBefore(second) ? first : second;
    }
}
