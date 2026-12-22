package io.saasforge.app.im.security;

import io.saasforge.im.core.ImScope;
import org.springframework.jdbc.core.JdbcTemplate;

/** Resolves the current IAM relationship for the exact persisted or authenticated IM scope. */
public final class JdbcImScopeAuthority {
    private final JdbcTemplate jdbc;

    public JdbcImScopeAuthority(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean isActive(ImScope scope) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from sys_tenant_app grant_row
                    join sys_tenant tenant on tenant.id=grant_row.tenant_id and tenant.status='ACTIVE'
                    join sys_app app on app.id=grant_row.app_id and app.status='ACTIVE'
                    where grant_row.tenant_id=? and grant_row.app_id=? and grant_row.status='ACTIVE')
                """, Boolean.class, scope.tenantId(), scope.sourceAppId()));
    }
}
