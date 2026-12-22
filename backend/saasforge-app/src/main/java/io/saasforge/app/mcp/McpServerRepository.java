package io.saasforge.app.mcp;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

final class McpServerRepository {
    private static final String FIELDS = """
            select s.*, array(select t.tool_name from mcp_server_tool t
                where t.app_id=s.app_id and t.tenant_id=s.tenant_id and t.server_id=s.id
                order by t.tool_name) as tool_names
            from mcp_server s
            """;
    private static final String OWNER = " where s.app_id=? and s.tenant_id=? and s.metadata_scope='TENANT'";
    private static final String SELECT_TOOL = """
             and exists (select 1 from mcp_server_tool t where t.tenant_id=s.tenant_id
                 and t.app_id=s.app_id and t.tool_name=? and t.server_id=s.id)
            """;
    private static final RowMapper<McpServerDefinition> SERVER = (rs, row) -> new McpServerDefinition(
            rs.getLong("id"), MetadataOwner.tenant(rs.getLong("app_id"), rs.getLong("tenant_id")),
            rs.getString("server_code"), new McpServerDefinition.Settings(rs.getString("server_name"),
                    rs.getString("description"), rs.getBoolean("enabled"),
                    Arrays.asList((String[]) rs.getArray("tool_names").getArray())),
            rs.getLong("version_no"), rs.getLong("created_by"), rs.getTimestamp("created_at").toInstant(),
            rs.getLong("updated_by"), rs.getTimestamp("updated_at").toInstant());

    private final JdbcTemplate jdbc;

    McpServerRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<McpServerDefinition> findEnabled(MetadataOwner owner, String code) {
        owner.requireSupported(Set.of(MetadataScope.TENANT));
        return jdbc.query(FIELDS + OWNER + " and s.server_code=? and s.enabled",
                SERVER, owner.appId(), owner.tenantId(), code).stream().findFirst();
    }

    Optional<McpServerDefinition> findById(MetadataOwner owner, Long id) {
        owner.requireSupported(Set.of(MetadataScope.TENANT));
        return jdbc.query(FIELDS + OWNER + " and s.id=?", SERVER, owner.appId(), owner.tenantId(), id)
                .stream().findFirst();
    }

    PageResult<McpServerDefinition> list(MetadataOwner owner, String toolName, PageRequest page) {
        owner.requireSupported(Set.of(MetadataScope.TENANT));
        String criteria = OWNER;
        List<Object> values = new ArrayList<>(List.of(owner.appId(), owner.tenantId()));
        if (toolName != null) {
            criteria += SELECT_TOOL;
            values.add(toolName);
        }
        long total = jdbc.queryForObject("select count(*) from mcp_server s" + criteria, Long.class, values.toArray());
        values.add(page.pageSize());
        values.add(page.offset());
        var items = jdbc.query(FIELDS + criteria + " order by s.server_code limit ? offset ?", SERVER, values.toArray());
        return PageResult.of(items, total, page);
    }

    boolean lockActiveOwner(MetadataOwner owner) {
        owner.requireSupported(Set.of(MetadataScope.TENANT));
        // Match the tenant deletion guard's lock and keep the app installation active through the write.
        return active("select id from sys_tenant where id=? and status='ACTIVE' for share", owner.tenantId())
                && active("select id from sys_app where id=? and status='ACTIVE' for share", owner.appId())
                && active("select id from sys_tenant_app where app_id=? and tenant_id=? and status='ACTIVE' for share",
                        owner.appId(), owner.tenantId());
    }

    private boolean active(String sql, Object... values) {
        return !jdbc.queryForList(sql, Long.class, values).isEmpty();
    }

    boolean insert(McpServerDefinition server) {
        var settings = server.settings();
        var owner = server.owner().requireSupported(Set.of(MetadataScope.TENANT));
        int inserted = jdbc.update("""
                insert into mcp_server (id,metadata_scope,app_id,tenant_id,server_code,server_name,description,enabled,
                    version_no,created_by,created_at,updated_by,updated_at)
                values (?,'TENANT',?,?,?,?,?,?,?,?,?,?,?)
                on conflict (app_id,tenant_id,server_code) do nothing
                """, server.id(), owner.appId(), owner.tenantId(), server.code(), settings.name(), settings.description(),
                settings.enabled(), server.version(), server.createdBy(), Timestamp.from(server.createdAt()),
                server.updatedBy(), Timestamp.from(server.updatedAt()));
        if (inserted == 1) {
            insertTools(owner, server.id(), settings.toolNames());
        }
        return inserted == 1;
    }

    boolean update(MetadataOwner owner, Long serverId, long expectedVersion, McpServerDefinition.Settings settings,
                   Long actor, Instant now) {
        owner.requireSupported(Set.of(MetadataScope.TENANT));
        int updated = jdbc.update("""
                update mcp_server set server_name=?,description=?,enabled=?,version_no=version_no+1,updated_by=?,updated_at=?
                where app_id=? and tenant_id=? and metadata_scope='TENANT' and id=? and version_no=?
                """, settings.name(), settings.description(), settings.enabled(), actor, Timestamp.from(now),
                owner.appId(), owner.tenantId(), serverId, expectedVersion);
        if (updated == 1) {
            deleteTools(owner, serverId);
            insertTools(owner, serverId, settings.toolNames());
        }
        return updated == 1;
    }

    boolean delete(MetadataOwner owner, Long serverId, long expectedVersion) {
        owner.requireSupported(Set.of(MetadataScope.TENANT));
        var locked = jdbc.queryForList("""
                select id from mcp_server where app_id=? and tenant_id=? and metadata_scope='TENANT'
                    and id=? and version_no=? and not enabled for update
                """, Long.class, owner.appId(), owner.tenantId(), serverId, expectedVersion);
        if (locked.isEmpty()) {
            return false;
        }
        deleteTools(owner, serverId);
        jdbc.update("delete from mcp_server where app_id=? and tenant_id=? and metadata_scope='TENANT' and id=?",
                owner.appId(), owner.tenantId(), serverId);
        return true;
    }

    void recordAction(McpServerDefinition server, McpServerDefinition.Action action) {
        var owner = server.owner().requireSupported(Set.of(MetadataScope.TENANT));
        jdbc.update("""
                insert into mcp_server_action(id,app_id,tenant_id,server_id,server_code,version_no,action,
                    enabled,tool_names,actor_id,occurred_at) values (?,?,?,?,?,?,?,?,?,?,?)
                """, MybatisPlusIdGenerator.nextId(), owner.appId(), owner.tenantId(), server.id(), server.code(),
                server.version(), action.name(), server.settings().enabled(), server.settings().toolNames().toArray(String[]::new),
                server.updatedBy(), Timestamp.from(server.updatedAt()));
    }

    private void deleteTools(MetadataOwner owner, Long serverId) {
        jdbc.update("delete from mcp_server_tool where app_id=? and tenant_id=? and server_id=?",
                owner.appId(), owner.tenantId(), serverId);
    }

    private void insertTools(MetadataOwner owner, Long serverId, List<String> names) {
        if (!names.isEmpty()) {
            jdbc.batchUpdate("insert into mcp_server_tool(id,app_id,tenant_id,server_id,tool_name) values (?,?,?,?,?)",
                    names.stream().map(name -> new Object[]{MybatisPlusIdGenerator.nextId(), owner.appId(),
                            owner.tenantId(), serverId, name}).toList());
        }
    }
}
