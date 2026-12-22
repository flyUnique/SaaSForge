package io.saasforge.agent.adapter.persistence.directory;

import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryItem;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.agent.core.directory.AgentLifecycle.Action;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleDependency;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleReceipt;
import io.saasforge.agent.core.directory.AgentLifecycle.State;
import io.saasforge.agent.core.directory.AgentLifecycle.Subject;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleVersion;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Key;
import io.saasforge.agent.port.metadata.AgentLifecycleRepository;
import io.saasforge.agent.port.metadata.AgentMcpBindingHistory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static io.saasforge.agent.adapter.persistence.directory.JdbcAgentDirectoryRepository.params;
import static io.saasforge.agent.adapter.persistence.directory.JdbcAgentDirectoryRepository.requireTransaction;
import static io.saasforge.agent.adapter.persistence.directory.JdbcAgentDirectoryRepository.table;

public final class JdbcAgentLifecycleRepository implements AgentLifecycleRepository {
    private final NamedParameterJdbcTemplate jdbc;
    private final AgentMcpBindingHistory credentials;

    public JdbcAgentLifecycleRepository(JdbcTemplate jdbc, AgentMcpBindingHistory credentials) {
        this.jdbc = new NamedParameterJdbcTemplate(jdbc);
        this.credentials = credentials;
    }

    private static String selectVersions(Kind kind) {
        String sql = switch (kind) {
            case DEFINITION -> """
                    select id,release_no,status,version_no,null::text,content_hash from agent_release
                    where definition_id=:id
                    """;
            case CAPABILITY -> """
                    select id,capability_version,status,version_no,execution_target,content_hash from agent_capability_version
                    where capability_id=:id
                    """;
            default -> throw new IllegalArgumentException("Directory has no versions");
        };
        return sql + " and app_id=:app and tenant_id is not distinct from :tenant";
    }

    private static LifecycleVersion version(ResultSet rs, int index) throws SQLException {
        return new LifecycleVersion(rs.getLong(1), rs.getInt(2), State.valueOf(rs.getString(3)), rs.getLong(4),
                rs.getString(5) == null ? null : AgentCapabilityExecutionTarget.valueOf(rs.getString(5)), rs.getString(6));
    }

    @Override
    public List<LifecycleVersion> versions(Target target, long afterId, int limit) {
        return jdbc.query(selectVersions(target.kind()) + " and id>:after order by id limit :limit",
                params(target).addValue("after", afterId).addValue("limit", limit), JdbcAgentLifecycleRepository::version);
    }

    @Override
    public Optional<LifecycleVersion> version(Target target, Long versionId, boolean lock) {
        if (lock) requireTransaction();
        return jdbc.query(selectVersions(target.kind()) + " and id=:version" + (lock ? " for update" : ""),
                params(target).addValue("version", versionId), JdbcAgentLifecycleRepository::version).stream().findFirst();
    }

    private MapSqlParameterSource coordinates(Subject subject, DirectoryItem directory, MapSqlParameterSource values) {
        Target target = subject.target();
        return values.addValue("id", target.id()).addValue("version", subject.versionId(), Types.BIGINT)
                .addValue("code", directory.code()).addValue("definition", directory.definitionId(), Types.BIGINT)
                .addValue("release", directory.releaseId(), Types.BIGINT).addValue("abandon", subject.action() == Action.ABANDON)
                .addValue("credentials", target.kind() == Kind.MCP && credentials.hasHistory(target.owner(), target.id()));
    }

    @Override
    public Page impact(Subject subject, DirectoryItem directory, Visibility access, int pageNo, int pageSize) {
        var values = coordinates(subject, directory, params(subject.target()))
                .addValue("acting", access.tenantId()).addValue("actor", access.actorId())
                .addValue("definitions", access.definitions()).addValue("skills", access.skills())
                .addValue("runs", access.runs()).addValue("approvals", access.approvals())
                .addValue("capabilities", access.capabilities()).addValue("policies", access.policies())
                .addValue("installations", access.installations()).addValue("limit", pageSize)
                .addValue("offset", (pageNo - 1L) * pageSize);
        return jdbc.query(AgentLifecycleImpacts.page(subject), values, rs -> {
            if (!rs.next()) throw new IllegalStateException("Missing lifecycle summary");
            var items = new ArrayList<LifecycleDependency>();
            boolean blocked = rs.getBoolean("blocked");
            boolean hidden = rs.getBoolean("hidden");
            long total = rs.getLong("total");
            long blocking = rs.getLong("blocking_total");
            long inFlight = rs.getLong("in_flight_total");
            do {
                if (rs.getString("kind") != null) {
                    items.add(new LifecycleDependency(rs.getString("kind"), rs.getLong("id"), rs.getString("status"),
                            rs.getBoolean("direct"), rs.getBoolean("blocking"), rs.getBoolean("in_flight")));
                }
            } while (rs.next());
            return new Page(blocked, hidden, total, blocking, inFlight, List.copyOf(items));
        });
    }

    @Override
    public Optional<Record> operation(Key key) {
        return jdbc.query("""
                select id,action_type,resource_id,version_id,result_status,result_version_no,occurred_at,request_hash
                  from agent_lifecycle_action
                 where app_id=:app and tenant_id is not distinct from :tenant and resource_type=:kind
                   and operation_tenant_id=:acting and actor_type='SYS_USER' and actor_id=:actor and idempotency_key=:key
                """, params(key), (rs, i) -> new Record(new LifecycleReceipt(rs.getLong(1), key.idempotencyKey(),
                        Action.valueOf(rs.getString(2)), key.owner().scope(), key.kind(), rs.getLong(3),
                        rs.getObject(4, Long.class), State.valueOf(rs.getString(5)), rs.getLong(6),
                        rs.getTimestamp(7).toInstant()), rs.getString(8))).stream().findFirst();
    }

    @Override
    public Transition transition(Fact fact) {
        requireTransaction();
        var result = fact.operation().receipt();
        var kind = fact.key().kind();
        var target = new Target(fact.key().owner(), kind, result.resourceId());
        var subject = new Subject(target, result.versionId(), result.action());
        var values = coordinates(subject, fact.directory(), params(fact.key()))
                .addValue("requireUnused", result.action().blockedBy(true)).addValue("expected", result.versionNo() - 1)
                .addValue("operation", result.operationId()).addValue("action", result.action().name())
                .addValue("result", result.status().name()).addValue("hash", fact.operation().hash())
                .addValue("reason", fact.reason()).addValue("trace", fact.traceId())
                .addValue("at", Timestamp.from(result.occurredAt()));
        String sql = switch (result.action()) {
            case UNBIND, DELETE -> "delete from " + table(kind)
                    + " where id=:id and app_id=:app and tenant_id is not distinct from :tenant and version_no=:expected"
                    + (kind == Kind.ALIAS ? " and status='DISABLED'" : "");
            case ABANDON, RETIRE, SECURITY_RETIRE -> versionTransition(kind, result.action());
        };
        return jdbc.queryForObject(AgentLifecycleImpacts.transition(subject, sql), values, (rs, i) -> {
            if (rs.getBoolean("blocked")) return Transition.BLOCKED;
            return rs.getBoolean("applied") ? Transition.APPLIED : Transition.STALE;
        });
    }

    private static String versionTransition(Kind kind, Action action) {
        boolean agent = kind == Kind.DEFINITION;
        boolean abandon = action == Action.ABANDON;
        String facts = ", retired_by=:actor, retired_at=:at";
        if (abandon) {
            facts = agent ? ", abandoned_by_type='SYS_USER', abandoned_by_id=:actor, abandoned_at=:at,"
                    + " abandonment_reference='agent-lifecycle:' || cast(:operation as text)" : "";
        }
        return "update " + (agent ? "agent_release" : "agent_capability_version")
                + " set status=:result, updated_at=:at, version_no=version_no+1" + facts
                + " where app_id=:app and tenant_id is not distinct from :tenant and id=:version"
                + " and " + (agent ? "definition_id" : "capability_id") + "=:id and version_no=:expected"
                + (abandon ? " and status='STAGED'" : " and status='ACTIVE'");
    }
}
