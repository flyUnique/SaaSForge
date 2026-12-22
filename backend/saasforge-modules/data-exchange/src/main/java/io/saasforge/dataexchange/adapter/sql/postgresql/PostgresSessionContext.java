package io.saasforge.dataexchange.adapter.sql.postgresql;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

public final class PostgresSessionContext {

    private static final java.util.Map<String, String> APPROVED_SQL = java.util.Map.of(
            "app.tenant_id", "select set_config('app.tenant_id', ?, true)",
            "app.principal_id", "select set_config('app.principal_id', ?, true)",
            "app.org_ids", "select set_config('app.org_ids', ?, true)",
            "app.position_ids", "select set_config('app.position_ids', ?, true)",
            "app.data_scope_grants", "select set_config('app.data_scope_grants', ?, true)"
    );

    public void setTenant(Connection connection, Long tenantId) throws SQLException {
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        set(connection, "app.tenant_id", tenantId.toString());
    }

    public void set(Connection connection, String key, String value) throws SQLException {
        java.util.Objects.requireNonNull(connection, "connection must not be null");
        String sql = APPROVED_SQL.get(key);
        if (sql == null) {
            throw new IllegalArgumentException("PostgreSQL session key is not approved");
        }
        java.util.Objects.requireNonNull(value, "value must not be null");
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, value);
            statement.execute();
        }
    }

    public static java.util.Set<String> approvedKeys() {
        return APPROVED_SQL.keySet();
    }
}
