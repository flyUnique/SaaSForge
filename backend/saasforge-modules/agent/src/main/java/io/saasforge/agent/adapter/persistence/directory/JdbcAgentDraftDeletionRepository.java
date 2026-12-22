package io.saasforge.agent.adapter.persistence.directory;

import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Key;
import io.saasforge.agent.port.metadata.AgentDraftDeletionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.Timestamp;
import java.util.Optional;

import static io.saasforge.agent.adapter.persistence.directory.JdbcAgentDirectoryRepository.params;
import static io.saasforge.agent.adapter.persistence.directory.JdbcAgentDirectoryRepository.requireTransaction;

public final class JdbcAgentDraftDeletionRepository implements AgentDraftDeletionRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcAgentDraftDeletionRepository(JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    @Override
    public Optional<Recorded> find(Key key) {
        return jdbc.query("""
                select id, definition_id, draft_id, result_version_no, occurred_at, request_hash
                from agent_draft_deletion where app_id=:app and tenant_id is not distinct from :tenant
                  and operation_tenant_id=:acting and actor_id=:actor and idempotency_key=:key
                """, params(key), (rs, n) -> new Recorded(new DraftDeletionReceipt(rs.getLong("id"),
                key.idempotencyKey(), key.owner().scope(), rs.getLong("definition_id"), rs.getLong("draft_id"),
                rs.getLong("result_version_no"), rs.getTimestamp("occurred_at").toInstant()),
                rs.getString("request_hash"))).stream().findFirst();
    }

    @Override
    public Optional<LockedDraft> lock(Target target) {
        requireTransaction();
        return jdbc.query("""
                select id,version_no,(base_release_id is not null or materialized_release_id is not null
                  or materialized_draft_version_no is not null or materialized_content_hash is not null) as frozen
                from agent_draft where app_id=:app and tenant_id is not distinct from :tenant
                  and definition_id=:id for update
                """, params(target), (rs, n) ->
                new LockedDraft(rs.getLong("id"), rs.getLong("version_no"), rs.getBoolean("frozen"))).stream().findFirst();
    }

    @Override
    public boolean referenced(Target target, String code, Long draftId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(AgentLifecycleImpacts.draftDeletionBlocked(),
                params(target).addValue("code", code)
                        .addValue("draft", draftId), Boolean.class));
    }

    @Override
    public boolean delete(Deletion deletion) {
        requireTransaction();
        var receipt = deletion.recorded().receipt();
        var args = params(deletion.key()).addValue("id", receipt.definitionId()).addValue("draft", receipt.draftId())
                .addValue("revision", receipt.versionNo() - 1).addValue("result", receipt.versionNo())
                .addValue("action", receipt.actionId()).addValue("hash", deletion.recorded().hash())
                .addValue("reason", deletion.reason()).addValue("trace", deletion.traceId())
                .addValue("occurred", Timestamp.from(receipt.occurredAt()));
        if (jdbc.update("""
                delete from agent_draft where app_id=:app and tenant_id is not distinct from :tenant
                 and definition_id=:id and id=:draft and version_no=:revision
                 and base_release_id is null and materialized_release_id is null
                 and materialized_draft_version_no is null and materialized_content_hash is null
                """, args) != 1) return false;
        jdbc.update("""
                delete from agent_draft_capability where app_id=:app and tenant_id is not distinct from :tenant
                  and draft_id=:draft
                """, args);
        jdbc.update("""
                delete from agent_draft_skill where app_id=:app and tenant_id is not distinct from :tenant
                  and draft_id=:draft
                """, args);
        return jdbc.update("""
                insert into agent_draft_deletion(id,app_id,tenant_id,operation_tenant_id,definition_id,draft_id,
                    expected_version_no,result_version_no,actor_type,actor_id,reason,idempotency_key,request_hash,trace_id,occurred_at)
                values(:action,:app,:tenant,:acting,:id,:draft,:revision,:result,'SYS_USER',:actor,:reason,:key,:hash,
                       :trace,:occurred)
                """, args) == 1;
    }
}
