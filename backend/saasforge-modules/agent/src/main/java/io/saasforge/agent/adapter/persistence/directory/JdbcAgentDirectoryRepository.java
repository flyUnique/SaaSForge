package io.saasforge.agent.adapter.persistence.directory;

import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.directory.AgentDirectories.Action;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryItem;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryReceipt;
import io.saasforge.agent.core.directory.AgentDirectories.Status;
import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository;
import io.saasforge.metadata.MetadataOwner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Optional;

/** All table/column selections below come from the closed resource enum. Never interpolate request text. */
public final class JdbcAgentDirectoryRepository implements AgentDirectoryRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcAgentDirectoryRepository(JdbcTemplate jdbc) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    static String table(Kind kind) {
        return switch (kind) {
            case DEFINITION -> "agent_definition";
            case ALIAS -> "agent_alias";
            case CAPABILITY -> "agent_capability";
            case SKILL -> "agent_skill_definition";
            case MCP -> "agent_mcp_connection";
        };
    }

    private static String select(Kind kind) {
        String fields = switch (kind) {
            case DEFINITION -> "d.agent_code, d.agent_name, d.agent_code";
            case ALIAS -> "d.alias_code, a.agent_name, a.agent_code";
            case CAPABILITY -> "d.capability_code, d.capability_name, d.capability_code";
            case SKILL -> "d.skill_code, d.skill_name, d.skill_code";
            case MCP -> "d.connection_code, d.connection_name, d.connection_code";
        };
        String aliases = kind == Kind.ALIAS ? ", d.definition_id, d.release_id" : "";
        String join = kind == Kind.ALIAS ? " join agent_definition a on a.id=d.definition_id and a.app_id=d.app_id"
                + " and a.tenant_id is not distinct from d.tenant_id " : "";
        String visible = kind == Kind.MCP ? "" : """
                 and not exists (select 1 from agent_metadata_publication_selection s
                    where s.app_id=d.app_id and s.tenant_id is not distinct from d.tenant_id
                      and s.resource_type=:publication and s.author_absent and s.parent_id=
                """ + (kind == Kind.ALIAS ? "d.definition_id)" : "d.id)");
        return "select d.id, d.status, d.version_no, " + fields + aliases + " from " + table(kind) + " d" + join
                + " where d.app_id=:app and d.tenant_id is not distinct from :tenant" + visible;
    }

    private static DirectoryItem item(MetadataOwner owner, Kind kind, ResultSet row) throws SQLException {
        return new DirectoryItem(row.getLong(1), kind, owner.scope(), row.getString(4), row.getString(5),
                Status.valueOf(row.getString(2)), row.getLong(3),
                kind == Kind.ALIAS ? row.getLong(7) : null, kind == Kind.ALIAS ? row.getLong(8) : null);
    }

    @Override
    public List<DirectoryItem> list(MetadataOwner owner, Kind kind, long after, int limit, String keyword) {
        return jdbc.query("select * from (" + select(kind) + """
                 and d.id>:after) as rows(id,status,version_no,code,name,publication_code)
                 where :q='' or strpos(lower(code),lower(:q))>0 or strpos(lower(name),lower(:q))>0
                 order by id limit :size
                """, params(owner, kind).addValue("q", keyword).addValue("after", after).addValue("size", limit),
                (rs, i) -> item(owner, kind, rs));
    }

    @Override
    public Optional<Row> find(Target target, boolean lock) {
        if (lock) requireTransaction();
        return jdbc.query(select(target.kind()) + " and d.id=:id" + (lock ? " for update of d" : ""),
                params(target), (rs, i) -> new Row(item(target.owner(), target.kind(), rs), rs.getString(6)))
                .stream().findFirst();
    }

    private static String versions(Kind kind) {
        return switch (kind) {
            case DEFINITION -> "select id from agent_release where app_id=:app and tenant_id is not distinct from :tenant"
                    + " and definition_id=:id and status='ACTIVE'";
            case SKILL -> "select id from agent_skill_release where app_id=:app and tenant_id is not distinct from :tenant"
                    + " and definition_id=:id and status='ACTIVE'";
            case CAPABILITY -> "select id from agent_capability_version where app_id=:app and tenant_id is not distinct from :tenant"
                    + " and capability_id=:id and status='ACTIVE'";
            case ALIAS -> """
                    select r.id from agent_alias a join agent_release r on r.app_id=a.app_id
                        and r.tenant_id is not distinct from a.tenant_id and r.definition_id=a.definition_id
                        and r.id=a.release_id and r.status='ACTIVE'
                    where a.app_id=:app and a.tenant_id is not distinct from :tenant and a.id=:id
                    """;
            case MCP -> "select id from agent_capability_version where app_id=:app and tenant_id=:tenant"
                    + " and execution_target='MCP' and status='ACTIVE'"
                    + " and input_schema #>> '{x-saasforge-mcp,connectionId}'=cast(:id as text)";
        };
    }

    @Override
    public boolean eligibleToEnable(Target target, boolean lock) {
        if (lock) requireTransaction();
        // MCP re-enables discovery only. Its previous snapshots are invalidated by the new revision.
        if (target.kind() == Kind.MCP) return true;
        var alias = target.kind() == Kind.ALIAS;
        var values = params(target).addValue("lock", lock).addValue("root", alias ? "DEFINITION" : target.kind().name())
                .addValue("enabling", alias ? null : target.id(), Types.BIGINT);
        String sql = "select coalesce(bool_and(agent_directory_admit(:app,:tenant,:root,v.id,:lock,null,:enabling)),"
                + (alias ? "false" : "true") + ") from (" + versions(target.kind()) + " order by id) v";
        return Boolean.TRUE.equals(jdbc.queryForObject(sql, values, Boolean.class));
    }

    @Override
    public Counts impacts(Target target, Long actingTenant, Long actorId) {
        var values = params(target).addValue("acting", actingTenant).addValue("actor", actorId);
        if (target.kind() == Kind.ALIAS) {
            // An alias changes future routing only. Existing runs are pinned to the release.
            return jdbc.queryForObject("select count(*) from (" + versions(Kind.ALIAS) + ") v", values,
                    (rs, i) -> new Counts(rs.getLong(1), 0, 0, 0, 0));
        }
        String affected = target.kind() == Kind.DEFINITION ? " r.definition_id=:id and r.tenant_id is not distinct from :tenant"
                : """
                  exists(select 1 from agent_directory_graph(r.app_id,coalesce(r.tenant_id,:tenant),'DEFINITION',r.id) g
                           where g.kind=:kind and g.resource_id=:id and g.owner_tenant is not distinct from :tenant)
                """;
        // Only releases with a live alias or unfinished run can contribute to this preview.
        // Never traverse every retired publication in a large App.
        String sql = """
                with candidates as (
                    select release_id as id from agent_alias where app_id=:app and status='ACTIVE'
                        and (:tenant is null or tenant_id=:tenant)
                    union
                    select agent_release_id from agent_run where source_app_id=:app and (:tenant is null or tenant_id=:tenant)
                        and status in ('QUEUED','RUNNING','WAITING_APPROVAL','CANCEL_REQUESTED')
                ), affected as materialized (
                    select r.id,r.app_id,r.tenant_id from candidates c join agent_release r on r.id=c.id
                    where r.app_id=:app and (:tenant is null or r.tenant_id is null or r.tenant_id=:tenant) and
                """ + affected + """
                ), aliases as (
                    select a.tenant_id from affected r join agent_alias a on a.app_id=r.app_id and a.release_id=r.id
                        and a.tenant_id is not distinct from r.tenant_id and a.status='ACTIVE'
                    where :tenant is null or a.tenant_id=:tenant
                ), runs as (
                    select run.tenant_id,t.created_by_type,t.created_by_id from affected r
                    join agent_run run on run.source_app_id=r.app_id and run.agent_release_id=r.id
                        and (r.tenant_id is null or r.tenant_id=run.tenant_id)
                    left join agent_thread t on t.source_app_id=run.source_app_id and t.tenant_id=run.tenant_id
                        and t.id=run.thread_id and t.agent_release_id=run.agent_release_id
                    where run.status in ('QUEUED','RUNNING','WAITING_APPROVAL','CANCEL_REQUESTED')
                        and (:tenant is null or run.tenant_id=:tenant)
                )
                select (select count(*) from (
                """ + versions(target.kind()) + """
                ) v), (select count(*) from aliases), (select count(*) from runs),
                (select count(*) from aliases where tenant_id is null or tenant_id=:acting),
                (select count(*) from runs where tenant_id=:acting and created_by_type='SYS_USER' and created_by_id=:actor)
                """;
        return jdbc.queryForObject(sql, values,
                (rs, i) -> new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)));
    }

    @Override
    public void lockRequest(Key key) {
        requireTransaction();
        jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(:key,0))",
                new MapSqlParameterSource("key", "agent-directory:" + AgentCanonicalJson.sha256Value(key)), Object.class);
    }

    @Override
    public Optional<Stored> operation(Key key) {
        return jdbc.query("""
                select id,action_type,resource_id,result_version_no,occurred_at,request_hash
                from agent_directory_action
                where app_id=:app and tenant_id is not distinct from :tenant and resource_type=:kind
                  and operation_tenant_id=:acting and actor_id=:actor and actor_type='SYS_USER' and idempotency_key=:key
                """, params(key), (rs, i) -> {
            Action action = Action.valueOf(rs.getString("action_type"));
            return new Stored(new DirectoryReceipt(rs.getLong("id"), key.idempotencyKey(), action, key.owner().scope(), key.kind(),
                    rs.getLong("resource_id"), action.result(), rs.getLong("result_version_no"),
                    rs.getTimestamp("occurred_at").toInstant()), rs.getString("request_hash"));
        }).stream().findFirst();
    }

    @Override
    public boolean apply(Fact fact) {
        requireTransaction();
        var kind = fact.key().kind();
        var receipt = fact.operation().receipt();
        var values = params(fact.key()).addValue("id", receipt.resourceId()).addValue("next", receipt.status().name())
                .addValue("expected", receipt.versionNo() - 1).addValue("at", Timestamp.from(receipt.occurredAt()));
        String actor = kind == Kind.MCP || kind == Kind.SKILL ? "updated_by_type='SYS_USER', updated_by_id=:actor"
                : "updated_by=:actor";
        int changed = jdbc.update("update " + table(kind) + " set status=:next, updated_at=:at, version_no=version_no+1, "
                + actor + " where id=:id and app_id=:app and tenant_id is not distinct from :tenant"
                + " and version_no=:expected and status<>:next", values);
        if (changed != 1) return false;
        values.addValue("operation", receipt.operationId()).addValue("action", receipt.action().name())
                .addValue("code", fact.code()).addValue("hash", fact.operation().hash()).addValue("reason", fact.reason())
                .addValue("versions", fact.counts().activeVersions()).addValue("aliases", fact.counts().aliases())
                .addValue("runs", fact.counts().runs()).addValue("trace", fact.traceId());
        return jdbc.update("""
                insert into agent_directory_action(id,app_id,tenant_id,operation_tenant_id,actor_type,actor_id,
                    resource_type,resource_id,resource_code,action_type,expected_version_no,result_version_no,
                    idempotency_key,request_hash,reason,active_versions,active_aliases,in_flight_runs,trace_id,occurred_at)
                values(:operation,:app,:tenant,:acting,'SYS_USER',:actor,:kind,:id,:code,:action,:expected,
                       :expected+1,:key,:hash,:reason,:versions,:aliases,:runs,:trace,:at)
                """, values) == 1;
    }

    private static MapSqlParameterSource params(MetadataOwner owner, Kind kind) {
        return new MapSqlParameterSource("app", owner.appId()).addValue("tenant", owner.tenantId(), Types.BIGINT)
                .addValue("kind", kind.name()).addValue("publication", kind.publication());
    }

    static MapSqlParameterSource params(Target target) {
        return params(target.owner(), target.kind()).addValue("id", target.id());
    }

    static MapSqlParameterSource params(Key key) {
        return params(key.owner(), key.kind()).addValue("acting", key.operatorTenant())
                .addValue("actor", key.actorId()).addValue("key", key.idempotencyKey());
    }

    static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Agent directory changes require a writable transaction");
        }
    }
}
