package io.saasforge.metadatarelease.adapter.persistence.jdbc;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One exact owner journal for immutable installation actions across native metadata implementations. */
public final class JdbcNativeInstallationJournal implements NativeInstallationJournal {
    private static final String EXACT = "resource_type=? and owner_scope=? and owner_app_id is not distinct from ?::bigint "
            + "and owner_tenant_id is not distinct from ?::bigint and resource_code=?";
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final PortableArtifactJson json = new PortableArtifactJson();
    public JdbcNativeInstallationJournal(JdbcTemplate jdbc, Clock clock) { this.jdbc = Objects.requireNonNull(jdbc); this.clock = Objects.requireNonNull(clock); }
    @Override public void lock(Key key) {
        requireTransaction(); Objects.requireNonNull(key);
        jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?, 0))", Object.class, "native-installation:" + json.canonicalJson(key));
    }
    @Override public long append(SecurityContext original, Fact fact) {
        requireTransaction(); Objects.requireNonNull(original); Objects.requireNonNull(fact);
        if (original.actor().actorType() != PrincipalType.SYS_USER || original.actor().actorId() == null || original.actor().actorId() <= 0
                || original.authMethod() != AuthenticationMethod.BEARER || original.sessionId() == null || original.sessionId() <= 0
                || !fact.key().owner().scope().equals(MetadataScope.GLOBAL) && !original.appId().equals(fact.key().owner().appId())) throw invalid();
        lock(fact.key());
        String before = projection(fact.beforeProjectionJson()); String after = projection(fact.afterProjectionJson());
        var previous = find(fact.key(), fact.reference(), fact.action());
        if (previous.isPresent()) throw invalid();
        if (fact.action() == Action.INSTALL) {
            var preparation = findPreparation(fact.key(), fact.reference());
            if (preparation.isPresent() && !preparation.get().versionId().equals(fact.versionId())) throw invalid();
        } else if (fact.action() == Action.RESTORE) {
            var publication = findInstallation(fact.key(), fact.reference(), fact.versionId()).orElseThrow(JdbcNativeInstallationJournal::invalid);
            if (!publication.afterProjectionJson().equals(before) || !publication.beforeProjectionJson().equals(after)) throw invalid();
        } else if (fact.action() == Action.WITHDRAW) {
            findInstallation(fact.key(), fact.reference(), fact.versionId()).orElseThrow(JdbcNativeInstallationJournal::invalid);
            if (!before.equals(after)) throw invalid();
        }
        long actionId = MybatisPlusIdGenerator.nextId();
        int inserted = jdbc.update("""
                insert into metadata_native_installation_action(id,resource_type,owner_scope,owner_app_id,owner_tenant_id,resource_code,
                    installation_id,plan_revision,material_digest,native_version_id,action,before_projection,after_projection,after_state_digest,
                    actor_type,actor_id,entry_app_id,operation_tenant_id,trace_id,occurred_at)
                values(?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,'SYS_USER',?,?,?,?,?)
                """, actionId, fact.key().resourceType(), fact.key().owner().scope().name(), fact.key().owner().appId(),
                fact.key().owner().tenantId(), fact.key().resourceCode(), fact.reference().installationId(), fact.reference().planRevision(),
                fact.reference().materialDigest(), fact.versionId(), fact.action().name(), before, after, fact.afterStateDigest(),
                original.actor().actorId(), original.appId(), original.tenantId(), original.traceId(), Timestamp.from(clock.instant()));
        if (inserted != 1) throw invalid();
        return actionId;
    }
    @Override public Optional<Fact> findRestorationByState(Key key, String nativeStateDigest) {
        Objects.requireNonNull(key);
        if (nativeStateDigest == null || !nativeStateDigest.matches("(?:sha256:)?[0-9a-f]{64}")) throw invalid();
        var results = jdbc.query("select installation_id,plan_revision,material_digest,native_version_id,"
                        + "before_projection::text,after_projection::text,after_state_digest from metadata_native_installation_action where "
                        + EXACT + " and action='RESTORE' and after_state_digest=? limit 2",
                (row, index) -> new Fact(key, new NativeInstallationReference(row.getLong(1),row.getLong(2),row.getString(3)),
                        row.getLong(4), Action.RESTORE, projection(row.getString(5)), projection(row.getString(6)), row.getString(7)),
                key.resourceType(), key.owner().scope().name(), key.owner().appId(), key.owner().tenantId(), key.resourceCode(), nativeStateDigest);
        if (results.size() > 1) throw invalid();
        return results.stream().findFirst();
    }
    @Override public Optional<Fact> findPreparation(Key key, NativeInstallationReference reference) { return find(key, reference, Action.PREPARE); }
    @Override public Optional<Fact> findInstallation(Key key, NativeInstallationReference reference, Long versionId) {
        Objects.requireNonNull(versionId);
        if (find(key, reference, Action.RESTORE).isPresent() || find(key, reference, Action.WITHDRAW).isPresent()) return Optional.empty();
        return find(key, reference, Action.INSTALL).filter(fact -> fact.versionId().equals(versionId));
    }
    private Optional<Fact> find(Key key, NativeInstallationReference reference, Action action) {
        Objects.requireNonNull(key); Objects.requireNonNull(reference);
        var results = jdbc.query("select native_version_id,before_projection::text,after_projection::text,after_state_digest "
                        + "from metadata_native_installation_action where " + EXACT
                        + " and installation_id=? and plan_revision=? and material_digest=? and action=? limit 2",
                (row, index) -> new Fact(key, reference, row.getLong(1), action, projection(row.getString(2)), projection(row.getString(3)), row.getString(4)),
                key.resourceType(), key.owner().scope().name(), key.owner().appId(), key.owner().tenantId(), key.resourceCode(),
                reference.installationId(), reference.planRevision(), reference.materialDigest(), action.name());
        if (results.size() > 1) throw invalid();
        return results.stream().findFirst();
    }
    private String projection(String value) {
        String canonical = json.canonicalize(value);
        if (!canonical.startsWith("{") || canonical.getBytes(StandardCharsets.UTF_8).length > 1_048_576) throw invalid();
        return canonical;
    }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw invalid();
    }
    private static IllegalStateException invalid() { return new IllegalStateException("NATIVE_INSTALLATION_JOURNAL_INVALID"); }
}
