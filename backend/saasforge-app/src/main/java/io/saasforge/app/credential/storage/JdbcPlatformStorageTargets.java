package io.saasforge.app.credential.storage;

import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

final class JdbcPlatformStorageTargets {
    record Selection(long version, Long revisionId, Long bindingId) { }

    private final JdbcTemplate jdbc;
    private final StorageWriteRepository targets;
    private final StorageCredentialAdoptionGate adoption;

    JdbcPlatformStorageTargets(JdbcTemplate jdbc, StorageWriteRepository targets) {
        this.jdbc = jdbc;
        this.targets = targets;
        this.adoption = new StorageCredentialAdoptionGate(jdbc);
    }

    Selection selection() {
        return jdbc.query("""
                select selection_version,selected_revision_id,selected_binding_id from file_storage_target_selection
                where metadata_scope='GLOBAL' and app_id is null order by selection_version desc limit 1
                """, (rs, index) -> new Selection(rs.getLong(1), rs.getLong(2), rs.getLong(3)))
                .stream().findFirst().orElseGet(() -> new Selection(0, null, null));
    }

    /** Selection, reservation and unbinding must take this lock before the exact revision and vault rows. */
    Selection lockSelection() {
        requireTransaction();
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rows -> { }, "file-storage-platform-current-selection");
        return selection();
    }

    Target lockRevision(Long revisionId) {
        requireTransaction();
        if (jdbc.queryForList("""
                select id from file_storage_target_revision where id=? and metadata_scope='GLOBAL' and app_id is null for update
                """, Long.class, revisionId).size() != 1) throw denied();
        return targets.globalTarget(revisionId);
    }

    List<Target> revisions() {
        return jdbc.query("""
                select id,provider,bucket,endpoint,region,bounded_read_region from file_storage_target_revision
                where metadata_scope='GLOBAL' and app_id is null order by id desc
                """, (rs, index) -> new Target(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getString(5), rs.getString(6)));
    }

    Selection select(Selection previous, Long revisionId, Long bindingId, SecurityContext actor) {
        requireTransaction();
        var next = new Selection(Math.addExact(previous.version(), 1), revisionId, bindingId);
        jdbc.update("""
                insert into file_storage_target_selection(selection_version,metadata_scope,app_id,previous_revision_id,
                    selected_revision_id,selected_binding_id,selected_at,selected_by_type,selected_by_id,selected_tenant_id,
                    selected_source_app_id,selected_session_id)
                values(?,'GLOBAL',null,?,?,?,clock_timestamp(),'SYS_USER',?,?,?,?)
                """, next.version(), previous.revisionId(), revisionId, bindingId, actor.actor().actorId(),
                actor.tenantId(), actor.appId(), actor.sessionId());
        return next;
    }

    boolean isStaged(Long bindingId) { return adoption.staged(bindingId); }

    /** Original physical inventory is GLOBAL. Current caller App and active file bindings cannot narrow it. */
    boolean hasOpenInventory(Long revisionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                    select 1 from file_storage_write_obligation o
                    left join file_asset a on a.tenant_id=o.tenant_id and a.id=o.file_id
                    where o.target_revision_id=? and (
                        o.ownership in ('UNADOPTED','CLEANUP_CLAIMED')
                        or (o.wire_result='UNKNOWN' and o.drained_at is null)
                        or (o.ownership='ADOPTED' and a.id is null)
                        or (a.id is not null and (a.status<>'DELETED' or a.object_deleted_at is null))
                    )
                )
                """, Boolean.class, revisionId));
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("Storage target lifecycle requires a writable transaction");
    }
}
