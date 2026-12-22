package io.saasforge.app.credential.sandbox;

import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionSessionRoutingType;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.sandbox.cloudfunction.CloudFunctionProviderBinding;
import io.saasforge.sandbox.cloudfunction.CloudFunctionProviderBindingCodec;
import io.saasforge.sandbox.adapter.payload.JsonSandboxProviderBindingStorage;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxProtectedProviderBinding;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;

import static io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.denied;

public final class CloudFunctionCredentialInventory {
    public record Target(Long appId, Long routeId, String routeDigest, String function, String runtimeReference,
            ManagedFunctionTargetSnapshot target) { }

    private record PublishedRoute(Long id, Long appId, String digest, String snapshot, long version) { }

    private static final JsonSandboxProviderBindingStorage BINDINGS = JsonSandboxProviderBindingStorage.withoutCredentials();

    private final JdbcTemplate jdbc;

    public CloudFunctionCredentialInventory(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Target> eligible() {
        var result = new LinkedHashSet<Target>(pinnedTargets());
        for (var route : publishedRoutes()) {
            var fields = CloudFunctionCredentialSlots.fields(route.snapshot());
            for (var target : configuredTargets(route, fields.get("functionCode"))) {
                result.add(new Target(route.appId(), route.id(), route.digest(), fields.get("functionCode"),
                        fields.get("runtimeCredentialReference"), target));
            }
        }
        return List.copyOf(result);
    }

    private List<ManagedFunctionTargetSnapshot> configuredTargets(PublishedRoute route, String function) {
        var targets = currentTargets(route.appId(), function);
        if (targets.isEmpty()) throw denied();
        targets.forEach(target -> requireCloudTarget(route.appId(), function, target));
        return targets;
    }

    private record Publication(String targets, boolean dispatchAuthorized) { }

    /** Startup validates the authorized publication and the independently pinned original targets. */
    public List<Target> frozen() {
        var result = new LinkedHashSet<Target>(pinnedTargets());
        for (var route : publishedRoutes()) {
            var manifest = jdbc.query("""
                    select target_digests::text,dispatch_authorized from sandbox_cloud_function_publication
                    where app_id=? and sandbox_route_id=? and route_version_no=? and route_digest=?
                    """, (row, index) -> new Publication(row.getString(1), row.getBoolean(2)), route.appId(), route.id(), route.version(), route.digest());
            if (manifest.size() != 1) throw denied();
            var expected = CloudFunctionCredentialSlots.JSON.readTree(manifest.getFirst().targets());
            if (!expected.isArray() || expected.isEmpty()) throw denied();
            var fields = CloudFunctionCredentialSlots.fields(route.snapshot());
            var seen = new java.util.HashSet<String>();
            for (var digest : expected) {
                if (!digest.isTextual() || !digest.asText().matches("[0-9a-f]{64}") || !seen.add(digest.asText())) throw denied();
                // Protection-only records can include pairs already retired at the cutoff.
                if (!manifest.getFirst().dispatchAuthorized()) continue;
                var targets = jdbc.query("""
                        select target_snapshot::text from managed_function_credential_slot
                        where app_id=? and sandbox_route_id=? and sandbox_route_digest=? and function_code=?
                            and target_digest=? and plane='CONTROL'
                        """, (row, index) -> CloudFunctionCredentialSlots.JSON.readValue(row.getString(1), ManagedFunctionTargetSnapshot.class),
                        route.appId(), route.id(), route.digest(), fields.get("functionCode"), digest.asText());
                if (targets.size() != 1 || !digest.asText().equals(CloudFunctionCredentialSlots.targetDigest(targets.getFirst()))) throw denied();
                var target = targets.getFirst();
                requireCloudTarget(route.appId(), fields.get("functionCode"), target);
                result.add(new Target(route.appId(), route.id(), route.digest(), fields.get("functionCode"),
                        fields.get("runtimeCredentialReference"), target));
            }
        }
        return List.copyOf(result);
    }

    List<Target> pinned() { return pinnedTargets(); }

    private List<PublishedRoute> publishedRoutes() {
        return jdbc.query("""
                select id,app_id,route_digest,route_snapshot::text,protocol_version,version_no
                from sandbox_provider_route where enabled and provider_code='cloud-function'
                order by id
                """, (row, index) -> {
            if (!CloudFunctionProviderBindingCodec.PROTOCOL_VERSION.equals(row.getString(5)) || row.getObject(2) == null) throw denied();
            return new PublishedRoute(row.getLong(1), row.getLong(2), row.getString(3), row.getString(4), row.getLong(6));
        });
    }

    // Preparation precedes every provider effect. An unprepared request carries no target pin.
    private static final String PINNED_INSTANCE = SandboxControlRoutes.ELIGIBLE_INSTANCE + """
            and not (i.status='REQUESTED' and i.provider_binding_digest is null
                and i.provider_instance_reference is null and i.provider_session_digest is null and i.provider_session_version=0
                and exists(select 1 from sandbox_operation o
                    where o.tenant_id=i.tenant_id and o.source_app_id=i.source_app_id and o.sandbox_id=i.id
                        and o.operation_type='SANDBOX_CREATE' and o.provider_effect_phase='NOT_STARTED'
                        and o.status in ('PENDING','IN_FLIGHT','UNKNOWN') and o.control_dispatches='[]'::jsonb))
            """;

    private List<Target> pinnedTargets() {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from sandbox_instance i where i.provider_code='cloud-function'
                and
                """ + PINNED_INSTANCE + " and not exists(select 1 from sandbox_provider_route r where "
                + SandboxControlRoutes.PIN_MATCH + " and r.metadata_scope='APP'))", Boolean.class))) throw denied();

        return jdbc.query("""
                select i.id as sandbox_id,i.tenant_id,i.source_app_id,i.provider_binding_payload,i.provider_binding_digest,
                    i.provider_binding_format,i.provider_scope_tag,r.id as route_id,r.route_digest,r.route_snapshot::text,r.protocol_version
                from sandbox_instance i join sandbox_provider_route r on
                """ + SandboxControlRoutes.PIN_MATCH + " where i.provider_code='cloud-function' and r.metadata_scope='APP' and "
                + PINNED_INSTANCE + " order by i.id", (row, index) -> {
            long app = row.getLong("source_app_id");
            long tenant = row.getLong("tenant_id");
            long sandbox = row.getLong("sandbox_id");
            String digest = row.getString("route_digest");
            String scopeTag = row.getString("provider_scope_tag");
            if (!CloudFunctionProviderBindingCodec.FORMAT.equals(row.getString("provider_binding_format"))
                    || !CloudFunctionProviderBindingCodec.PROTOCOL_VERSION.equals(row.getString("protocol_version"))) throw denied();
            var stored = new SandboxProtectedProviderBinding(row.getString("provider_binding_payload"), digest,
                    row.getString("provider_binding_digest"));
            var binding = readPinned(new SandboxRuntimeScope(tenant, app), sandbox, digest, scopeTag, stored);
            var fields = CloudFunctionCredentialSlots.fields(row.getString("route_snapshot"));
            String function = fields.get("functionCode");
            if (app != binding.sourceAppId() || tenant != binding.tenantId()
                    || sandbox != binding.logicalSandboxId() || !digest.equals(binding.providerRouteDigest())
                    || !ManagedFunctionRouteReference.app(app).equals(binding.managedFunction().routeReference())
                    || !function.equals(binding.managedFunction().functionCode())
                    || !binding.runtimeCredentialReference().equals(fields.get("runtimeCredentialReference"))
                    || !binding.workspaceBinding().equals(fields.get("workspaceBinding"))) throw denied();
            CloudFunctionProviderBindingCodec.validateTarget(binding.managedFunction());
            return new Target(app, row.getLong("route_id"), digest, function, binding.runtimeCredentialReference(), binding.managedFunction().target());
        });
    }

    private static CloudFunctionProviderBinding readPinned(SandboxRuntimeScope scope, long sandbox, String digest,
            String scopeTag, SandboxProtectedProviderBinding stored) {
        var result = new java.util.concurrent.atomic.AtomicReference<CloudFunctionProviderBinding>();
        BINDINGS.use(scope, sandbox, digest, stored, opened -> {
            if (!CloudFunctionProviderBindingCodec.PROVIDER_CODE.equals(opened.providerCode())
                    || !CloudFunctionProviderBindingCodec.PROTOCOL_VERSION.equals(opened.protocolVersion())
                    || !CloudFunctionProviderBindingCodec.FORMAT.equals(opened.format())
                    || !opened.providerScopeTag().equals(scopeTag)) throw denied();
            var binding = CloudFunctionCredentialSlots.JSON.readValue(opened.canonicalPayload(), CloudFunctionProviderBinding.class);
            if (!opened.providerScopeTag().equals(binding.providerScopeTag())) throw denied();
            result.set(binding);
        });
        return result.get();
    }

    public boolean hasLocalTarget(String function) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from managed_function_route r join managed_function_route_target t on t.route_id=r.id
                  where r.function_code=? and t.enabled and t.weight>0 and t.invocation_mode='SYNC' and t.transport='LOCAL')
                """, Boolean.class, function));
    }

    private List<ManagedFunctionTargetSnapshot> currentTargets(Long app, String function) {
        return jdbc.query("""
                select t.*,r.route_config_version from managed_function_route_target t join managed_function_route r on r.id=t.route_id
                where r.id=(select candidate.id from managed_function_route candidate where candidate.function_code=?
                      and ((candidate.metadata_scope='APP' and candidate.app_id=?)
                        or (candidate.metadata_scope='GLOBAL' and candidate.app_id is null))
                      order by candidate.app_id nulls last limit 1)
                  and t.enabled and t.weight>0 and t.invocation_mode='SYNC'
                order by t.sort_no,t.id
                """, (row, index) -> {
            var endpoint = row.getString("endpoint");
            return new ManagedFunctionTargetSnapshot(row.getString("code"), ManagedFunctionPlatform.valueOf(row.getString("platform")),
                    ManagedFunctionTransport.valueOf(row.getString("transport")), InvocationMode.SYNC, row.getInt("weight"), true,
                    row.getString("control_plane_profile_code"), row.getString("region"), row.getString("function_name"),
                    row.getString("qualifier"), endpoint == null ? null : URI.create(endpoint),
                    new ManagedFunctionSessionRouting(ManagedFunctionSessionRoutingType.valueOf(row.getString("session_routing_type")),
                            row.getString("session_routing_key_name")), Duration.ofMillis(row.getLong("timeout_ms")),
                    row.getString("route_config_version"));
        }, function, app);
    }

    private static void requireCloudTarget(Long app, String function, ManagedFunctionTargetSnapshot target) {
        CloudFunctionProviderBindingCodec.validateTarget(new ManagedFunctionRouteBinding(ManagedFunctionRouteReference.app(app),
                function, "inventory", target.routeConfigVersion(), target, "inventory"));
    }
}
