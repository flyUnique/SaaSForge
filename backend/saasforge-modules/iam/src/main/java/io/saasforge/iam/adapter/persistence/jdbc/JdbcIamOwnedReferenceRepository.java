package io.saasforge.iam.adapter.persistence.jdbc;

import io.saasforge.iam.port.IamOwnedReferenceRepository;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/** Reads only native IAM tables, using an exact enabled App/TENANT relation and bounded SQL. */
public final class JdbcIamOwnedReferenceRepository implements IamOwnedReferenceRepository {
    private final JdbcTemplate jdbc;
    public JdbcIamOwnedReferenceRepository(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }
    @Override public Page page(Query query) {
        var rows = jdbc.query(select(query.kind()) + " and position(lower(?) in lower(r.code || ' ' || r.label)) > 0 order by r.id limit ? offset ?",
                JdbcIamOwnedReferenceRepository::row, query.owner().tenantId(), query.owner().appId(), query.search(), query.limit() + 1, query.offset());
        boolean more = rows.size() > query.limit();
        return new Page(more ? rows.subList(0, query.limit()) : rows, more ? Math.addExact(query.offset(), query.limit()) : null);
    }
    @Override public Optional<Reference> find(NativeMetadataOwner owner, Kind kind, Long id) {
        new Query(owner, kind, 0, 1, "");
        if (id == null || id <= 0) return Optional.empty();
        var rows = jdbc.query(select(kind) + " and r.id=? limit 2", JdbcIamOwnedReferenceRepository::row, owner.tenantId(), owner.appId(), id);
        if (rows.size() > 1) throw new IllegalStateException("IAM_OWNED_REFERENCE_AMBIGUOUS");
        return rows.stream().findFirst();
    }
    private static String select(Kind kind) {
        String source = switch (kind) {
            case USER -> """
                    select u.id, ut.tenant_id, u.username as code, u.display_name as label, u.updated_at as modified_at, ut.updated_at as membership_modified_at
                    from sys_user u join sys_user_tenant ut on ut.user_id=u.id and ut.status='ACTIVE'
                    where u.status='ACTIVE' and u.user_type='INTERNAL'
                    """;
            case ROLE -> """
                    select id, tenant_id, role_code as code, role_name as label, updated_at as modified_at, updated_at as membership_modified_at
                    from sys_role where status='ACTIVE' and user_type='INTERNAL'
                    """;
            case ORGANIZATION -> """
                    select id, tenant_id, org_code as code, org_name as label, updated_at as modified_at, updated_at as membership_modified_at
                    from sys_org_unit where status='ACTIVE'
                    """;
        };
        return "select r.*, ta.version_no as app_revision from (" + source + ") r "
                + "join sys_tenant t on t.id=r.tenant_id and t.status='ACTIVE' "
                + "join sys_tenant_app ta on ta.tenant_id=t.id and ta.status='ACTIVE' "
                + "join sys_app a on a.id=ta.app_id and a.status='ACTIVE' where r.tenant_id=? and ta.app_id=?";
    }
    private static Reference row(ResultSet rs, int index) throws SQLException {
        return new Reference(rs.getLong("id"), rs.getString("code"), rs.getString("label"), rs.getTimestamp("modified_at").toInstant(),
                rs.getTimestamp("membership_modified_at").toInstant(), rs.getLong("app_revision"));
    }
}
