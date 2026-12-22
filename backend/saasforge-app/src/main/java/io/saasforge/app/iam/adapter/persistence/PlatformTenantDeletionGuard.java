package io.saasforge.app.iam.adapter.persistence;

import io.saasforge.iam.application.IamTenantManagementException;
import io.saasforge.iam.port.IamTenantDeletionGuard;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Platform-owned data admission for the explicit tenant deletion operation only. */
public final class PlatformTenantDeletionGuard implements IamTenantDeletionGuard {
    private static final Set<String> PLATFORM_TABLES = platformTables();
    private static final Set<String> DELETED_TENANT_TABLES = Set.of(
            "sys_org_member", "sys_org_unit", "sys_user_role", "sys_role",
            "sys_role_permission", "sys_role_data_scope", "sys_user_tenant", "sys_tenant_app", "mcp_server_action");
    private static final String TENANT_COLUMNS = """
            select c.relname as table_name, format('%I.%I', n.nspname, c.relname) as table_sql,
                   quote_ident(a.attname) as column_sql
            from pg_catalog.pg_class c
            join pg_catalog.pg_namespace n on n.oid = c.relnamespace
            join pg_catalog.pg_attribute a on a.attrelid = c.oid
            where n.nspname = current_schema() and c.relkind in ('r', 'p')
              and a.attnum > 0 and not a.attisdropped and a.atttypid = 'bigint'::regtype
              and a.attname in ('tenant_id', 'owner_tenant_id', 'operation_tenant_id', 'entry_tenant_id',
                  'file_tenant_id', 'storage_tenant_id', 'parent_tenant_id', 'dependency_tenant_id',
                  'agent_release_tenant_id', 'release_tenant_id', 'skill_release_tenant_id', 'capability_tenant_id',
                  'consumer_tenant_id', 'execution_tenant_id', 'target_tenant_id')
            order by c.relname, a.attnum
            """;

    private final JdbcTemplate jdbc;

    public PlatformTenantDeletionGuard(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc must not be null");
    }

    @Override
    public void removeDisposableData(Long tenantId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Tenant deletion requires the owning application transaction");
        }
        jdbc.update("delete from mcp_server_action where tenant_id = ?", tenantId);
    }

    @Override
    public void requireDeletable(Long tenantId) {
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Tenant deletion requires the owning application transaction");
        }
        // Serializes deletion; writers must explicitly participate in the same lock protocol.
        if (jdbc.queryForList("select id from sys_tenant where id = ? for update", Long.class, tenantId).isEmpty()) {
            throw IamTenantManagementException.notFound(tenantId);
        }
        Map<String, List<String>> tables = new LinkedHashMap<>();
        jdbc.query(TENANT_COLUMNS, row -> {
            String tableName = row.getString("table_name");
            if (PLATFORM_TABLES.contains(tableName) && !DELETED_TENANT_TABLES.contains(tableName)) {
                tables.computeIfAbsent(row.getString("table_sql"), ignored -> new ArrayList<>())
                        .add(row.getString("column_sql"));
            }
        });
        if (tables.isEmpty()) return;
        List<Long> values = new ArrayList<>();
        List<String> queries = new ArrayList<>();
        tables.forEach((table, columns) -> {
            List<String> predicates = new ArrayList<>();
            for (String column : columns) {
                predicates.add(column + " = ?");
                values.add(tenantId);
            }
            queries.add("select 1 from " + table + " where " + String.join(" or ", predicates));
        });
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (" + String.join(" union all ", queries) + ")", Boolean.class, values.toArray()))) {
            throw IamTenantManagementException.inUse(tenantId);
        }
    }

    private static Set<String> platformTables() {
        try (var input = new ClassPathResource("db/platform-owned-tables.txt").getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException failure) {
            throw new UncheckedIOException("Platform table ownership catalog is unavailable", failure);
        }
    }
}
