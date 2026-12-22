package io.saasforge.credential.adapter.maintenance;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialEnvelopeStore;
import io.saasforge.credential.port.CredentialKeyReferencePort;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.crypto.EncryptedCredential;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Fixed owned-table descriptors only; no caller-controlled SQL identifier or cross-capability state mutation. */
public final class JdbcCredentialEnvelopeStore implements CredentialEnvelopeStore {
    private record Descriptor(Slot slot,String table,String owner,String root,String join,String version,String type,CredentialPurpose purpose,String prefix) {
        String cipher() {return prefix+"ciphertext";}
        String nonce() {return prefix+"nonce";}
        String key() {return prefix+"key_version";}
    }
    private static final List<Descriptor> SLOTS=List.of(
            new Descriptor(Slot.LONG_TERM,"credential_secret","s.credential_id","s.credential_id"," JOIN credential r ON r.id=s.credential_id AND "+CredentialOwnerPredicate.SAME_OWNER,"s.material_version","r.material_kind",CredentialPurpose.LONG_TERM,""),
            new Descriptor(Slot.ACCESS_TOKEN,"oauth_token_set","s.id","s.credential_id","","s.token_version","'ACCESS_TOKEN'",CredentialPurpose.OAUTH_ACCESS_TOKEN,""),
            new Descriptor(Slot.REFRESH_TOKEN,"oauth_refresh_grant","s.id","c.credential_id"," JOIN oauth_connection c ON c.id=s.connection_id AND c.app_id=s.app_id AND c.tenant_id=s.tenant_id","s.refresh_version","'REFRESH_TOKEN'",CredentialPurpose.OAUTH_REFRESH_TOKEN,""),
            new Descriptor(Slot.PKCE,"oauth_authorization_attempt","s.id","s.credential_id","","1","'PKCE_VERIFIER'",CredentialPurpose.OAUTH_PKCE_VERIFIER,"verifier_"),
            new Descriptor(Slot.CODE,"oauth_authorization_attempt","s.id","s.credential_id","","1","'AUTHORIZATION_CODE'",CredentialPurpose.OAUTH_AUTHORIZATION_CODE,"callback_"),
            new Descriptor(Slot.RETURNED,"oauth_token_operation","s.id","s.credential_id","","s.generation","'NATIVE_RESPONSE'",CredentialPurpose.OAUTH_RETURNED_RESPONSE,"returned_"),
            new Descriptor(Slot.REVOCATION,"oauth_token_operation","s.id","s.credential_id","","s.generation","'REVOCATION_TOKEN'",CredentialPurpose.OAUTH_REVOCATION_TOKEN,"revocation_")
    );
    private final JdbcTemplate jdbc;
    private final java.util.function.Supplier<List<CredentialKeyReferencePort>> references;
    public JdbcCredentialEnvelopeStore(JdbcTemplate jdbc) { this(jdbc, List::of); }
    public JdbcCredentialEnvelopeStore(JdbcTemplate jdbc, java.util.function.Supplier<List<CredentialKeyReferencePort>> references) {
        this.jdbc=java.util.Objects.requireNonNull(jdbc);
        this.references=java.util.Objects.requireNonNull(references);
    }
    @Override
    public List<Envelope> forCredential(CredentialScope scope, Long id, String activeKeyVersion) {
        CredentialValues.id(id);
        var result = new ArrayList<Envelope>();
        for (var descriptor : SLOTS) {
            boolean longTerm = descriptor.slot() == Slot.LONG_TERM;
            if (!longTerm && scope.ownerScope() != MetadataScope.TENANT) continue;
            var owner = slotOwner(scope, longTerm);
            String sql = "SELECT s.id," + descriptor.owner() + " AS owner_id," + descriptor.version()
                    + " AS material_version," + descriptor.type() + " AS material_type,s." + descriptor.cipher()
                    + " AS ciphertext,s." + descriptor.nonce() + " AS nonce,s." + descriptor.key()
                    + " AS key_version,s." + (longTerm ? "wrap_version" : "crypto_version")
                    + " AS wrap_version FROM " + descriptor.table() + " s" + descriptor.join() + " WHERE "
                    + owner.sql() + " AND " + descriptor.root() + "=? AND s." + descriptor.cipher()
                    + " IS NOT NULL AND s." + descriptor.key() + "<>? ORDER BY s.id LIMIT 200";
            result.addAll(jdbc.query(sql, (rs, row) -> new Envelope(scope, id, descriptor.slot(), rs.getLong("id"),
                    rs.getLong("owner_id"), rs.getLong("material_version"), rs.getString("material_type"), descriptor.purpose(),
                    new EncryptedCredential(rs.getString("ciphertext"), rs.getString("nonce"), rs.getString("key_version")),
                    rs.getLong("wrap_version")), owner.arguments(List.of(), id, activeKeyVersion)));
        }
        return List.copyOf(result);
    }

    @Override
    public boolean rewrap(Envelope old, EncryptedCredential next, String source, Instant now) {
        requireTransaction();
        boolean longTerm = old.slot() == Slot.LONG_TERM;
        if ((!longTerm && old.scope().ownerScope() != MetadataScope.TENANT)
                || !lockRoot(old.scope(), old.credentialId())) return false;
        java.util.stream.Stream.of(old.encrypted().keyVersion(), next.keyVersion()).distinct().sorted()
                .forEach(this::acquireKeyReadLease);
        var descriptor = SLOTS.stream().filter(value -> value.slot() == old.slot()).findFirst().orElseThrow();
        var owner = slotOwner(old.scope(), longTerm);
        String wrap = longTerm ? "wrap_version" : "crypto_version";
        String execution = longTerm ? "write_execution_reference" : "crypto_execution_reference";
        String timestamp = longTerm ? "updated_at" : "crypto_updated_at";
        boolean changed = jdbc.update("UPDATE " + descriptor.table() + " s SET " + descriptor.cipher() + "=?,"
                + descriptor.nonce() + "=?," + descriptor.key() + "=?," + wrap + "=" + wrap + "+1," + execution
                + "=?," + timestamp + "=? WHERE " + owner.sql() + " AND s.id=? AND s." + wrap + "=? AND s."
                + descriptor.cipher() + "=? AND s." + descriptor.nonce() + "=? AND s." + descriptor.key() + "=?",
                owner.arguments(List.of(next.ciphertext(), next.nonce(), next.keyVersion(), source, Timestamp.from(now)),
                        old.rowId(), old.wrapVersion(), old.encrypted().ciphertext(), old.encrypted().nonce(),
                        old.encrypted().keyVersion())) == 1;
        if(changed) jdbc.update("INSERT INTO credential_key_retirement(id,scope,key_version,state,drain_until,execution_reference,updated_at) VALUES (?,'PLATFORM',?,'DRAINING',?,?,?) ON CONFLICT(key_version) DO UPDATE SET drain_until=GREATEST(credential_key_retirement.drain_until,EXCLUDED.drain_until),execution_reference=EXCLUDED.execution_reference,updated_at=EXCLUDED.updated_at WHERE credential_key_retirement.state='DRAINING'",
                MybatisPlusIdGenerator.nextId(),old.encrypted().keyVersion(),Timestamp.from(now.plusSeconds(60)),source,Timestamp.from(now));
        return changed;
    }

    @Override
    public int destroyLongTerm(CredentialScope scope, Long id, Instant cutoff, Instant now, String source) {
        requireTransaction();
        if (!lockRoot(scope, id)) return 0;
        var owner = CredentialOwnerPredicate.forAlias(scope, "s");
        // All permits have fixed <=60s/native <=30s deadlines; the default 24h retirement window dominates them.
        return jdbc.update("UPDATE credential_secret s SET ciphertext=NULL,nonce=NULL,key_version=NULL,material_state='DESTROYED',"
                + "wrap_version=wrap_version+1,write_execution_reference=?,updated_at=? FROM credential r WHERE " + owner.sql()
                + " AND s.credential_id=? AND r.id=s.credential_id AND " + CredentialOwnerPredicate.SAME_OWNER
                + " AND s.material_state='AVAILABLE' AND ((s.material_version<>r.current_version AND s.destroy_after<=?)"
                + " OR (r.status='REVOKED' AND r.updated_at<=?) OR (r.expires_at IS NOT NULL AND r.expires_at<=?))",
                owner.arguments(List.of(source, Timestamp.from(now)), id, Timestamp.from(cutoff),
                        Timestamp.from(cutoff.minusSeconds(86400)), Timestamp.from(cutoff.minusSeconds(86400))));
    }

    private boolean lockRoot(CredentialScope scope, Long id) {
        var owner = CredentialOwnerPredicate.forAlias(scope, "r");
        return !jdbc.queryForList("SELECT r.id FROM credential r WHERE " + owner.sql() + " AND r.id=? FOR UPDATE",
                Long.class, owner.arguments(List.of(), id)).isEmpty();
    }

    private static CredentialOwnerPredicate slotOwner(CredentialScope scope, boolean longTerm) {
        if (longTerm) return CredentialOwnerPredicate.forAlias(scope, "s");
        return new CredentialOwnerPredicate("s.app_id=? AND s.tenant_id=?", List.of(scope.appId(), scope.tenantId()));
    }
    @Override public void acquireKeyReadLease(String key) {
        requireTransaction();key(key);
        jdbc.queryForObject("SELECT pg_advisory_xact_lock_shared(?) IS NULL",Boolean.class,lockId(key));
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM credential_key_retirement WHERE key_version=? AND state='RETIRED')",Boolean.class,key)))throw new CredentialException(ErrorType.CONFLICT,"CREDENTIAL_KEY_RETIRED");
    }
    @Override public void acquirePlatformKeyWriteLease(String key) {
        requireTransaction();key(key);jdbc.queryForObject("SELECT pg_advisory_xact_lock(?) IS NULL",Boolean.class,lockId(key));
    }
    @Override public KeyAssessment platformKeyAssessment(String key) {
        requireTransaction();key(key);long count=0;
        for(var d:SLOTS) count+=jdbc.queryForObject("SELECT count(*) FROM "+d.table()+" WHERE "+d.key()+"=?",Long.class,key);
        for(var reference:references.get()) {
            long extra=reference.countForKey(key);
            if(extra<0) throw new IllegalStateException("CREDENTIAL_KEY_REFERENCE_INVALID");
            count=Math.addExact(count,extra);
        }
        boolean retired=Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM credential_key_retirement WHERE key_version=? AND state='RETIRED')",Boolean.class,key));
        var drains=jdbc.query("SELECT drain_until FROM credential_key_retirement WHERE key_version=?",(rs,n)->rs.getTimestamp(1).toInstant(),key);
        return new KeyAssessment(key,count,retired,drains.isEmpty()?null:drains.getFirst());
    }
    @Override public void retirePlatformKey(String key,String source,Instant now) {
        requireTransaction();key(key);
        jdbc.update("INSERT INTO credential_key_retirement(id,scope,key_version,state,drain_until,execution_reference,updated_at,retired_at) VALUES (?,'PLATFORM',?,'RETIRED',?,?,?,?) ON CONFLICT(key_version) DO UPDATE SET state='RETIRED',execution_reference=EXCLUDED.execution_reference,updated_at=EXCLUDED.updated_at,retired_at=EXCLUDED.retired_at WHERE credential_key_retirement.state='DRAINING' AND credential_key_retirement.drain_until<=EXCLUDED.retired_at",MybatisPlusIdGenerator.nextId(),key,java.sql.Timestamp.from(now),source,java.sql.Timestamp.from(now),java.sql.Timestamp.from(now));
    }
    private static long lockId(String key) {return Long.parseUnsignedLong(Sha256Digests.bytes(("credential-key:"+key).getBytes(StandardCharsets.UTF_8)).substring(0,16),16);}
    private static void key(String key) {if(key==null || !key.matches("[A-Za-z0-9._-]{1,64}"))throw new IllegalArgumentException("CREDENTIAL_KEY_VERSION_INVALID");}
    private static void requireTransaction() {if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("CREDENTIAL_TRANSACTION_REQUIRED");}
}
