package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.BindingPlan;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.MaterialOrigin;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.SourceCoordinate;
import io.saasforge.app.credential.sandbox.SandboxControlRoutes;
import io.saasforge.app.credential.sandbox.SandboxControlRoutes.Route;
import io.saasforge.app.credential.sandbox.SandboxControlRoutes.Selection;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.metadata.MetadataScope;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static io.saasforge.app.credential.sandbox.SandboxControlRoutes.PURPOSE;
import static io.saasforge.app.credential.sandbox.SandboxControlRoutes.TYPE;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Offline adoption uses the old explicit reference declaration and the exact retained route revision. */
public final class SandboxControlCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    static final String REFERENCES_FILE = "SAASFORGE_SANDBOX_LEGACY_PROVIDER_REFERENCES_FILE";

    @Override public String batchCode() { return TYPE; }

    @Override
    public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, deployment(environment));
    }

    private static Deployment deployment(Function<String, String> environment) {
        String configured = environment.apply(REFERENCES_FILE);
        if (configured == null || configured.isBlank()) return new Deployment(Map.of(), false);
        try {
            var path = Path.of(configured);
            if (!path.isAbsolute()) throw failure("SANDBOX_CONTROL_LEGACY_REFERENCES_INVALID");
            try (var input = Files.newInputStream(path)) {
                byte[] bytes = input.readNBytes(65537);
                if (bytes.length > 65536) throw failure("SANDBOX_CONTROL_LEGACY_REFERENCES_INVALID");
                return JsonContractSupport.strictMapper().readValue(bytes, Deployment.class);
            }
        } catch (IOException | RuntimeException invalid) {
            throw failure("SANDBOX_CONTROL_LEGACY_REFERENCES_INVALID");
        }
    }

    public record Deployment(Map<String, LegacyReference> references, Boolean allowInsecureE2bForTests) {
        public Deployment {
            references = references == null ? Map.of() : Map.copyOf(references);
        }
    }

    public record LegacyReference(String envVariableName, MetadataScope scope, Long sourceAppId, String providerCode, String purpose) {
        public LegacyReference {
            if (envVariableName == null || !envVariableName.matches("[A-Za-z_][A-Za-z0-9_]{0,127}")
                    || scope != MetadataScope.APP && scope != MetadataScope.GLOBAL
                    || scope == MetadataScope.APP && (sourceAppId == null || sourceAppId <= 0)
                    || scope == MetadataScope.GLOBAL && sourceAppId != null
                    || !SandboxControlRoutes.managed(providerCode)
                    || !(providerCode + "-control").equals(purpose)) {
                throw failure("SANDBOX_CONTROL_LEGACY_REFERENCE_INVALID");
            }
        }

        private boolean permits(Route route) {
            return providerCode.equals(route.provider())
                    && (scope == MetadataScope.GLOBAL || sourceAppId.equals(route.owner().appId()));
        }

        private String fingerprint() {
            return Sha256Digests.framed(envVariableName, scope.name(), String.valueOf(sourceAppId), providerCode, purpose);
        }
    }

    private record Source(Function<String, String> environment, Deployment deployment) implements CredentialAdoptionSource {
        @Override public String batchCode() { return TYPE; }
        @Override public String stageVersion() { return SandboxControlRoutes.STAGE; }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var routes = routes(jdbc);
            if (routes.hasUnresolvedPinWithoutRoute()) throw failure("SANDBOX_CONTROL_LEGACY_ROUTE_PIN_MISSING");
            return routes.eligible().stream().map(route -> candidate(routes, route)).filter(candidate -> candidate.selection().reference() != null)
                    .map(candidate -> {
                        var reference = candidate.reference();
                        String available = reference == null ? null : environment.apply(reference.envVariableName());
                        return new InventoryItem(candidate.authorization(), available != null && !available.isBlank());
                    }).toList();
        }

        @Override
        public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job,sandbox_operation,sandbox_instance,sandbox_provider_route,sandbox_provider_credential
                    in share row exclusive mode
                    """);
        }

        @Override
        public boolean quiescent(JdbcTemplate jdbc) {
            return Boolean.TRUE.equals(jdbc.queryForObject("""
                    select not exists(
                        select 1 from sandbox_operation o join sandbox_instance i
                            on i.id=o.sandbox_id and i.source_app_id=o.source_app_id and i.tenant_id=o.tenant_id
                        where i.provider_code in ('e2b','opensandbox')
                            and (o.status in ('IN_FLIGHT','ACCEPTED') or exists (
                                select 1 from async_job j
                                where j.execution_scope='APP' and j.tenant_id=o.tenant_id and j.source_app_id=o.source_app_id
                                    and j.job_type='sandbox.operation.delivery' and j.biz_type='sandbox_operation' and j.biz_id=o.id::text
                                    and j.status in ('PENDING','RUNNING','WAITING_RETRY','WAITING_INPUT','WAITING_CALLBACK')
                            )))
                    """, Boolean.class));
        }

        @Override
        public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization grant) {
            var candidate = require(jdbc, grant);
            if (candidate.reference() == null) throw failure("SANDBOX_CONTROL_LEGACY_REFERENCE_UNAVAILABLE");
            String value = environment.apply(candidate.reference().envVariableName());
            if (value == null || value.isBlank()) throw failure("SANDBOX_CONTROL_LEGACY_MATERIAL_UNAVAILABLE");
            return new CredentialMaterial.ApiKey(value);
        }

        @Override
        public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization grant) {
            return new CredentialConsumerRef(TYPE, require(jdbc, grant).route().id());
        }

        @Override
        public void attachBinding(JdbcTemplate jdbc, Authorization grant, CredentialBinding binding) {
            var candidate = require(jdbc, grant);
            var slot = candidate.route().newSlot(candidate.selection(), binding.credentialId());
            if (!slot.matches(binding)) throw failure("SANDBOX_CONTROL_LEGACY_BINDING_MISMATCH");
            var routes = routes(jdbc);
            routes.stage(slot);
            routes.connect(slot, binding);
        }

        @Override
        public boolean bindingMatches(JdbcTemplate jdbc, Authorization grant, CredentialBinding binding) {
            var candidate = require(jdbc, grant);
            return routes(jdbc).slot(candidate.route().owner(), candidate.route().id(), false)
                    .filter(slot -> slot.matches(candidate.route(), candidate.selection()) && slot.matches(binding)
                            && binding.id().equals(slot.bindingId())).isPresent();
        }

        @Override
        public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            return TYPE.equals(source.kind()) && source.owner().equals(binding.scope())
                    && source.owner().equals(binding.consumerScope()) && TYPE.equals(binding.consumer().type())
                    && source.resourceId().equals(binding.consumer().id()) && PURPOSE.equals(binding.purpose())
                    && routes(jdbc).detachStaged(source.owner(), source.resourceId(), binding.id());
        }

        @Override public void finishCutover(JdbcTemplate jdbc) { routes(jdbc).requireComplete(); }

        private Candidate require(JdbcTemplate jdbc, Authorization grant) {
            var routes = routes(jdbc);
            return routes.route(grant.source().owner(), grant.source().resourceId(), true)
                    .map(route -> candidate(routes, route)).filter(candidate -> candidate.authorization().equals(grant))
                    .orElseThrow(() -> failure("SANDBOX_CONTROL_LEGACY_SOURCE_CHANGED"));
        }

        private Candidate candidate(SandboxControlRoutes routes, Route route) {
            var selection = routes.selection(route.provider(), route.snapshot());
            var configured = selection.reference() == null ? null : deployment.references().get(selection.reference());
            var reference = configured != null && configured.permits(route) ? configured : null;
            return new Candidate(route, selection, reference);
        }

        private SandboxControlRoutes routes(JdbcTemplate jdbc) {
            return new SandboxControlRoutes(jdbc, Boolean.TRUE.equals(deployment.allowInsecureE2bForTests()));
        }
    }

    private record Candidate(Route route, Selection selection, LegacyReference reference) {
        Authorization authorization() {
            String revision = Sha256Digests.framed("sandbox-control-adoption-v1", route.digest(), route.templateDigest(),
                    selection.reference(), reference == null ? "missing" : reference.fingerprint());
            var policy = route.newSlot(selection, route.id()).policy();
            return new Authorization(new SourceCoordinate(TYPE, route.owner(), route.id(), null, null, revision),
                    MaterialOrigin.DEPLOYMENT_VARIABLE, route.owner(),
                    new BindingPlan(route.owner(), TYPE, PURPOSE, policy, CredentialAuthenticationScheme.API_KEY, 1, true));
        }
    }
}
