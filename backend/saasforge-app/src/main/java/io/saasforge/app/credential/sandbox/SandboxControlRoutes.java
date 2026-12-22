package io.saasforge.app.credential.sandbox;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.core.metadata.SandboxConfigurationJson;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.e2b.E2bProviderBindingCodec;
import io.saasforge.sandbox.e2b.E2bSandboxProperties;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec;
import io.saasforge.sandbox.opensandbox.OpenSandboxSandboxProvider;
import io.saasforge.sandbox.port.SandboxProviderCredentialPort.Target;
import io.saasforge.sandbox.provider.SandboxProviderReceipt;
import io.saasforge.sandbox.provider.SandboxRouteConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class SandboxControlRoutes {
    public static final String TYPE = "SANDBOX_CONTROL";
    public static final String PURPOSE = "PROVIDER_CONTROL";
    public static final String STAGE = "20261110092138";

    public static final String ELIGIBLE_INSTANCE = """
            (i.status not in ('TERMINATED','FAILED') or exists (
                select 1 from sandbox_operation o where o.sandbox_id=i.id and o.tenant_id=i.tenant_id
                    and o.source_app_id=i.source_app_id and o.status in ('PENDING','IN_FLIGHT','ACCEPTED','UNKNOWN')))
            """;
    public static final String PIN_MATCH = """
            i.provider_code=r.provider_code and i.protocol_version=r.protocol_version
            and i.provider_route_digest=r.route_digest and (i.provider_route_snapshot - 'executionPolicy')=r.route_snapshot
            and i.template_digest=r.template_digest
            and ((r.metadata_scope='APP' and i.source_app_id=r.app_id)
                 or (r.metadata_scope='GLOBAL' and r.app_id is null))
            """;
    private static final String ROUTES = """
            select r.id,r.metadata_scope,r.app_id,r.code,r.route_version,r.provider_code,
                   r.protocol_version,r.route_digest,r.template_digest,r.route_snapshot::text,r.enabled
            from sandbox_provider_route r where
            """;
    private static final String SLOTS = """
            select id, route_id, scope, app_id, provider_code, protocol_version, route_digest, template_digest,
                   credential_ref, endpoint, target_selector, credential_id, binding_id,
                   candidate_tenant_id, candidate_actor_id, candidate_session_id, candidate_expires_at
            from sandbox_provider_credential where
            """;

    private final JdbcTemplate jdbc;
    private final E2bProviderBindingCodec e2b;

    public SandboxControlRoutes(JdbcTemplate jdbc, boolean allowInsecureE2b) {
        this.jdbc = jdbc;
        var properties = new E2bSandboxProperties();
        properties.setAllowInsecureHttpForTests(allowInsecureE2b);
        this.e2b = new E2bProviderBindingCodec(JsonContractSupport.strictMapper(), properties);
    }

    public static boolean managed(String provider) {
        return "e2b".equals(provider) || "opensandbox".equals(provider);
    }

    public static CredentialScope owner(MetadataScope scope, Long appId) {
        return switch (scope) {
            case APP -> CredentialScope.app(appId);
            case GLOBAL -> {
                if (appId != null) throw new IllegalArgumentException("GLOBAL Sandbox route has an App");
                yield CredentialScope.global();
            }
            default -> throw new IllegalArgumentException("Invalid Sandbox route scope");
        };
    }

    public Selection selection(String provider, String snapshot) {
        return switch (provider) {
            case "e2b" -> {
                var route = e2b.validatedRoute(snapshot);
                yield new Selection(route.apiKeyReference(),
                        E2bProviderBindingCodec.controlTarget(route.controlBaseUri(), route.templateId()));
            }
            case "opensandbox" -> {
                var route = OpenSandboxProviderBindingCodec.validateRoute(
                        SandboxRouteConfiguration.parse(snapshot, OpenSandboxSandboxProvider.ROUTE_FIELDS, true));
                yield new Selection(route.credentialReference(), OpenSandboxProviderBindingCodec.controlTarget(route.apiBaseUri(),
                        route.runtimeProfile(), route.runtimeImageDigest(), route.runtimePort(), route.namespace()));
            }
            default -> throw new IllegalArgumentException("Unsupported Sandbox credential provider");
        };
    }

    public Optional<Route> route(CredentialScope owner, Long routeId, boolean lock) {
        return single(jdbc.query(ROUTES + " r.metadata_scope=? and r.app_id is not distinct from cast(? as bigint) and r.id=?"
                + lock(lock), SandboxControlRoutes::route, owner.ownerScope().name(), owner.appId(), routeId));
    }

    Optional<Route> pinned(Long sourceAppId, String provider, String protocol, String digest, String templateDigest,
            String snapshot, boolean lock) {
        return single(jdbc.query(ROUTES + """
                r.provider_code=? and r.protocol_version=? and r.route_digest=? and r.template_digest=?
                and r.route_snapshot=(cast(? as jsonb) - 'executionPolicy')
                and ((r.metadata_scope='APP' and r.app_id=?) or (r.metadata_scope='GLOBAL' and r.app_id is null))
                """ + lock(lock), SandboxControlRoutes::route, provider, protocol, digest, templateDigest, snapshot, sourceAppId));
    }

    Optional<Route> preparedCloudRoute(Long appId, String digest, String snapshot) {
        return single(jdbc.query(ROUTES + """
                r.metadata_scope='APP' and r.app_id=? and r.provider_code='cloud-function' and r.enabled
                and r.route_digest=? and r.route_snapshot=(cast(? as jsonb) - 'executionPolicy')
                for share
                """, SandboxControlRoutes::route, appId, digest, snapshot));
    }

    public List<Route> eligible() {
        return jdbc.query(ROUTES + """
                r.provider_code in ('e2b','opensandbox')
                and (r.enabled or exists (select 1 from sandbox_instance i where
                """ + PIN_MATCH + " and " + ELIGIBLE_INSTANCE + ")) order by r.id", SandboxControlRoutes::route);
    }

    public boolean hasUnresolvedPinWithoutRoute() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from sandbox_instance i where i.provider_code in ('e2b','opensandbox')
                and
                """ + ELIGIBLE_INSTANCE + " and not exists(select 1 from sandbox_provider_route r where " + PIN_MATCH + "))",
                Boolean.class));
    }

    public Optional<Slot> slot(CredentialScope owner, Long id, boolean lock) {
        return single(jdbc.query(SLOTS + " scope=? and app_id is not distinct from cast(? as bigint) and id=?"
                + lock(lock), SandboxControlRoutes::slot, owner.ownerScope().name(), owner.appId(), id));
    }

    public void stage(Slot slot) {
        if (jdbc.update("""
                insert into sandbox_provider_credential
                (id,route_id,scope,app_id,provider_code,protocol_version,route_digest,template_digest,
                 credential_ref,endpoint,target_selector,credential_id,
                 candidate_tenant_id,candidate_actor_id,candidate_session_id,candidate_expires_at)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, slot.id(), slot.routeId(), slot.owner().ownerScope().name(), slot.owner().appId(),
                slot.provider(), slot.protocol(), slot.digest(), slot.templateDigest(), slot.selection().reference(),
                slot.selection().target().endpoint().toASCIIString(), slot.selection().target().selector(), slot.credentialId(),
                slot.candidateTenant(), slot.candidateActor(), slot.candidateSession(),
                slot.candidateDeadline() == null ? null : Timestamp.from(slot.candidateDeadline())) != 1) {
            throw new IllegalStateException("SANDBOX_CREDENTIAL_SLOT_NOT_STAGED");
        }
    }

    public void connect(Slot slot, CredentialBinding binding) {
        if (!slot.matches(binding) || jdbc.update("""
                update sandbox_provider_credential set binding_id=?
                where scope=? and app_id is not distinct from cast(? as bigint) and id=? and binding_id is null
                """, binding.id(), slot.owner().ownerScope().name(), slot.owner().appId(), slot.id()) != 1) {
            throw new IllegalStateException("SANDBOX_CREDENTIAL_BINDING_NOT_ATTACHED");
        }
    }

    boolean claimMutation(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long operationId, String fingerprint) {
        return jdbc.update("""
                update sandbox_operation
                set control_dispatches=control_dispatches || jsonb_build_array(cast(? as text))
                where tenant_id=? and source_app_id=? and id=? and status='IN_FLIGHT'
                    and not jsonb_exists(control_dispatches,cast(? as text))
                """, fingerprint, scope.tenantId(), scope.sourceAppId(), operationId, fingerprint) == 1;
    }

    boolean hasMutation(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long operationId, String fingerprint) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select jsonb_exists(control_dispatches,cast(? as text)) from sandbox_operation
                where tenant_id=? and source_app_id=? and id=? and status='IN_FLIGHT'
                """, Boolean.class, fingerprint, scope.tenantId(), scope.sourceAppId(), operationId));
    }

    boolean originalResumeRuntimeUnsent(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long operationId,
            String physicalDigest, boolean requireReadback) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from sandbox_operation where tenant_id=? and source_app_id=? and id=?
                    and status='IN_FLIGHT' and operation_type='SANDBOX_RESUME'
                    and first_recovery_effect->>'referenceDigest'=?
                    and ((first_recovery_effect->>'phase'='CONTROL_PLANE_PENDING' and first_recovery_effect->>'version'='1')
                        or (first_recovery_effect->>'phase'='CONTROL_PLANE_CONFIRMED' and first_recovery_effect->>'version'='2'))
                    and (not ? or (provider_effect_phase='DATA_PLANE_PENDING'
                        and provider_effect_version=(first_recovery_effect->>'version')::bigint+3)))
                """, Boolean.class, scope.tenantId(), scope.sourceAppId(), operationId, physicalDigest, requireReadback));
    }

    void recordConfirmedRuntimeStep(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long operationId, String step,
            SandboxProviderReceipt receipt, String physicalSessionDigest) {
        jdbc.update("""
                update sandbox_operation set control_dispatches=control_dispatches || jsonb_build_array(jsonb_strip_nulls(jsonb_build_object(
                    'runtimeStep',cast(? as text),'receiptId',cast(? as text),'receivedAt',cast(? as text),
                    'physicalSessionDigest',cast(? as text))))
                where tenant_id=? and source_app_id=? and id=? and status='IN_FLIGHT'
                    and not exists (select 1 from jsonb_array_elements(control_dispatches) fact where fact->>'runtimeStep'=?)
                """, step, receipt.receiptId(), receipt.receivedAt().toString(), physicalSessionDigest,
                scope.tenantId(), scope.sourceAppId(), operationId, step);
    }

    record RuntimeStep(SandboxProviderReceipt receipt, String physicalSessionDigest) { }

    Optional<RuntimeStep> confirmedRuntimeStep(
            io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long operationId, String step) {
        return single(jdbc.query("""
                select fact->>'receiptId',fact->>'receivedAt',fact->>'physicalSessionDigest' from sandbox_operation,
                    lateral jsonb_array_elements(control_dispatches) fact
                where tenant_id=? and source_app_id=? and id=? and status='IN_FLIGHT' and fact->>'runtimeStep'=?
                """, (row, index) -> new RuntimeStep(new SandboxProviderReceipt(row.getString(1), Instant.parse(row.getString(2))),
                        row.getString(3)), scope.tenantId(), scope.sourceAppId(), operationId, step));
    }

    Optional<Instant> legacyReadbackCutoff(Route route, Selection selection, SandboxOperation operation) {
        return single(jdbc.query("""
                select coalesce(b.cutover_at,b.staged_at)
                from credential_adoption_batch b
                where b.batch_code=? and b.stage_version=? and b.superseded_by_attempt_id is null
                    and b.state in ('CUTOVER','VERIFIED_EMPTY')
                    and exists (
                        select 1 from sandbox_operation o
                        where o.tenant_id=? and o.source_app_id=? and o.id=? and o.status='IN_FLIGHT'
                            and o.control_dispatches='[]'::jsonb)
                    and (not ? or b.state='CUTOVER' and exists (
                        select 1 from credential_import_entry e
                        join sandbox_provider_credential s on s.id=e.target_consumer_id and s.route_id=e.source_id
                            and s.scope=e.source_owner_scope and s.app_id is not distinct from e.app_id
                            and s.binding_id=e.target_binding_id and s.credential_id=e.target_credential_id
                        where e.adoption_attempt_id=b.id and e.adoption_batch_code=b.batch_code
                            and e.manifest_sha256=b.manifest_sha256 and e.status='VERIFIED'
                            and e.source_kind=b.batch_code and e.target_consumer_type=b.batch_code
                            and e.source_origin='DEPLOYMENT_VARIABLE' and e.verified_at<=b.cutover_at
                            and e.source_owner_scope=? and e.app_id is not distinct from cast(? as bigint)
                            and e.source_id=?))
                """, (rs, row) -> rs.getTimestamp(1).toInstant(), TYPE, STAGE,
                operation.scope().tenantId(), operation.scope().sourceAppId(), operation.id(),
                selection.reference() != null, route.owner().ownerScope().name(), route.owner().appId(), route.id()));
    }

    boolean claimCreateReconnect(io.saasforge.sandbox.core.scope.SandboxRuntimeScope scope, Long operationId,
            String reconnect, String originalCreate) {
        // A prior path-based reconnect claim also consumes the original operation's one reconnect.
        return jdbc.update("""
                update sandbox_operation
                set control_dispatches=control_dispatches || jsonb_build_array(cast(? as text))
                where tenant_id=? and source_app_id=? and id=? and status='IN_FLIGHT'
                    and control_dispatches <@ jsonb_build_array(cast(? as text))
                """, reconnect, scope.tenantId(), scope.sourceAppId(), operationId, originalCreate) == 1;
    }

    public boolean detachStaged(CredentialScope owner, Long routeId, Long bindingId) {
        return jdbc.update("""
                delete from sandbox_provider_credential where scope=? and app_id is not distinct from cast(? as bigint)
                and id=? and route_id=id and binding_id=?
                """, owner.ownerScope().name(), owner.appId(), routeId, bindingId) == 1;
    }

    public void requireComplete() {
        if (hasUnresolvedPinWithoutRoute()) throw new IllegalStateException("SANDBOX_CREDENTIAL_ROUTE_PIN_MISSING");
        for (Route route : eligible()) {
            var selection = selection(route.provider(), route.snapshot());
            if (selection.reference() == null) continue;
            var slot = slot(route.owner(), route.id(), false).filter(value -> value.matches(route, selection))
                    .orElseThrow(() -> new IllegalStateException("SANDBOX_CREDENTIAL_ROUTE_NOT_ADOPTED"));
            var policy = slot.policy();
            if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from credential_binding b join credential c
                        on c.id=b.credential_id and c.owner_scope=b.owner_scope and c.app_id is not distinct from b.app_id
                            and c.tenant_id is null and b.tenant_id is null
                        join credential_version v on v.credential_id=c.id and v.material_version=b.fixed_material_version
                            and v.owner_scope=c.owner_scope and v.app_id is not distinct from c.app_id and v.tenant_id is null
                        where b.id=? and b.credential_id=? and b.consumer_id=? and b.consumer_type=? and b.use_purpose=?
                        and b.owner_scope=? and b.app_id is not distinct from cast(? as bigint)
                        and b.consumer_owner_scope=b.owner_scope and b.consumer_app_id is not distinct from b.app_id
                        and b.consumer_tenant_id is null and b.authentication_scheme='API_KEY' and c.material_kind='API_KEY'
                        and b.target_kind=? and b.target_identity=? and b.consumer_policy_revision=?
                        and b.security_configuration_digest=?)
                    """, Boolean.class, slot.bindingId(), slot.credentialId(), slot.id(), TYPE, PURPOSE,
                    slot.owner().ownerScope().name(), slot.owner().appId(), policy.target().kind().name(),
                    policy.target().identity(), policy.revision(), policy.securityConfigurationDigest()))) {
                throw new IllegalStateException("SANDBOX_CREDENTIAL_ROUTE_BINDING_INVALID");
            }
        }
    }

    private static String lock(boolean lock) { return lock ? " for update" : ""; }

    private static <T> Optional<T> single(List<T> rows) {
        if (rows.size() > 1) throw new SecurityException("SANDBOX_CREDENTIAL_ROUTE_AMBIGUOUS");
        return rows.stream().findFirst();
    }

    private static Route route(ResultSet rs, int index) throws SQLException {
        return new Route(rs.getLong(1), owner(MetadataScope.valueOf(rs.getString(2)), rs.getObject(3, Long.class)),
                rs.getString(4), rs.getInt(5), rs.getString(6), rs.getString(7), rs.getString(8),
                rs.getString(9), SandboxConfigurationJson.canonicalize(rs.getString(10)), rs.getBoolean(11));
    }

    private static Slot slot(ResultSet rs, int index) throws SQLException {
        var expires = rs.getTimestamp(17);
        return new Slot(rs.getLong(1), rs.getObject(2, Long.class),
                owner(MetadataScope.valueOf(rs.getString(3)), rs.getObject(4, Long.class)), rs.getString(5), rs.getString(6),
                rs.getString(7), rs.getString(8),
                new Selection(rs.getString(9), new Target(java.net.URI.create(rs.getString(10)), rs.getString(11))),
                rs.getLong(12), rs.getObject(13, Long.class), rs.getObject(14, Long.class),
                rs.getObject(15, Long.class), rs.getObject(16, Long.class), expires == null ? null : expires.toInstant());
    }

    public record Selection(String reference, Target target) {
        public String identity() { return Sha256Digests.framed(target.endpoint().toASCIIString(), target.selector()); }
    }

    public record Route(Long id, CredentialScope owner, String code, int version, String provider,
            String protocol, String digest, String templateDigest, String snapshot, boolean enabled) {
        public Slot newSlot(Selection selection, Long credentialId) {
            return new Slot(id, id, owner, provider, protocol, digest, templateDigest, selection, credentialId,
                    null, null, null, null, null);
        }
    }

    public record Slot(Long id, Long routeId, CredentialScope owner, String provider, String protocol, String digest,
            String templateDigest, Selection selection, Long credentialId, Long bindingId,
            Long candidateTenant, Long candidateActor, Long candidateSession, Instant candidateDeadline) {
        public CredentialConsumerRef consumer() { return new CredentialConsumerRef(TYPE, id); }

        public CredentialConsumerPolicy policy() {
            var target = new CredentialTarget(CredentialTarget.Kind.NATIVE_PROVIDER, selection.identity());
            return new CredentialConsumerPolicy(target, id, Sha256Digests.framed("sandbox-control-v1", provider, protocol,
                    digest, templateDigest, selection.reference(), selection.identity()));
        }

        public boolean matches(Route route, Selection target) {
            return Objects.equals(routeId, route.id()) && owner.equals(route.owner()) && provider.equals(route.provider())
                    && protocol.equals(route.protocol()) && digest.equals(route.digest())
                    && templateDigest.equals(route.templateDigest()) && selection.equals(target);
        }

        public boolean matches(CredentialBinding binding) {
            return owner.equals(binding.scope()) && owner.equals(binding.consumerScope()) && consumer().equals(binding.consumer())
                    && credentialId.equals(binding.credentialId()) && PURPOSE.equals(binding.purpose())
                    && binding.scheme() == CredentialAuthenticationScheme.API_KEY
                    && (routeId == null) == (binding.fixedMaterialVersion() == null)
                    && policy().equals(binding.consumerPolicy());
        }
    }
}
