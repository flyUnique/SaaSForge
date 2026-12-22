package io.saasforge.app.credential.httpprovider;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.fileparsing.application.scheduling.FileParseHttpProviderAttempt;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrRecoveryAttempt;
import io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement;
import io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler;
import io.saasforge.ocr.application.NativeOcrRecognitionService;
import io.saasforge.fileparsing.application.scheduling.FileParseNativeOcrSource;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.ocr.domain.OcrProviderResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import static io.saasforge.app.credential.httpprovider.HttpProviderExecutions.denied;

@Component
final class NativeOcrDispatchJournal {
    private record Attempt(Long jobId, int number, String outcome, String failure, boolean retryable, Long resourceLeaseId) { }

    private record Pin(Long jobId, Long providerId, long revision, String targetDigest, Long bindingId,
            long bindingGeneration, long policyGeneration, long materialVersion) {
        static Pin capture(Long jobId, NativeOcrProviderRegistration registration, CredentialBinding binding) {
            var selection = registration.target().selection();
            return new Pin(jobId, selection.id(), selection.revision(), registration.policy().securityConfigurationDigest(),
                    binding.id(), binding.bindingGeneration(), binding.policyGeneration(), binding.fixedMaterialVersion());
        }
    }

    private final JdbcTemplate jdbc;
    private final AsyncJobRepository jobs;
    private final Clock clock;

    NativeOcrDispatchJournal(JdbcTemplate jdbc, AsyncJobRepository jobs, Clock clock) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.clock = clock;
    }

    static String asyncEffect(Long recognitionId) {
        return Sha256Digests.framed("native-ocr-async-v1", recognitionId.toString());
    }

    static String nativeFactEffect(String callDigest) {
        return Sha256Digests.framed("native-ocr-persisted-call-v1", callDigest);
    }

    void pinAcceptedJob(OcrNativeCredentials.AcceptedJob job, NativeOcrProviderRegistration registration, CredentialBinding binding) {
        String provider = registration.target().vendor().name().toLowerCase(java.util.Locale.ROOT);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from ocr_recognition r join async_job j on j.job_id=r.async_job_id
                    and j.tenant_id=r.tenant_id and j.source_app_id=r.source_app_id
                    where r.tenant_id=? and r.source_app_id=? and r.id=? and r.async_job_id=? and r.completed_at is null
                        and r.provider_code=? and r.recognition_type=? and j.execution_scope='APP' and j.status='PENDING'
                        and j.job_type='ocr_recognition' and j.biz_type='ocr_recognition' and j.biz_id=r.id::text)
                """, Boolean.class, job.tenantId(), job.sourceAppId(), job.recognitionId(), job.jobId(), provider,
                job.recognitionType().name()))) throw denied();
        insertPin(job.tenantId(), job.sourceAppId(), "OCR_RECOGNITION", job.recognitionId(), asyncEffect(job.recognitionId()),
                Pin.capture(job.jobId(), registration, binding));
    }

    void requirePinned(ProviderHttpCredentials.Attempt owner, HttpProviderExecutions.NativeOcrLocked current,
            NativeOcrProviderRegistration registration, CredentialBinding binding) {
        var expected = Pin.capture(current.identity().jobId(), registration, binding);
        var original = pin(owner, current);
        if (original.isEmpty() && (!"OCR_RECOGNITION".equals(current.ownerKind())
                || owner instanceof NativeOcrRecognitionService.Attempt)) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from ocr_native_provider_dispatch
                      where tenant_id=? and source_app_id=? and owner_kind=? and owner_id=? and effect_key=?)
                    """, Boolean.class, owner.tenantId(), owner.sourceAppId(), current.ownerKind(), current.ownerId(), current.effectKey())))
                throw denied();
            insertPin(owner.tenantId(), owner.sourceAppId(), current.ownerKind(), current.ownerId(), current.effectKey(), expected);
        } else if (!original.filter(expected::equals).isPresent()) {
            throw denied();
        }
    }

    private Optional<Pin> pin(ProviderHttpCredentials.Attempt owner, HttpProviderExecutions.NativeOcrLocked current) {
        return jdbc.query("""
                select job_id,provider_id,provider_revision,target_digest,binding_id,binding_generation,policy_generation,material_version
                from ocr_native_provider_effect_pin where tenant_id=? and source_app_id=? and owner_kind=? and owner_id=? and effect_key=?
                for share
                """, (row, index) -> new Pin(row.getObject(1, Long.class), row.getObject(2, Long.class), row.getLong(3),
                    row.getString(4), row.getObject(5, Long.class), row.getLong(6), row.getLong(7), row.getLong(8)),
                owner.tenantId(), owner.sourceAppId(), current.ownerKind(), current.ownerId(), current.effectKey()).stream().findFirst();
    }

    private void insertPin(Long tenantId, Long appId, String kind, Long ownerId, String effect, Pin pin) {
        if (jdbc.update("""
                insert into ocr_native_provider_effect_pin(tenant_id,source_app_id,owner_kind,owner_id,effect_key,job_id,
                    provider_id,provider_revision,target_digest,binding_id,binding_generation,policy_generation,material_version)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?) on conflict do nothing
                """, tenantId, appId, kind, ownerId, effect, pin.jobId(), pin.providerId(), pin.revision(), pin.targetDigest(),
                pin.bindingId(), pin.bindingGeneration(), pin.policyGeneration(), pin.materialVersion()) != 1) throw denied();
    }

    Optional<OcrProviderResult> recovered(OcrNativeCredentials.Recovery request, HttpProviderExecutions.NativeOcrLocked owned) {
        var owner = request.owner();
        var original = pin(owner, owned);
        if (original.isEmpty()) return Optional.empty();
        var pin = original.orElseThrow();
        if (!pin.jobId().equals(owned.identity().jobId())) throw denied();
        return jdbc.query("""
                select s.result_payload from ocr_native_provider_dispatch d join ocr_native_provider_result s on s.dispatch_id=d.id
                    and s.tenant_id=d.tenant_id and s.source_app_id=d.source_app_id
                where d.tenant_id=? and d.source_app_id=? and d.owner_kind=? and d.owner_id=? and d.effect_key=? and d.job_id=?
                    and d.job_attempt<=? and d.operation=? and d.profile_digest is not distinct from cast(? as text)
                    and d.provider_id=? and d.provider_revision=? and d.binding_id=? and d.binding_generation=?
                    and d.policy_generation=? and d.material_version=? and d.outcome='RETURNED'
                    and (d.owner_kind<>'FILE_PARSE_DEBUG_CASE' or exists(select 1 from file_parse_debug_ocr_call c
                        where c.tenant_id=d.tenant_id and c.source_app_id=d.source_app_id and c.run_case_id=d.owner_id
                            and c.async_job_id=d.job_id and c.native_job_attempt=d.job_attempt and c.generation=d.owner_generation
                            and c.logical_key=d.effect_key and c.state in ('RETURNED','SUCCEEDED')))
                for share of d,s
                """, (row, index) -> NativeOcrRecoveryResult.read(row.getBytes(1)), owner.tenantId(), owner.sourceAppId(),
                owned.ownerKind(), owned.ownerId(), owned.effectKey(), pin.jobId(), owned.identity().attempt(),
                request.recognitionType().name(), request.profile() == null ? null : request.profile().digest(), pin.providerId(), pin.revision(),
                pin.bindingId(), pin.bindingGeneration(), pin.policyGeneration(), pin.materialVersion()).stream().findFirst();
    }

    void settle(OcrNativeCredentials.Recovery request, HttpProviderExecutions.NativeOcrLocked owned, Long publishedId) {
        var owner = request.owner();
        Long tenantId = owner.tenantId();
        Long appId = owner.sourceAppId();
        if (pin(owner, owned).isEmpty()) return;
        boolean published = switch (owner) {
            case OcrAsyncJobHandler.Attempt ignored -> Objects.equals(publishedId, owned.ownerId()) &&
                    exists("""
                            select exists(select 1 from ocr_recognition where tenant_id=? and source_app_id=? and id=?
                                and async_job_id=? and completed_at is not null and result_payload is not null)
                            """, tenantId, appId, publishedId, owned.identity().jobId());
            case FileParseNativeOcrRecoveryAttempt.Formal formal -> publishedFormal(tenantId,appId,owned.ownerId(),
                    formal.source().execution().stage().receiptId(),publishedId,formal.source().artifactId());
            case FileParseNativeOcrRecoveryAttempt.Debug debug -> publishedDebug(tenantId,appId,debug.execution().runId(),
                    owned.ownerId(),owned.identity().jobId(),owned.effectKey(),publishedId);
            default -> throw denied();
        };
        if (!published) throw denied();
        jdbc.update("""
                delete from ocr_native_provider_result s using ocr_native_provider_dispatch d
                where s.dispatch_id=d.id and s.tenant_id=d.tenant_id and s.source_app_id=d.source_app_id
                    and d.tenant_id=? and d.source_app_id=? and d.owner_kind=? and d.owner_id=? and d.effect_key=?
                    and d.job_id=? and d.outcome='RETURNED'
                """, tenantId, appId, owned.ownerKind(), owned.ownerId(), owned.effectKey(), owned.identity().jobId());
    }

    boolean pendingPublished(Long tenantId, Long appId, Long jobId, String ownerKind, Long ownerId, String effectKey) {
        return exists("""
                select exists(select 1 from ocr_native_provider_result s join ocr_native_provider_dispatch d
                    on d.id=s.dispatch_id and d.tenant_id=s.tenant_id and d.source_app_id=s.source_app_id
                    where d.tenant_id=? and d.source_app_id=? and d.job_id=? and d.owner_kind=? and d.owner_id=?
                        and d.outcome='RETURNED' and (cast(? as text) is null or d.effect_key=?))
                """,tenantId,appId,jobId,ownerKind,ownerId,effectKey,effectKey);
    }

    record FormalReturn(String callIdentity, Long artifactId) { }

    Optional<FormalReturn> findReturnedFormal(FileParsePublishedOcrSettlement.FormalSource source,
            NativeOcrFileParseOwners.Current owned) {
        var execution = source.execution();
        var call = jdbc.query("""
                select l.call_identity from ocr_native_provider_dispatch d
                join ocr_native_provider_effect_pin p on p.tenant_id=d.tenant_id and p.source_app_id=d.source_app_id
                    and p.owner_kind=d.owner_kind and p.owner_id=d.owner_id and p.effect_key=d.effect_key and p.job_id=d.job_id
                    and p.provider_id=d.provider_id and p.provider_revision=d.provider_revision and p.binding_id=d.binding_id
                    and p.binding_generation=d.binding_generation and p.policy_generation=d.policy_generation
                    and p.material_version=d.material_version
                join ocr_native_provider_registration r on r.provider_id=d.provider_id and r.revision=d.provider_revision
                    and r.configuration_digest=p.target_digest
                join file_parse_resource_lease l on l.id=d.resource_lease_id and l.tenant_id=d.tenant_id
                    and l.source_app_id=d.source_app_id and l.async_job_id=d.job_id and l.owner_type='REQUEST'
                    and l.owner_id=d.owner_id and l.request_id=d.owner_id
                where d.tenant_id=? and d.source_app_id=? and d.job_id=? and d.job_attempt<=? and d.owner_kind=?
                    and d.owner_id=? and d.effect_key=? and d.outcome='RETURNED' and lower(r.cloud_vendor)=?
                    and d.profile_digest is not distinct from cast(? as text) and d.operation=?
                    and l.call_identity ~ '^ocr:[a-f0-9]{64}$'
                limit 2
                """, (row, index) -> row.getString(1), execution.tenantId(), execution.sourceAppId(), execution.jobId(),
                execution.attempt(), owned.kind(), owned.ownerId(), owned.effectKey(), source.provider(), source.profileDigest(),
                source.operation());
        if (call.isEmpty()) return Optional.empty();
        if (call.size() != 1) throw denied();
        var artifacts = jdbc.queryForList("""
                select a.artifact_id from file_parse_artifact a join file_parse_artifact_relation r
                    on r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id and r.request_id=a.request_id
                    and r.child_artifact_id=a.artifact_id and r.parent_artifact_id=? and r.relation_type='OCR_EXTRACTED_TO'
                where a.tenant_id=? and a.source_app_id=? and a.request_id=? and a.artifact_role='OCR_RAW'
                    and a.safe_summary->>'callIdentity'=? and a.safe_summary->>'sourceArtifactId'=?
                    and a.content_type='application/json' and a.produced_by_type='SYSTEM' and a.produced_by_id is null
                    and a.produced_by_ref='file-parse-stage:ocr-extract:' || a.stage_receipt_id::text
                limit 2
                """, Long.class, source.sourceArtifactId(), execution.tenantId(), execution.sourceAppId(), owned.ownerId(),
                call.getFirst(), source.sourceArtifactId().toString());
        if (artifacts.size() > 1) throw denied();
        Long artifactId = artifacts.isEmpty() ? null : artifacts.getFirst();
        if (artifactId != null && !publishedFormal(execution.tenantId(), execution.sourceAppId(), owned.ownerId(),
                execution.stage().receiptId(), artifactId, source.sourceArtifactId())) throw denied();
        return Optional.of(new FormalReturn(call.getFirst(), artifactId));
    }

    boolean hasPublishedFormal(FileParsePublishedOcrSettlement.Formal published, NativeOcrFileParseOwners.Current owned) {
        var execution = published.execution();
        if (!publishedFormal(execution.tenantId(), execution.sourceAppId(), owned.ownerId(), execution.stage().receiptId(),
                published.outputArtifactId(), published.sourceArtifactId())) return false;
        return exists("""
                select exists(select 1 from ocr_native_provider_dispatch d
                    join ocr_native_provider_effect_pin p on p.tenant_id=d.tenant_id and p.source_app_id=d.source_app_id
                        and p.owner_kind=d.owner_kind and p.owner_id=d.owner_id and p.effect_key=d.effect_key and p.job_id=d.job_id
                        and p.provider_id=d.provider_id and p.provider_revision=d.provider_revision and p.binding_id=d.binding_id
                        and p.binding_generation=d.binding_generation and p.policy_generation=d.policy_generation
                        and p.material_version=d.material_version
                    join ocr_native_provider_registration r on r.provider_id=d.provider_id and r.revision=d.provider_revision
                        and r.configuration_digest=p.target_digest
                    where d.tenant_id=? and d.source_app_id=? and d.job_id=? and d.job_attempt<=? and d.owner_kind=?
                        and d.owner_id=? and d.effect_key=? and d.outcome='RETURNED' and lower(r.cloud_vendor)=?
                        and d.profile_digest is not distinct from cast(? as text) and d.operation=?)
                """, execution.tenantId(), execution.sourceAppId(), execution.jobId(), execution.attempt(), owned.kind(),
                owned.ownerId(), owned.effectKey(), published.provider(), published.profileDigest(), published.operation());
    }

    void settlePublishedFormal(FileParsePublishedOcrSettlement.Formal published, NativeOcrFileParseOwners.Current owned) {
        var execution = published.execution();
        if (!pendingPublished(execution.tenantId(),execution.sourceAppId(),execution.jobId(),owned.kind(),owned.ownerId(),owned.effectKey())) return;
        if (!publishedFormal(execution.tenantId(),execution.sourceAppId(),owned.ownerId(),execution.stage().receiptId(),
                published.outputArtifactId(),published.sourceArtifactId())) throw denied();
        settlePublishedDispatch(execution.tenantId(),execution.sourceAppId(),execution.jobId(),execution.attempt(),
                owned.kind(),owned.ownerId(),owned.effectKey(),published.provider(),published.profileDigest(),published.operation(),null);
    }

    void settlePublishedDebug(FileParsePublishedOcrSettlement.Debug published) {
        var execution = published.execution();
        var scope = execution.scope();
        var raw = published.output();
        if (!publishedDebug(scope.tenantId(),scope.sourceAppId(),execution.runId(),execution.runCaseId(),
                execution.asyncJobId(),raw.logicalKey(),raw.id())) throw denied();
        String profile = "default".equals(published.route().profile()) ? null : published.route().profile();
        settlePublishedDispatch(scope.tenantId(),scope.sourceAppId(),execution.asyncJobId(),execution.jobAttempt(),
                "FILE_PARSE_DEBUG_CASE",execution.runCaseId(),raw.logicalKey(),published.route().provider(),profile,
                published.operation(),execution.runId());
    }

    private boolean publishedFormal(Long tenantId, Long appId, Long requestId, Long receiptId, Long outputId, Long sourceId) {
        return exists("""
                    select exists(select 1 from file_parse_artifact a join file_parse_artifact_relation r
                        on r.tenant_id=a.tenant_id and r.source_app_id=a.source_app_id and r.request_id=a.request_id
                        and r.child_artifact_id=a.artifact_id where a.tenant_id=? and a.source_app_id=?
                        and a.request_id=? and exists(select 1 from file_parse_stage_receipt original
                            join file_parse_stage_receipt active on active.id=? and active.tenant_id=original.tenant_id
                                and active.source_app_id=original.source_app_id and active.request_id=original.request_id
                            where original.id=a.stage_receipt_id and original.tenant_id=a.tenant_id
                                and original.source_app_id=a.source_app_id and original.request_id=a.request_id
                                and original.async_job_id=active.async_job_id and original.stage_code=active.stage_code
                                and original.stage_order=active.stage_order and original.job_attempt<=active.job_attempt)
                        and a.artifact_id=? and a.artifact_role='OCR_RAW'
                        and r.parent_artifact_id=? and r.relation_type='OCR_EXTRACTED_TO')
                    """,tenantId,appId,requestId,receiptId,outputId,sourceId);
    }

    private boolean publishedDebug(Long tenantId, Long appId, Long runId, Long caseId, Long jobId, String effectKey, Long outputId) {
        return exists("""
                    select exists(select 1 from file_parse_debug_ocr_call c join file_parse_debug_technical_file f
                        on f.tenant_id=c.tenant_id and f.source_app_id=c.source_app_id and f.run_id=c.run_id
                        and f.run_case_id=c.run_case_id and f.logical_key=c.logical_key and f.id=c.technical_file_id
                        where c.tenant_id=? and c.source_app_id=? and c.run_id=? and c.run_case_id=?
                        and c.async_job_id=? and c.logical_key=? and c.state='SUCCEEDED'
                        and f.id=? and f.role='OCR_RAW')
                    """,tenantId,appId,runId,caseId,jobId,effectKey,outputId);
    }

    private void settlePublishedDispatch(Long tenantId, Long appId, Long jobId, int attempt, String ownerKind,
            Long ownerId, String effectKey, String provider, String profile, String operation, Long runId) {
        if (jdbc.update("""
                delete from ocr_native_provider_result s using ocr_native_provider_dispatch d,
                    ocr_native_provider_effect_pin p,ocr_native_provider_registration r
                where s.dispatch_id=d.id and s.tenant_id=d.tenant_id and s.source_app_id=d.source_app_id
                    and p.tenant_id=d.tenant_id and p.source_app_id=d.source_app_id and p.owner_kind=d.owner_kind
                    and p.owner_id=d.owner_id and p.effect_key=d.effect_key and p.job_id=d.job_id
                    and p.provider_id=d.provider_id and p.provider_revision=d.provider_revision and p.binding_id=d.binding_id
                    and p.binding_generation=d.binding_generation and p.policy_generation=d.policy_generation
                    and p.material_version=d.material_version
                    and r.provider_id=d.provider_id and r.revision=d.provider_revision
                    and r.configuration_digest=p.target_digest and lower(r.cloud_vendor)=?
                    and d.tenant_id=? and d.source_app_id=? and d.job_id=? and d.job_attempt<=?
                    and d.owner_kind=? and d.owner_id=? and d.effect_key=? and d.outcome='RETURNED'
                    and d.profile_digest is not distinct from cast(? as text) and d.operation=?
                    and (cast(? as bigint) is null or exists(select 1 from file_parse_debug_ocr_call c
                        where c.tenant_id=d.tenant_id and c.source_app_id=d.source_app_id and c.async_job_id=d.job_id
                            and c.run_id=? and c.run_case_id=d.owner_id and c.logical_key=d.effect_key
                            and c.native_job_attempt=d.job_attempt and c.generation=d.owner_generation and c.state='SUCCEEDED'))
                """,provider,tenantId,appId,jobId,attempt,ownerKind,ownerId,effectKey,profile,operation,runId,runId) != 1) throw denied();
    }

    private boolean exists(String sql, Object... args) {
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, Boolean.class, args));
    }

    void confirmResult(Long dispatchId, OcrNativeCredentials.Request request, HttpProviderExecutions.NativeOcrLocked owned,
            CredentialBinding binding, byte[] result) {
        confirm(dispatchId, request, owned, binding, new OcrNativeCredentials.Outcome(null, false));
        if (jdbc.update("""
                insert into ocr_native_provider_result(dispatch_id,tenant_id,source_app_id,result_payload,staged_at)
                values (?,?,?,?,clock_timestamp())
                """, dispatchId, request.owner().tenantId(), request.owner().sourceAppId(), result) != 1) throw denied();
    }

    void requireAvailable(OcrNativeCredentials.Request request, HttpProviderExecutions.NativeOcrLocked current) {
        // Caller holds the true owner lock, including for the first effect when no prior journal rows exist.
        var identity = current.identity();
        var owner = request.owner();
        var previous = jdbc.query("""
                select job_id,job_attempt,outcome,safe_failure_code,retryable,resource_lease_id
                from ocr_native_provider_dispatch where tenant_id=? and source_app_id=? and owner_kind=? and owner_id=? and effect_key=?
                order by job_attempt,id for update
                """, (row, index) -> new Attempt(row.getObject("job_id", Long.class), row.getInt("job_attempt"), row.getString("outcome"),
                    row.getString("safe_failure_code"), row.getBoolean("retryable"), row.getObject("resource_lease_id", Long.class)),
                owner.tenantId(), owner.sourceAppId(), current.ownerKind(), current.ownerId(), current.effectKey());
        if (previous.isEmpty()) return;
        if (previous.stream().anyMatch(attempt -> !"KNOWN_FAILURE".equals(attempt.outcome()) || !attempt.retryable()
                || !identity.jobId().equals(attempt.jobId()) || attempt.number() >= identity.attempt())) throw denied();
        var prior = previous.getLast();
        if (prior.number() != identity.attempt() - 1) throw denied();
        String lastError = jobs.findById(owner.tenantId(), owner.sourceAppId(), identity.jobId())
                .orElseThrow(HttpProviderExecutions::denied).lastError();
        boolean confirmed = switch (current.ownerKind()) {
            case "OCR_RECOGNITION" -> Objects.equals(lastError, prior.failure());
            case "FILE_PARSE_REQUEST" -> lastError != null && lastError.matches("file parse stage failed: [A-Z_]+: OCR_PROVIDER_UNAVAILABLE")
                    && Boolean.TRUE.equals(jdbc.queryForObject("""
                            select exists(select 1 from file_parse_resource_lease where id=? and tenant_id=? and source_app_id=?
                                and async_job_id=? and ocr_retry_attempt=?)
                            """, Boolean.class, prior.resourceLeaseId(), owner.tenantId(), owner.sourceAppId(), prior.jobId(), prior.number()));
            default -> false;
        };
        if (!confirmed) throw denied();
    }

    Long begin(OcrNativeCredentials.Request request, HttpProviderExecutions.NativeOcrLocked owned, CredentialBinding binding, Instant deadline) {
        var owner = request.owner();
        var id = owned.identity();
        var selection = request.target().selection();
        Instant now = clock.instant();
        if (!now.isBefore(deadline)) throw denied();
        Long generation = null;
        Long lease = null;
        if (owner instanceof FileParseHttpProviderAttempt file) {
            lease = file.permit().leaseId();
            generation = switch (file.nativeOcrSource()) {
                case FileParseNativeOcrSource.Formal source -> source.execution().requestGeneration();
                case FileParseNativeOcrSource.Debug source -> file.permit().context().debugExecution().generation();
            };
        }
        Long dispatchId = MybatisPlusIdGenerator.nextId();
        if (jdbc.update("""
                insert into ocr_native_provider_dispatch(id,tenant_id,source_app_id,job_id,job_attempt,owner_kind,owner_id,owner_generation,
                    resource_lease_id,effect_key,operation,profile_digest,provider_id,provider_revision,binding_id,binding_generation,
                    policy_generation,material_version,execution_ref,dispatched_at,deadline,outcome)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'UNKNOWN') on conflict do nothing
                """, dispatchId, owner.tenantId(), owner.sourceAppId(), id.jobId(), id.attempt(), owned.ownerKind(), owned.ownerId(), generation,
                lease, owned.effectKey(), request.recognitionType().name(), request.profile() == null ? null : request.profile().digest(),
                selection.id(), selection.revision(), binding.id(), binding.bindingGeneration(), binding.policyGeneration(), binding.fixedMaterialVersion(),
                id.reference(), java.sql.Timestamp.from(now), java.sql.Timestamp.from(deadline)) != 1) throw denied();
        return dispatchId;
    }

    void confirm(Long id, OcrNativeCredentials.Request request, HttpProviderExecutions.NativeOcrLocked owned,
            CredentialBinding binding, OcrNativeCredentials.Outcome outcome) {
        var owner = request.owner();
        String code = outcome.safeFailureCode();
        if (id == null || jdbc.update("""
                update ocr_native_provider_dispatch set outcome=?,confirmed_at=greatest(clock_timestamp(),dispatched_at),
                    safe_failure_code=?,retryable=?
                where id=? and tenant_id=? and source_app_id=? and job_id=? and job_attempt=? and owner_kind=? and owner_id=?
                    and effect_key=? and provider_id=? and provider_revision=? and binding_id=? and outcome='UNKNOWN'
                """, code == null ? "RETURNED" : "KNOWN_FAILURE", code, outcome.retryable(), id, owner.tenantId(), owner.sourceAppId(),
                owned.identity().jobId(), owned.identity().attempt(), owned.ownerKind(), owned.ownerId(), owned.effectKey(),
                request.target().selection().id(), request.target().selection().revision(), binding.id()) != 1) throw denied();
    }
}
