package io.saasforge.app.credential.esignbao;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoRequestAuthorization;
import io.saasforge.esign.application.EsignException;
import io.saasforge.security.crypto.EncryptedCredential;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

final class JdbcEsignbaoCredentials {
    private static final JsonMapper JSON = new JsonMapper();

    enum OwnerKind { FLOW, DOCUMENT_JOB }
    enum Operation { UPLOAD_FILE, UPLOAD_PUT, CREATE_FLOW, SIGN_URL, CANCEL_FLOW }

    record Owner(Long tenantId, Long sourceAppId, OwnerKind kind, Long id) { }
    record Pin(Long revisionId, Long bindingId, long generation) { }
    record Selection(Long targetId, long version, Long previousCallbackId, Instant overlapUntil) { }
    record CallbackTarget(EsignbaoCredentialTarget target, Instant overlapUntil) { }
    record Effect(Long id, String status, String providerResourceId, String requestDigest, EncryptedCredential receipt, Instant expiresAt, Instant resultExpiresAt) {
        boolean confirmed() { return "CONFIRMED".equals(status); }
        boolean rejected() { return "REJECTED".equals(status); }
    }
    record Receipt(URI uri, Instant expiresAt) {
        @Override public String toString() { return "Receipt[uri=<redacted>, expiresAt=" + expiresAt + "]"; }
    }
    record Provenance(Long jobId, Integer jobAttempt, Long actorId, Long sessionId) { }

    private static final RowMapper<EsignbaoCredentialTarget> TARGET = (row, index) -> new EsignbaoCredentialTarget(
            row.getLong("id"), row.getLong("revision_no"), row.getString("provider_app_id"),
            URI.create(row.getString("api_origin")), URI.create(row.getString("callback_url")),
            JSON.readValue(row.getString("public_configuration"), EsignbaoCredentialTarget.Configuration.class));

    private final JdbcTemplate jdbc;
    private final CredentialCipherPort cipher;
    private final CredentialUnitOfWork transactions;

    JdbcEsignbaoCredentials(JdbcTemplate jdbc, CredentialCipherPort cipher, CredentialUnitOfWork transactions) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.transactions = transactions;
    }

    Optional<EsignbaoCredentialTarget> selected(boolean lock) {
        return jdbc.query("""
                select r.* from esignbao_provider_selection s join esignbao_provider_revision r on r.id=s.revision_id
                where s.owner_scope='GLOBAL' and s.app_id is null and r.owner_scope='GLOBAL' and r.app_id is null
                """ + (lock ? " for share of s,r" : ""), TARGET).stream().findFirst();
    }

    Selection selection(boolean lock) {
        return jdbc.query("""
                select revision_id,version_no,previous_callback_revision_id,previous_callback_until
                from esignbao_provider_selection where owner_scope='GLOBAL' and app_id is null
                """ + (lock ? " for update" : ""), (row, index) -> {
                    var expiry = row.getTimestamp(4);
                    return new Selection(row.getLong(1), row.getLong(2), row.getObject(3, Long.class),
                            expiry == null ? null : expiry.toInstant());
                }).stream().findFirst().orElse(null);
    }

    List<CallbackTarget> callbackTargets(String providerAppId, Instant now, boolean lock) {
        return jdbc.query("""
                select r.*,case when r.id=s.previous_callback_revision_id then s.previous_callback_until end as overlap_until
                from esignbao_provider_selection s join esignbao_provider_revision r
                    on r.id=s.revision_id or (r.id=s.previous_callback_revision_id and s.previous_callback_until>?)
                where s.owner_scope='GLOBAL' and s.app_id is null and r.owner_scope='GLOBAL'
                    and r.app_id is null and r.provider_app_id=?
                order by r.id=s.revision_id desc
                """ + (lock ? " for share of s,r" : ""), (row, index) -> {
                    var expiry = row.getTimestamp("overlap_until");
                    return new CallbackTarget(TARGET.mapRow(row, index), expiry == null ? null : expiry.toInstant());
                }, Timestamp.from(now), providerAppId);
    }

    List<EsignbaoCredentialTarget> targets() {
        return jdbc.query("""
                select * from esignbao_provider_revision where owner_scope='GLOBAL' and app_id is null
                order by provider_app_id,revision_no desc
                """, TARGET);
    }

    void lockManagement() {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended('managed-esignbao', 0))", rows -> { });
    }

    Long nextRevision(String providerAppId) {
        return jdbc.queryForObject("""
                select coalesce(max(revision_no),0)+1 from esignbao_provider_revision
                where owner_scope='GLOBAL' and app_id is null and provider_app_id=?
                """, Long.class, providerAppId);
    }

    void insertRevision(EsignbaoCredentialTarget target, Long actor, Instant now) {
        jdbc.update("""
                insert into esignbao_provider_revision(id,owner_scope,provider_app_id,api_origin,callback_url,public_configuration,
                    revision_no,created_by_type,created_by_id,created_at)
                values(?,'GLOBAL',?,?,?,?::jsonb,?,'SYS_USER',?,?)
                """, target.id(), target.providerAppId(), target.apiOrigin().toASCIIString(), target.callbackUrl().toASCIIString(),
                JSON.writeValueAsString(target.configuration()), target.revision(), actor, Timestamp.from(now));
    }

    boolean insertGrant(Long app, Long targetId, Long actor, Instant now) {
        return jdbc.update("""
                insert into esignbao_provider_app_grant(app_id,revision_id,granted_by_type,granted_by_id,granted_at)
                select id,?,'SYS_USER',?,? from sys_app where id=? and status='ACTIVE'
                """, targetId, actor, Timestamp.from(now), app) == 1;
    }

    List<Long> apps(Long targetId) {
        return jdbc.queryForList("""
                select app_id from esignbao_provider_app_grant where revision_id=? order by app_id
                """, Long.class, targetId);
    }

    boolean hasActiveFlowsForDifferentCallback(EsignbaoCredentialTarget candidate) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from esignbao_execution_pin p join esign_flow f on f.id=p.owner_id
                    and f.tenant_id=p.tenant_id and f.source_app_id=p.source_app_id
                    join esignbao_provider_revision r on r.id=p.revision_id
                    where p.owner_kind='FLOW' and (r.provider_app_id<>? or r.callback_url<>?)
                    and f.status in ('PREPARING','SIGN_URL_READY','SIGNING','COMPLETED_PENDING_ARCHIVE'))
                """, Boolean.class, candidate.providerAppId(), candidate.callbackUrl().toASCIIString()));
    }

    void select(Long targetId, Selection previous, Long previousCallbackId, Instant previousCallbackUntil, Long actor, Instant now) {
        if (previous == null) {
            jdbc.update("""
                    insert into esignbao_provider_selection(id,owner_scope,revision_id,version_no,created_by_type,created_by_id,
                        created_at,updated_by_type,updated_by_id,updated_at)
                    values(?,'GLOBAL',?,0,'SYS_USER',?,?,'SYS_USER',?,?)
                    """, MybatisPlusIdGenerator.nextId(), targetId, actor, Timestamp.from(now), actor, Timestamp.from(now));
        } else {
            jdbc.update("""
                    update esignbao_provider_selection set revision_id=?,version_no=version_no+1,
                        previous_callback_revision_id=?,previous_callback_until=?,updated_by_type='SYS_USER',updated_by_id=?,
                        updated_at=?,execution_reference=null
                    where owner_scope='GLOBAL' and app_id is null and version_no=?
                    """, targetId, previousCallbackId, previousCallbackUntil == null ? null : Timestamp.from(previousCallbackUntil),
                    actor, Timestamp.from(now), previous.version());
        }
    }

    Optional<EsignbaoCredentialTarget> target(Long id, boolean lock) {
        return jdbc.query("""
                select * from esignbao_provider_revision where id=? and owner_scope='GLOBAL' and app_id is null
                """ + (lock ? " for share" : ""), TARGET, id).stream().findFirst();
    }

    boolean grant(Long appId, Long revisionId, boolean lock) {
        return !jdbc.queryForList("""
                select app_id from esignbao_provider_app_grant where app_id=? and revision_id=?
                """ + (lock ? " for share" : ""), Long.class, appId, revisionId).isEmpty();
    }

    Optional<Pin> pin(Owner owner) {
        return jdbc.query("""
                select revision_id,binding_id,binding_generation from esignbao_execution_pin
                where tenant_id=? and source_app_id=? and owner_kind=? and owner_id=?
                """, (r, i) -> new Pin(r.getLong(1), r.getLong(2), r.getLong(3)),
                owner.tenantId(), owner.sourceAppId(), owner.kind().name(), owner.id()).stream().findFirst();
    }

    boolean referenced(Long revisionId, Long bindingId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from esignbao_provider_selection where (revision_id=?
                    or (previous_callback_revision_id=? and previous_callback_until>clock_timestamp()))
                    and owner_scope='GLOBAL' and app_id is null)
                or exists(select 1 from esignbao_provider_effect where binding_id=? and status='ADMITTED')
                or exists(select 1 from esignbao_execution_pin p join esign_flow f on f.id=p.owner_id
                    and f.tenant_id=p.tenant_id and f.source_app_id=p.source_app_id
                    where p.owner_kind='FLOW' and (p.binding_id=? or p.revision_id=?)
                    and f.status in ('PREPARING','SIGN_URL_READY','SIGNING','COMPLETED_PENDING_ARCHIVE'))
                or exists(select 1 from esignbao_execution_pin p join async_job j on j.job_id=p.owner_id
                    and j.tenant_id=p.tenant_id and j.source_app_id=p.source_app_id
                    where p.owner_kind='DOCUMENT_JOB' and p.binding_id=?
                    and j.status in ('PENDING','RUNNING','WAITING_RETRY','WAITING_CALLBACK','WAITING_INPUT'))
                """, Boolean.class, revisionId, revisionId, bindingId, bindingId, revisionId, bindingId));
    }

    Optional<Effect> effect(Owner owner, Operation operation, Long resourceId) {
        return jdbc.query("""
                select id,status,provider_resource_id,request_digest,receipt_ciphertext,receipt_nonce,receipt_key_version,receipt_expires_at,receipt_result_expires_at
                from esignbao_provider_effect
                where tenant_id=? and source_app_id=? and owner_kind=? and owner_id=?
                and operation=? and operation_resource_id=?
                """, (r, i) -> {
                    String ciphertext = r.getString(5);
                    var envelope = ciphertext == null ? null : new EncryptedCredential(ciphertext, r.getString(6), r.getString(7));
                    return new Effect(r.getLong(1), r.getString(2), r.getString(3), r.getString(4), envelope,
                            r.getTimestamp(8) == null ? null : r.getTimestamp(8).toInstant(),
                            r.getTimestamp(9) == null ? null : r.getTimestamp(9).toInstant());
                }, owner.tenantId(), owner.sourceAppId(), owner.kind().name(), owner.id(),
                operation.name(), resourceId).stream().findFirst();
    }

    Optional<String> confirmedResource(Owner owner, Operation operation) {
        return effect(owner, operation, owner.id()).filter(Effect::confirmed)
                .map(Effect::providerResourceId);
    }

    void pinIfAbsent(Owner owner, EsignbaoCredentialTarget target, CredentialBinding binding, Instant now) {
        jdbc.update("""
                insert into esignbao_execution_pin(tenant_id,source_app_id,owner_kind,owner_id,revision_id,binding_id,
                    binding_generation,pinned_at) values(?,?,?,?,?,?,?,?) on conflict do nothing
                """, owner.tenantId(), owner.sourceAppId(), owner.kind().name(), owner.id(), target.id(), binding.id(),
                binding.bindingGeneration(), Timestamp.from(now));
        if (!pin(owner).filter(new Pin(target.id(), binding.id(), binding.bindingGeneration())::equals).isPresent()) {
            throw EsignException.fileAccessDenied();
        }
    }

    Long admit(Owner owner, EsignbaoCredentialTarget target, CredentialBinding binding, Operation operation, Long resourceId,
            String requestDigest, Provenance provenance, Instant now) {
        Long id = MybatisPlusIdGenerator.nextId();
        int count = jdbc.update("""
                insert into esignbao_provider_effect(id,tenant_id,source_app_id,owner_kind,owner_id,revision_id,binding_id,
                    binding_generation,operation,operation_resource_id,job_id,job_attempt,requested_by,requested_session_id,
                    request_digest,status,admitted_at) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'ADMITTED',?) on conflict do nothing
                """, id, owner.tenantId(), owner.sourceAppId(), owner.kind().name(), owner.id(), target.id(), binding.id(),
                binding.bindingGeneration(), operation.name(), resourceId, provenance.jobId(), provenance.jobAttempt(),
                provenance.actorId(), provenance.sessionId(), requestDigest, Timestamp.from(now));
        if (count != 1) {
            if (effect(owner, operation, resourceId).filter(Effect::rejected).isPresent()) throw EsignException.providerRejected();
            throw EsignException.providerResultUnknown();
        }
        return id;
    }

    void observe(Owner owner, Long id, Operation operation, EsignbaoRequestAuthorization.Observation result, String resourceId,
            Receipt receipt, Instant now) {
        transactions.required(() -> {
            observeCurrent(owner, id, operation, result, resourceId, receipt, now);
            return null;
        });
    }

    private void observeCurrent(Owner owner, Long id, Operation operation, EsignbaoRequestAuthorization.Observation result,
            String resourceId, Receipt receipt, Instant now) {
        EncryptedCredential encrypted = null;
        if (receipt != null) {
            byte[] plaintext = receipt.uri().toASCIIString().getBytes(StandardCharsets.UTF_8);
            try {
                encrypted = cipher.encrypt(scope(owner), id, 1L, receiptType(operation), CredentialPurpose.NATIVE_PROVIDER_RECEIPT, plaintext);
            } finally {
                Arrays.fill(plaintext, (byte) 0);
            }
        }
        int count = jdbc.update("""
                update esignbao_provider_effect set status=?,provider_resource_id=?,observed_at=?,
                    receipt_ciphertext=?,receipt_nonce=?,receipt_key_version=?,receipt_expires_at=?,receipt_result_expires_at=?
                where id=? and tenant_id=? and source_app_id=? and owner_kind=? and owner_id=? and operation=? and status='ADMITTED'
                """, result.name(), resourceId, Timestamp.from(now),
                encrypted == null ? null : encrypted.ciphertext(), encrypted == null ? null : encrypted.nonce(),
                encrypted == null ? null : encrypted.keyVersion(),
                receipt == null ? null : Timestamp.from(receipt.expiresAt().isBefore(now.plusSeconds(300)) ? receipt.expiresAt() : now.plusSeconds(300)),
                receipt == null ? null : Timestamp.from(receipt.expiresAt()),
                id, owner.tenantId(), owner.sourceAppId(), owner.kind().name(), owner.id(), operation.name());
        if (count != 1) throw EsignException.providerResultUnknown();
    }

    Receipt receipt(Owner owner, Effect effect, Operation operation, Instant now) {
        if (!effect.confirmed() || effect.receipt() == null || !now.isBefore(effect.expiresAt())) {
            throw EsignException.providerResultUnknown();
        }
        byte[] plaintext = null;
        try {
            plaintext = cipher.decrypt(scope(owner), effect.id(), 1L, receiptType(operation),
                    CredentialPurpose.NATIVE_PROVIDER_RECEIPT, effect.receipt());
            return new Receipt(URI.create(new String(plaintext, StandardCharsets.UTF_8)), effect.resultExpiresAt());
        } catch (RuntimeException invalid) {
            throw EsignException.providerResultUnknown();
        } finally {
            if (plaintext != null) Arrays.fill(plaintext, (byte) 0);
        }
    }

    private static String receiptType(Operation operation) { return "ESIGNBAO_" + operation.name(); }

    void clearReceipt(Owner owner, Long effectId) {
        jdbc.update("""
                update esignbao_provider_effect set receipt_ciphertext=null,receipt_nonce=null,receipt_key_version=null,
                    receipt_expires_at=null,receipt_result_expires_at=null,receipt_destroyed_at=clock_timestamp(),
                    receipt_destroy_execution_ref='esignbao:upload-completed'
                where id=? and tenant_id=? and source_app_id=? and owner_kind=? and owner_id=? and receipt_ciphertext is not null
                """, effectId, owner.tenantId(), owner.sourceAppId(), owner.kind().name(), owner.id());
    }

    private static CredentialScope scope(Owner owner) {
        return new CredentialScope(owner.sourceAppId(), owner.tenantId());
    }
}
