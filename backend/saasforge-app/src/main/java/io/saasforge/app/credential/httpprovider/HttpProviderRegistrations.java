package io.saasforge.app.credential.httpprovider;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.ProviderHttpCredentials.Protocol;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.common.http.ProviderHttpCredentials.Route;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

@org.springframework.stereotype.Component
public final class HttpProviderRegistrations {
    public static final String TYPE = "HTTP_PROVIDER";
    public static final String PURPOSE = "PROVIDER_AUTHORIZATION";

    public record Registration(Route route, CredentialAuthenticationScheme scheme) {
        public Registration {
            if (scheme != CredentialAuthenticationScheme.API_KEY && scheme != CredentialAuthenticationScheme.BEARER) {
                throw new IllegalArgumentException("HTTP_PROVIDER_SCHEME_INVALID");
            }
        }

        public String purpose() {
            return route.protocol() == ProviderHttpCredentials.Protocol.MANAGED_FUNCTION_OPENAI
                    ? "MANAGED_FUNCTION_LOCAL_OPENAI" : PURPOSE;
        }

        public CredentialScope scope() {
            var owner = route.owner();
            return new CredentialScope(owner.scope(), owner.appId(), owner.tenantId());
        }

        public CredentialConsumerRef consumer() { return new CredentialConsumerRef(TYPE, route.id()); }

        public CredentialConsumerPolicy policy() {
            String endpoint = route.endpoint().toASCIIString();
            var target = "https".equals(route.endpoint().getScheme()) ? CredentialTarget.https(route.endpoint())
                    : new CredentialTarget(CredentialTarget.Kind.LOOPBACK_HTTP, Sha256Digests.framed(endpoint));
            return new CredentialConsumerPolicy(target, route.revision(),
                    Sha256Digests.framed(route.protocol().name(), route.code(), endpoint, scheme.name(),
                            route.protocol() == Protocol.OPENAI_COMPATIBLE_MODELS ? "GET" : "POST", "Authorization"));
        }

        public boolean matches(CredentialBinding binding) {
            return consumer().equals(binding.consumer()) && scope().equals(binding.scope()) && scope().equals(binding.consumerScope())
                    && purpose().equals(binding.purpose()) && scheme == binding.scheme() && policy().equals(binding.consumerPolicy())
                    && binding.fixedMaterialVersion() == null;
        }
    }

    private final JdbcTemplate jdbc;

    public HttpProviderRegistrations(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    boolean hasCutoverSource(long sourceId, Long bindingId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(
                    select 1 from credential_import_entry e join credential_adoption_batch b
                        on b.id=e.adoption_attempt_id and b.batch_code=e.adoption_batch_code
                    where b.batch_code=? and b.stage_version=? and b.state='CUTOVER'
                        and b.superseded_by_attempt_id is null and e.status='VERIFIED'
                        and e.source_kind=? and e.source_owner_scope='GLOBAL' and e.source_id=?
                        and e.source_origin='DEPLOYMENT_VARIABLE' and e.target_owner_scope='GLOBAL'
                        and e.target_consumer_type=? and e.target_consumer_id=e.source_id
                        and (cast(? as bigint) is null or e.target_binding_id=?))
                """, Boolean.class, TYPE, HttpProviderCutover.STAGE, TYPE, sourceId, TYPE, bindingId, bindingId));
    }

    public Optional<Registration> find(Long id, long revision) {
        return jdbc.query("""
                select * from http_provider_registration r where r.id=? and r.revision=? and not exists
                    (select 1 from http_provider_registration newer where newer.id=r.id and newer.revision>r.revision)
                """, HttpProviderRegistrations::registration, id, revision).stream().findFirst();
    }

    public Optional<Registration> findHistorical(Long id, long revision) {
        return jdbc.query("select * from http_provider_registration where id=? and revision=?",
                HttpProviderRegistrations::registration, id, revision).stream().findFirst();
    }

    public Optional<Registration> current(Long id) {
        return jdbc.query("select * from http_provider_registration where id=? order by revision desc limit 1",
                HttpProviderRegistrations::registration, id).stream().findFirst();
    }

    public List<Registration> list(CredentialScope owner) {
        return jdbc.query("""
                select distinct on (id) * from http_provider_registration
                where owner_scope=? and app_id is not distinct from cast(? as bigint)
                    and tenant_id is not distinct from cast(? as bigint) order by id, revision desc
                """, HttpProviderRegistrations::registration, owner.ownerScope().name(), owner.appId(), owner.tenantId());
    }

    void lockOwner(CredentialScope owner) {
        if (owner.ownerScope() == MetadataScope.GLOBAL) return;
        List<Long> current = owner.ownerScope() == MetadataScope.TENANT
                ? jdbc.queryForList("""
                    select t.id from sys_tenant t join sys_tenant_app g on g.tenant_id=t.id
                        join sys_app a on a.id=g.app_id
                    where t.id=? and a.id=? and t.status='ACTIVE' and a.status='ACTIVE' and g.status='ACTIVE'
                    for share of t,g,a
                    """, Long.class, owner.tenantId(), owner.appId())
                : jdbc.queryForList("select id from sys_app where id=? and status='ACTIVE' for share", Long.class, owner.appId());
        if (current.size() != 1) throw HttpProviderExecutions.denied();
    }

    public void lock(Long id) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rows -> { }, "managed-http-provider:" + id);
    }

    public void insert(Registration registration, Long userId, String executionRef) {
        var route = registration.route();
        jdbc.update("""
                insert into http_provider_registration
                    (id,revision,owner_scope,app_id,tenant_id,protocol,provider_code,endpoint,scheme,
                     created_at,created_by_type,created_by_id,creation_execution_ref)
                values (?,?,?,?,?,?,?,?,?,clock_timestamp(),?,?,?)
                """, route.id(), route.revision(), route.owner().scope().name(), route.owner().appId(), route.owner().tenantId(),
                route.protocol().name(), route.code(), route.endpoint().toASCIIString(), registration.scheme().name(),
                userId == null ? "SYSTEM" : "SYS_USER", userId, executionRef);
    }

    public Optional<Long> binding(Registration registration) {
        return jdbc.query("select binding_id from http_provider_credential_binding where provider_id=? and provider_revision=?",
                (row, index) -> row.getLong(1), registration.route().id(), registration.route().revision()).stream().findFirst();
    }

    public void attach(Registration registration, CredentialBinding binding) {
        if (!registration.matches(binding)) throw new IllegalArgumentException("HTTP_PROVIDER_BINDING_INVALID");
        jdbc.update("insert into http_provider_credential_binding(provider_id,provider_revision,binding_id) values (?,?,?)",
                registration.route().id(), registration.route().revision(), binding.id());
    }

    public boolean detach(CredentialBinding binding) {
        return jdbc.update("delete from http_provider_credential_binding where provider_id=? and provider_revision=? and binding_id=?",
                binding.consumer().id(), binding.consumerPolicy().revision(), binding.id()) == 1;
    }

    public void retireStagedRegistration(CredentialBinding binding) {
        jdbc.update("""
                delete from http_provider_registration r where r.id=? and r.revision=? and r.created_by_type='SYSTEM'
                    and r.creation_execution_ref=?
                    and not exists(select 1 from http_provider_credential_binding b where b.provider_id=r.id and b.provider_revision=r.revision)
                    and not exists(select 1 from http_provider_dispatch d where d.provider_id=r.id and d.provider_revision=r.revision)
                """, binding.consumer().id(), binding.consumerPolicy().revision(), binding.boundBy().executionReference());
    }

    private static Registration registration(ResultSet row, int index) throws SQLException {
        return new Registration(new Route(row.getLong("id"), row.getLong("revision"),
                new MetadataOwner(MetadataScope.valueOf(row.getString("owner_scope")), row.getObject("app_id", Long.class),
                        row.getObject("tenant_id", Long.class)), Protocol.valueOf(row.getString("protocol")),
                row.getString("provider_code"), URI.create(row.getString("endpoint"))),
                CredentialAuthenticationScheme.valueOf(row.getString("scheme")));
    }
}
