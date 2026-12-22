package io.saasforge.app.credential.sandbox;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.sandbox.cloudfunction.CloudFunctionProviderBindingCodec;
import io.saasforge.sandbox.provider.SandboxRouteConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class CloudFunctionCredentialSlots {
    public static final String TYPE = "MANAGED_FUNCTION";
    public static final String STAGE = "20261110104100";
    public static final String PROVIDER = CloudFunctionProviderBindingCodec.PROVIDER_CODE;
    static final ObjectMapper JSON = JsonContractSupport.strictMapper().rebuild().findAndAddModules()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
    private static final String SELECT = "select * from managed_function_credential_slot where ";

    public enum Plane {
        CONTROL(CredentialAuthenticationScheme.ALIYUN_ACCESS_KEY, "ALIYUN_FC_SESSION_CONTROL"),
        RUNTIME(CredentialAuthenticationScheme.BEARER, "CLOUD_FUNCTION_RUNTIME");

        private final CredentialAuthenticationScheme scheme;
        private final String purpose;
        Plane(CredentialAuthenticationScheme scheme, String purpose) {
            this.scheme = scheme;
            this.purpose = purpose;
        }
        public CredentialAuthenticationScheme scheme() { return scheme; }
        public String purpose() { return purpose; }
    }

    record ProbeOwner(Long tenantId, Long actorId, Long sessionId, Instant deadline) { }

    public record Slot(Long id, Long appId, Long sandboxRouteId, String routeDigest, String functionCode,
            ManagedFunctionTargetSnapshot target, Plane plane, ManagedFunctionControlPlaneProfile profile, String accountId,
            String reference, Long credentialId, Long bindingId, MetadataScope materialScope, ProbeOwner probeOwner) {
        public Slot(Long id, Long appId, Long sandboxRouteId, String routeDigest, String functionCode,
                ManagedFunctionTargetSnapshot target, Plane plane, ManagedFunctionControlPlaneProfile profile, String accountId,
                String reference, Long credentialId, Long bindingId, MetadataScope materialScope) {
            this(id, appId, sandboxRouteId, routeDigest, functionCode, target, plane, profile, accountId, reference,
                    credentialId, bindingId, materialScope, null);
        }

        public Slot(Long id, Long appId, Long sandboxRouteId, String routeDigest, String functionCode,
                ManagedFunctionTargetSnapshot target, Plane plane, ManagedFunctionControlPlaneProfile profile, String accountId,
                String reference, Long credentialId, Long bindingId) {
            this(id, appId, sandboxRouteId, routeDigest, functionCode, target, plane, profile, accountId, reference, credentialId,
                    bindingId, MetadataScope.APP);
        }

        public Slot {
            Objects.requireNonNull(plane);
            if ((sandboxRouteId == null) != (probeOwner != null) || probeOwner != null && plane != Plane.CONTROL) throw denied();
            if (materialScope != MetadataScope.APP && (plane != Plane.RUNTIME || materialScope != MetadataScope.GLOBAL)) throw denied();
            if (plane == Plane.CONTROL) {
                profile.requireMatches(target);
                if (target.platform() != io.saasforge.managedfunction.domain.ManagedFunctionPlatform.ALIYUN_FC
                        || !profile.allowsAccount(accountId) || !accountId.matches("[0-9]{1,32}")
                        || !profile.credentialReference().equals(reference)) throw denied();
            }
        }

        public CredentialScope owner() { return CredentialScope.app(appId); }
        public CredentialScope credentialOwner() { return materialScope == MetadataScope.GLOBAL ? CredentialScope.global() : owner(); }
        public CredentialConsumerRef consumer() { return new CredentialConsumerRef(TYPE, id); }

        public CredentialConsumerPolicy policy() {
            var identity = plane == Plane.CONTROL
                    ? new CredentialTarget(CredentialTarget.Kind.NATIVE_PROVIDER, Sha256Digests.framed(
                            "aliyun-fc-v3", accountId, target.region(), target.functionName(), target.qualifier()), plane.scheme())
                    : CredentialTarget.https(target.endpoint());
            var profileDigest = profile == null ? "" : Sha256Digests.framed(profileIdentity(profile));
            return new CredentialConsumerPolicy(identity, 1, Sha256Digests.framed("managed-function-credential-v1",
                    appId.toString(), String.valueOf(sandboxRouteId), routeDigest, functionCode, targetDigest(target),
                    plane.name(), materialScope.name(), reference, profileDigest));
        }

        public boolean matches(CredentialBinding binding) {
            return credentialOwner().equals(binding.scope()) && credentialOwner().equals(binding.consumerScope()) && consumer().equals(binding.consumer())
                    && credentialId.equals(binding.credentialId()) && plane.purpose().equals(binding.purpose())
                    && plane.scheme() == binding.scheme() && (binding.fixedMaterialVersion() == null) == (probeOwner != null) && policy().equals(binding.consumerPolicy());
        }

        boolean matches(SandboxControlRoutes.Route route, String function, ManagedFunctionTargetSnapshot exactTarget) {
            var fields = fields(route.snapshot());
            return owner().equals(route.owner()) && sandboxRouteId.equals(route.id()) && routeDigest.equals(route.digest())
                    && functionCode.equals(function) && function.equals(fields.get("functionCode")) && target.equals(exactTarget)
                    && (plane == Plane.CONTROL || reference.equals(fields.get("runtimeCredentialReference")));
        }

        public Slot withCredential(Long credential) {
            return new Slot(id, appId, sandboxRouteId, routeDigest, functionCode, target, plane, profile, accountId,
                    reference, credential, null, materialScope, probeOwner);
        }
    }

    private final JdbcTemplate jdbc;

    public CloudFunctionCredentialSlots(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Slot> find(Long appId, Long id, boolean lock) {
        return one(jdbc.query(SELECT + "app_id=? and id=?" + lock(lock), CloudFunctionCredentialSlots::read, appId, id));
    }

    Optional<Slot> find(CredentialScope scope, Long id, boolean lock) {
        if (scope.ownerScope() == MetadataScope.GLOBAL) {
            return one(jdbc.query(SELECT + "material_scope='GLOBAL' and id=?" + lock(lock), CloudFunctionCredentialSlots::read, id));
        }
        return find(scope.appId(), id, lock).filter(slot -> scope.equals(slot.credentialOwner()));
    }

    boolean executable(Slot slot) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from sandbox_provider_route route
                    where route.id=? and route.app_id=? and route.route_digest=? and route.enabled
                    and not exists(select 1 from sandbox_cloud_function_publication publication
                        where publication.app_id=route.app_id and publication.sandbox_route_id=route.id
                            and publication.route_version_no=route.version_no and publication.route_digest=route.route_digest))
                """, Boolean.class, slot.sandboxRouteId(), slot.appId(), slot.routeDigest()))) throw denied();
        return publicationContains(slot.appId(), slot.sandboxRouteId(), slot.routeDigest(), slot.target(), false)
                || new CloudFunctionCredentialInventory(jdbc).pinned().stream()
                .anyMatch(target -> slot.sandboxRouteId().equals(target.routeId()) && slot.appId().equals(target.appId())
                        && slot.functionCode().equals(target.function()) && slot.target().equals(target.target()));
    }

    boolean publishedTarget(Long appId, Long routeId, String routeDigest, ManagedFunctionTargetSnapshot target) {
        return publicationContains(appId, routeId, routeDigest, target, true);
    }

    private boolean publicationContains(Long appId, Long routeId, String routeDigest, ManagedFunctionTargetSnapshot target,
            boolean requireDispatchAuthorization) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from sandbox_provider_route route
                    left join sandbox_cloud_function_publication publication on publication.app_id=route.app_id
                        and publication.sandbox_route_id=route.id and publication.route_version_no=route.version_no
                        and publication.route_digest=route.route_digest
                    where route.id=? and route.app_id=? and route.metadata_scope='APP' and route.provider_code='cloud-function'
                        and route.route_digest=? and route.enabled and jsonb_exists(publication.target_digests,?)
                        and (not ? or publication.dispatch_authorized))
                """, Boolean.class, routeId, appId, routeDigest, targetDigest(target), requireDispatchAuthorization));
    }

    public void freezePublication(Long appId, Long routeId, String routeDigest, long version,
            List<ManagedFunctionTargetSnapshot> targets) {
        var digests = targets.stream().map(CloudFunctionCredentialSlots::targetDigest).sorted().distinct().toList();
        if (digests.isEmpty() || digests.size() != targets.size() || jdbc.update("""
                insert into sandbox_cloud_function_publication(id,app_id,sandbox_route_id,route_version_no,route_digest,target_digests,
                    dispatch_authorized,published_by_type,published_by_id,published_at,recording_reference)
                select ?,app_id,id,version_no,route_digest,cast(? as jsonb),true,updated_by_type,updated_by_id,updated_at,
                    'sandbox:route-publication:' || id || ':' || version_no
                from sandbox_provider_route where id=? and app_id=? and metadata_scope='APP' and provider_code='cloud-function'
                    and route_digest=? and enabled and version_no=?
                """, io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), JSON.writeValueAsString(digests),
                routeId, appId, routeDigest, version) != 1) throw denied();
    }

    public Optional<Slot> find(Long appId, Long routeId, String function, ManagedFunctionTargetSnapshot target, Plane plane, boolean lock) {
        return one(jdbc.query(SELECT + "app_id=? and sandbox_route_id=? and function_code=? and target_digest=? and plane=?"
                + lock(lock), CloudFunctionCredentialSlots::read, appId, routeId, function, targetDigest(target), plane.name()));
    }

    List<Slot> publishedControls(Slot draft) {
        return jdbc.query(SELECT + "app_id=? and function_code=? and target_digest=? and credential_id=?"
                        + " and sandbox_route_id is not null and plane='CONTROL' and binding_id is not null order by id",
                CloudFunctionCredentialSlots::read, draft.appId(), draft.functionCode(), targetDigest(draft.target()), draft.credentialId());
    }

    List<Slot> expiredProbes(Slot draft, Instant now) {
        return jdbc.query("""
                select slot.* from managed_function_credential_slot slot
                join credential_binding binding on binding.id=slot.binding_id and binding.status='ACTIVE'
                where slot.app_id=? and slot.credential_id=? and slot.probe_expires_at<=?
                order by slot.probe_expires_at,slot.id limit 8
                """, CloudFunctionCredentialSlots::read, draft.appId(), draft.credentialId(), Timestamp.from(now));
    }

    public void stage(Slot slot) {
        var probe = slot.probeOwner();
        if (jdbc.update("""
                insert into managed_function_credential_slot(id,app_id,sandbox_route_id,sandbox_route_digest,function_code,target_digest,
                  target_snapshot,plane,profile_snapshot,account_id,legacy_reference,credential_id,material_scope,
                  probe_tenant_id,probe_actor_id,probe_session_id,probe_expires_at)
                values (?,?,?,?,?,?,cast(? as jsonb),?,cast(? as jsonb),?,?,?,?,?,?,?,?)
                """, slot.id(), slot.appId(), slot.sandboxRouteId(), slot.routeDigest(), slot.functionCode(),
                targetDigest(slot.target()), JSON.writeValueAsString(slot.target()), slot.plane().name(),
                slot.profile() == null ? null : JSON.writeValueAsString(slot.profile()), slot.accountId(), slot.reference(),
                slot.credentialId(), slot.materialScope().name(), probe == null ? null : probe.tenantId(),
                probe == null ? null : probe.actorId(), probe == null ? null : probe.sessionId(),
                probe == null ? null : Timestamp.from(probe.deadline())) != 1) throw denied();
    }

    public void connect(Slot slot, CredentialBinding binding) {
        if (!slot.matches(binding) || jdbc.update("""
                update managed_function_credential_slot set binding_id=?
                where app_id=? and id=? and binding_id is null
                """, binding.id(), slot.appId(), slot.id()) != 1) throw denied();
    }

    boolean wasImportedBefore(Slot slot, java.time.Instant operationCreatedAt) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from credential_adoption_batch b join credential_import_entry e
                    on e.adoption_attempt_id=b.id and e.adoption_batch_code=b.batch_code
                    where b.batch_code=? and b.stage_version=? and b.state='CUTOVER' and b.superseded_by_attempt_id is null
                    and b.cutover_at>=? and e.status='VERIFIED' and e.app_id=? and e.source_kind=?
                    and e.source_id=? and e.target_consumer_id=? and e.target_binding_id=? and e.target_credential_id=?)
                """, Boolean.class, TYPE, STAGE, java.sql.Timestamp.from(operationCreatedAt), slot.appId(), TYPE, slot.id(),
                slot.id(), slot.bindingId(), slot.credentialId()));
    }

    public void requireComplete(CloudFunctionCredentialInventory inventory) {
        requireComplete(inventory.eligible());
    }

    public void requireFrozen(CloudFunctionCredentialInventory inventory) {
        requireComplete(inventory.frozen());
    }

    private void requireComplete(List<CloudFunctionCredentialInventory.Target> targets) {
        for (var target : targets) {
            for (var plane : Plane.values()) {
                var slot = find(target.appId(), target.routeId(), target.function(), target.target(), plane, false)
                        .filter(selected -> selected.routeDigest().equals(target.routeDigest())
                                && (plane == Plane.CONTROL || selected.reference().equals(target.runtimeReference())))
                        .orElseThrow(CloudFunctionCredentialSlots::denied);
                var policy = slot.policy();
                if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from credential_binding b join credential_version v on
                            v.credential_id=b.credential_id and v.material_version=b.fixed_material_version
                            and v.owner_scope=b.owner_scope and v.app_id is not distinct from b.app_id and v.tenant_id is null
                            where b.id=? and b.credential_id=? and b.owner_scope=? and b.app_id is not distinct from cast(? as bigint) and b.tenant_id is null
                            and b.consumer_owner_scope=b.owner_scope and b.consumer_app_id is not distinct from b.app_id and b.consumer_tenant_id is null
                            and b.status='ACTIVE' and b.consumer_type=? and b.consumer_id=? and b.use_purpose=? and b.authentication_scheme=?
                            and b.target_kind=? and b.target_identity=? and b.consumer_policy_revision=?
                            and b.security_configuration_digest=?)
                        """, Boolean.class, slot.bindingId(), slot.credentialId(), slot.materialScope().name(), slot.credentialOwner().appId(), TYPE, slot.id(), plane.purpose(),
                        plane.scheme().name(), policy.target().kind().name(), policy.target().identity(), policy.revision(),
                        policy.securityConfigurationDigest()))) throw denied();
            }
        }
    }

    public boolean detachStaged(Long appId, Long id, Long bindingId) {
        return jdbc.update("""
                delete from managed_function_credential_slot where id=? and binding_id=?
                    and ((material_scope='GLOBAL' and cast(? as bigint) is null) or (material_scope='APP' and app_id=?))
                """, id, bindingId, appId, appId) == 1;
    }

    static java.util.Map<String, String> fields(String snapshot) {
        return SandboxRouteConfiguration.parse(snapshot, java.util.Set.of("functionCode", "runtimeCredentialReference", "workspaceBinding"), true);
    }

    public static String targetDigest(ManagedFunctionTargetSnapshot target) {
        return Sha256Digests.framed(JSON.writeValueAsString(target));
    }

    private static String setDigest(java.util.Set<String> values) {
        return Sha256Digests.framed(values.stream().sorted().toArray(String[]::new));
    }

    private static String[] profileIdentity(ManagedFunctionControlPlaneProfile profile) {
        return new String[]{profile.code(), profile.platform().name(), setDigest(profile.allowedAccountIds()),
                setDigest(profile.allowedRegions()), setDigest(profile.allowedFunctionNames()),
                setDigest(profile.allowedQualifiers()), profile.credentialReference(),
                profile.maximumSessionTtl().toString(), profile.maximumIdleTimeout().toString(), profile.maximumPauseDuration().toString(),
                String.valueOf(profile.nativePauseResumeEnabled()), String.valueOf(profile.preservesMemoryOnPause()),
                String.valueOf(profile.dynamicWorkspaceMount()), String.valueOf(profile.sessionIsolationEnabled())};
    }

    private static Slot read(ResultSet row, int index) throws SQLException {
        var target = JSON.readValue(row.getString("target_snapshot"), ManagedFunctionTargetSnapshot.class);
        if (!targetDigest(target).equals(row.getString("target_digest"))) throw denied();
        String profile = row.getString("profile_snapshot");
        var expires = row.getTimestamp("probe_expires_at");
        var probe = expires == null ? null : new ProbeOwner(row.getObject("probe_tenant_id", Long.class),
                row.getObject("probe_actor_id", Long.class), row.getObject("probe_session_id", Long.class), expires.toInstant());
        return new Slot(row.getLong("id"), row.getLong("app_id"), row.getObject("sandbox_route_id", Long.class),
                row.getString("sandbox_route_digest"), row.getString("function_code"), target,
                Plane.valueOf(row.getString("plane")), profile == null ? null : JSON.readValue(profile, ManagedFunctionControlPlaneProfile.class),
                row.getString("account_id"), row.getString("legacy_reference"), row.getLong("credential_id"),
                row.getObject("binding_id", Long.class), MetadataScope.valueOf(row.getString("material_scope")), probe);
    }

    private static Optional<Slot> one(List<Slot> rows) {
        if (rows.size() > 1) throw denied();
        return rows.stream().findFirst();
    }

    private static String lock(boolean lock) { return lock ? " for update" : ""; }

    static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
    }
}
