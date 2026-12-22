package io.saasforge.app.credential.httpprovider;

import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.ocr.port.OcrNativeCredentials.Selection;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static io.saasforge.app.credential.httpprovider.HttpProviderExecutions.denied;

@Component
final class NativeOcrProviderRegistrations {
    enum State { STAGED, ACTIVE, RETIRED }
    enum Action { REGISTER, BIND, GRANT, REVOKE, ACTIVATE }

    record Selected(NativeOcrProviderRegistration registration, Long bindingId) { }
    record Revision(Selected selected, State state, long version, boolean operator) {
        Selection identity() { return selected.registration().target().selection(); }
    }

    private static final String COLUMNS = """
            provider_id,revision,owner_scope,app_id,tenant_id,cloud_vendor,https_origin,region,project_id,options_digest,
            protocol_version,configuration_digest,binding_id,state,management_version,registered_by_id
            """;

    private final JdbcTemplate jdbc;

    NativeOcrProviderRegistrations(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Selected require(Target target, boolean lock) {
        if (target.selection() == null) throw denied();
        var result = find(target.selection(), false, lock)
                .filter(revision -> revision.state() == State.ACTIVE && revision.selected().registration().target().equals(target))
                .orElseThrow(HttpProviderExecutions::denied);
        return result.selected();
    }

    boolean adopted(CloudVendor vendor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from ocr_native_provider_registration where cloud_vendor=? and owner_scope='GLOBAL' and state='ACTIVE')
                """, Boolean.class, vendor.name()));
    }

    Optional<Revision> find(Selection selection, boolean write, boolean lock) {
        String locking = write ? " for update" : lock ? " for share" : "";
        return jdbc.query("select " + COLUMNS + """
                from ocr_native_provider_registration where provider_id=? and revision=? and owner_scope='GLOBAL'
                """ + locking, (row, index) -> revision(row), selection.id(), selection.revision()).stream().findFirst();
    }

    List<Revision> list() {
        return jdbc.query("select " + COLUMNS + """
                from ocr_native_provider_registration where owner_scope='GLOBAL'
                order by prepared_at desc,provider_id desc,revision desc limit 200
                """, (row, index) -> revision(row));
    }

    private static Revision revision(ResultSet row) throws SQLException {
        var scope = new CredentialScope(MetadataScope.valueOf(row.getString("owner_scope")),
                row.getObject("app_id", Long.class), row.getObject("tenant_id", Long.class));
        var target = new Target(CloudVendor.valueOf(row.getString("cloud_vendor")), URI.create(row.getString("https_origin")),
                row.getString("region"), row.getString("project_id"),
                new Selection(row.getLong("provider_id"), row.getLong("revision")), row.getString("options_digest"));
        var registration = new NativeOcrProviderRegistration(scope, target);
        if (!registration.protocolVersion().equals(row.getString("protocol_version"))
                || !registration.policy().securityConfigurationDigest().equals(row.getString("configuration_digest"))) throw denied();
        return new Revision(new Selected(registration, row.getObject("binding_id", Long.class)),
                State.valueOf(row.getString("state")), row.getLong("management_version"),
                row.getObject("registered_by_id", Long.class) != null);
    }

    void register(NativeOcrProviderRegistration registration, Long actor) {
        var target = registration.target();
        var key = target.selection();
        jdbc.update("""
                insert into ocr_native_provider_registration(provider_id,revision,owner_scope,cloud_vendor,https_origin,region,
                    project_id,options_digest,protocol_version,configuration_digest,state,prepared_at,prepared_execution_ref,registered_by_id)
                values (?,?,'GLOBAL',?,?,?,?,?,?,?,'STAGED',clock_timestamp(),?,?)
                """, key.id(), key.revision(), target.vendor().name(), target.origin().toString(), target.region(),
                target.projectId(), target.optionsDigest(), registration.protocolVersion(),
                registration.policy().securityConfigurationDigest(), "ocr-operator-registration:" + key.id(), actor);
        audit(key, 0, Action.REGISTER, actor, null, null);
    }

    boolean advance(Revision old, State state, Long bindingId, Action action, Long actor, Long appId) {
        var key = old.identity();
        long next = Math.addExact(old.version(), 1);
        if (jdbc.update("""
                update ocr_native_provider_registration set state=?,binding_id=?,management_version=?
                where provider_id=? and revision=? and owner_scope='GLOBAL' and management_version=?
                """, state.name(), bindingId, next, key.id(), key.revision(), old.version()) != 1) return false;
        audit(key, next, action, actor, appId, action == Action.BIND || action == Action.ACTIVATE ? bindingId : null);
        return true;
    }

    boolean grant(Selection key, Long appId, Long actor) {
        return jdbc.update("""
                insert into ocr_native_provider_app_grant(provider_id,provider_revision,app_id,granted_by_id,granted_at)
                select ?,?,id,?,clock_timestamp() from sys_app where id=? and status='ACTIVE'
                on conflict (provider_id,provider_revision,app_id) do update set revoked_by_id=null,revoked_at=null
                where ocr_native_provider_app_grant.revoked_at is not null
                """, key.id(), key.revision(), actor, appId) == 1;
    }

    boolean revoke(Selection key, Long appId, Long actor) {
        return jdbc.update("""
                update ocr_native_provider_app_grant set revoked_by_id=?,revoked_at=clock_timestamp()
                where provider_id=? and provider_revision=? and app_id=? and revoked_at is null
                """, actor, key.id(), key.revision(), appId) == 1;
    }

    List<Long> appIds(Selection key) {
        return jdbc.queryForList("""
                select g.app_id from ocr_native_provider_app_grant g join sys_app a on a.id=g.app_id
                where g.provider_id=? and g.provider_revision=? and g.revoked_at is null and a.status='ACTIVE' order by g.app_id
                """, Long.class, key.id(), key.revision());
    }

    void requireGrant(Selection key, Long tenantId, Long appId) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from ocr_native_provider_app_grant g
                    join sys_app a on a.id=g.app_id and a.status='ACTIVE'
                    join sys_tenant_app t on t.app_id=g.app_id and t.tenant_id=? and t.status='ACTIVE'
                    join sys_tenant n on n.id=t.tenant_id and n.status='ACTIVE'
                    where g.provider_id=? and g.provider_revision=? and g.app_id=? and g.revoked_at is null)
                """, Boolean.class, tenantId, key.id(), key.revision(), appId))) throw denied();
    }

    private void audit(Selection key, long version, Action action, Long actor, Long appId, Long bindingId) {
        jdbc.update("""
                insert into ocr_native_provider_management_action
                    (provider_id,provider_revision,management_version,action_type,actor_id,app_id,binding_id,occurred_at)
                values (?,?,?,?,?,?,?,clock_timestamp())
                """, key.id(), key.revision(), version, action.name(), actor, appId, bindingId);
    }
}
