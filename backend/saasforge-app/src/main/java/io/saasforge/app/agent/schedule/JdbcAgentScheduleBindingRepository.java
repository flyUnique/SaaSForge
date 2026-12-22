package io.saasforge.app.agent.schedule;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class JdbcAgentScheduleBindingRepository implements AgentScheduleBindingRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public JdbcAgentScheduleBindingRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc must not be null");
        this.json = Objects.requireNonNull(json, "json must not be null");
    }

    @Override
    public void insert(AgentScheduleBinding binding) {
        // Disabled plans can reserve a future alias name. Serialize with removal of
        // the exact definition and any existing alias without activating either.
        var scope = binding.scope();
        if (jdbc.queryForList("""
                select d.id, (select a.id from agent_alias a
                              where a.app_id=d.app_id and a.tenant_id is not distinct from d.tenant_id
                                and a.definition_id=d.id and a.alias_code=? for share) as alias_id
                from agent_definition d
                where d.app_id=? and (d.tenant_id is null or d.tenant_id=?) and d.id=? for share of d
                """, binding.aliasName(), scope.sourceAppId(), scope.tenantId(), binding.definitionId()).isEmpty()) {
            throw new io.saasforge.agent.core.scope.AgentMetadataNotFoundException("agent definition not found");
        }
        AgentRunIdentitySnapshot identity = binding.identitySnapshot();
        AgentStoredPayload input = binding.storedInput();
        jdbc.update("""
                insert into agent_schedule_binding (
                    id, app_id, tenant_id, schedule_id, definition_id, alias_name,
                    input_payload, input_digest,
                    safe_summary, app_code, app_name, app_version, principal_type, principal_id,
                    authentication_method, session_id, trace_id, role_digest, permission_digest,
                    data_scope_digest, org_context_digest, created_by_type, created_by_id,
                    updated_by_type, updated_by_id, created_at, updated_at, version_no
                ) values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                binding.id(), binding.scope().sourceAppId(), binding.scope().tenantId(), binding.scheduleId(),
                binding.definitionId(), binding.aliasName(), input.payload(), input.digest(),
                write(binding.safeSummary()), identity.appCode(),
                identity.appName(), identity.appVersion(), identity.principalType().name(), identity.principalId(),
                identity.authenticationMethod().name(), identity.sessionId(), identity.traceId(), identity.roleDigest(),
                identity.permissionDigest(), identity.dataScopeDigest(), identity.orgContextDigest(),
                binding.createdByType().name(), binding.createdById(), binding.updatedByType().name(),
                binding.updatedById(), Timestamp.from(binding.createdAt()), Timestamp.from(binding.updatedAt()),
                binding.versionNo()
        );
    }

    @Override
    public Optional<AgentScheduleBinding> findById(AgentRuntimeScope scope, Long bindingId) {
        List<AgentScheduleBinding> rows = jdbc.query(selectSql() + " where app_id=? and tenant_id=? and id=?",
                this::map, scope.sourceAppId(), scope.tenantId(), bindingId);
        return rows.stream().findFirst();
    }

    @Override
    public List<AgentScheduleBinding> listByDefinition(AgentRuntimeScope scope, Long definitionId) {
        return List.copyOf(jdbc.query(selectSql()
                        + " where app_id=? and tenant_id=? and definition_id=? order by id desc limit 200",
                this::map, scope.sourceAppId(), scope.tenantId(), definitionId));
    }

    private AgentScheduleBinding map(ResultSet row, int index) throws SQLException {
        Long appId = row.getLong("app_id");
        Long tenantId = row.getLong("tenant_id");
        AgentRuntimeScope scope = new AgentRuntimeScope(tenantId, appId);
        AgentRunIdentitySnapshot identity = new AgentRunIdentitySnapshot(
                appId, row.getString("app_code"), row.getString("app_name"), row.getLong("app_version"), tenantId,
                PrincipalType.valueOf(row.getString("principal_type")), row.getLong("principal_id"),
                AuthenticationMethod.valueOf(row.getString("authentication_method")), row.getLong("session_id"),
                row.getString("trace_id"), row.getString("role_digest"), row.getString("permission_digest"),
                row.getString("data_scope_digest"), row.getString("org_context_digest")
        );
        return new AgentScheduleBinding(
                row.getLong("id"), scope, row.getLong("schedule_id"), row.getLong("definition_id"),
                row.getString("alias_name"),
                new AgentStoredPayload(row.getString("input_payload"), row.getString("input_digest")),
                read(row.getString("safe_summary")), identity,
                PrincipalType.valueOf(row.getString("created_by_type")), nullableLong(row, "created_by_id"),
                PrincipalType.valueOf(row.getString("updated_by_type")), nullableLong(row, "updated_by_id"),
                row.getTimestamp("created_at").toInstant(), row.getTimestamp("updated_at").toInstant(),
                row.getLong("version_no")
        );
    }

    private static String selectSql() {
        return """
                select id, app_id, tenant_id, schedule_id, definition_id, alias_name,
                       input_payload, input_digest,
                       safe_summary::text as safe_summary, app_code, app_name, app_version, principal_type,
                       principal_id, authentication_method, session_id, trace_id, role_digest, permission_digest,
                       data_scope_digest, org_context_digest, created_by_type, created_by_id, updated_by_type,
                       updated_by_id, created_at, updated_at, version_no
                from agent_schedule_binding
                """;
    }

    private JsonNode read(String value) {
        try {
            return json.readTree(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("invalid Agent schedule summary", exception);
        }
    }

    private String write(JsonNode value) {
        try {
            return json.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("invalid Agent schedule summary", exception);
        }
    }

    private static Long nullableLong(ResultSet row, String column) throws SQLException {
        long value = row.getLong(column);
        return row.wasNull() ? null : value;
    }
}
