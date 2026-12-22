package io.saasforge.app.credential.upgrade;

import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider;
import io.saasforge.app.credential.httpprovider.HttpProviderRegistrations;
import io.saasforge.app.credential.httpprovider.HttpProviderRegistrations.Registration;
import io.saasforge.app.credential.sandbox.CloudFunctionCredentialInventory;
import io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots;
import io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.Plane;
import io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.Slot;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.ProviderHttpCredentials.Protocol;
import io.saasforge.common.http.ProviderHttpCredentials.Route;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.managedfunction.application.ManagedFunctionControlPlaneProfile;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.origin.PropertySourceOrigin;
import org.springframework.boot.support.SpringApplicationJsonEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import static io.saasforge.app.credential.sandbox.CloudFunctionCredentialSlots.TYPE;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

public final class ManagedFunctionCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    private static final String SOURCE = "SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE";
    public static final long LEGACY_LOCAL_ID = 49060101L;

    @Override public String batchCode() { return TYPE; }

    @Override
    public CredentialAdoptionSource create(Function<String, String> environment) {
        String configured = environment.apply(SOURCE);
        if (configured == null || configured.isBlank()) return new Source(new Deployment(List.of(), null), environment);
        try {
            var file = Path.of(configured);
            if (!file.isAbsolute() || !Files.isRegularFile(file) || Files.size(file) > 262144) throw failure("MANAGED_FUNCTION_LEGACY_REFERENCES_INVALID");
            var mapper = JsonContractSupport.strictMapper().rebuild().findAndAddModules().build();
            return new Source(mapper.readValue(Files.readAllBytes(file), Deployment.class), environment);
        } catch (RuntimeException | java.io.IOException invalid) {
            throw failure("MANAGED_FUNCTION_LEGACY_REFERENCES_INVALID");
        }
    }

    record Deployment(List<CloudReference> cloud, LocalReference local, DisabledLocalDeployment localDisabled) {
        Deployment(List<CloudReference> cloud, LocalReference local) { this(cloud, local, null); }
        Deployment {
            cloud = cloud == null ? List.of() : List.copyOf(cloud);
            if (local != null && localDisabled != null) throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_INVALID");
        }
    }

    private static final String SPRING_APPLICATION_JSON = "SPRING_APPLICATION_JSON";
    private static final List<String> AI_ENABLED_PROPERTIES = List.of("saasforge.ai.enabled", "SAASFORGE_AI_ENABLED", "AI_ENABLED");
    private static final List<String> AI_PROTOCOL_PROPERTIES = List.of("saasforge.ai.protocol", "SAASFORGE_AI_PROTOCOL", "AI_PROTOCOL");

    record DisabledLocalDeployment(String enabledEnv, String protocolEnv) {
        DisabledLocalDeployment {
            if (enabledEnv == null && protocolEnv == null
                    || enabledEnv != null && !knownPropertySource(enabledEnv, AI_ENABLED_PROPERTIES)
                    || protocolEnv != null && !knownPropertySource(protocolEnv, AI_PROTOCOL_PROPERTIES)) {
                throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_INVALID");
            }
        }

        boolean confirmed(Function<String, String> environment) {
            var enabled = effective(environment, AI_ENABLED_PROPERTIES);
            var protocol = effective(environment, AI_PROTOCOL_PROPERTIES);
            if (enabledEnv != null && available(environment.apply(enabledEnv)) && enabled != null && !"false".equals(enabled.value())
                    || protocolEnv != null && available(environment.apply(protocolEnv)) && protocol != null
                        && !"openai-compatible".equals(protocol.value())) {
                throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_CONFLICT");
            }
            if (enabledEnv != null && (enabled == null || !enabledEnv.equals(enabled.name()) || !"false".equalsIgnoreCase(enabled.value()))) {
                return false;
            }
            if (protocolEnv != null && (protocol == null || !protocolEnv.equals(protocol.name()) || !"openai-compatible".equals(protocol.value()))) {
                return false;
            }
            return true;
        }
    }

    private record EffectiveProperty(String name, String value) { }

    private static boolean knownPropertySource(String source, List<String> aliases) {
        return SPRING_APPLICATION_JSON.equals(source) || aliases.contains(source);
    }

    private static EffectiveProperty effective(Function<String, String> environment, List<String> properties) {
        // Reconstruct only the supplied predecessor deployment, never the adoption process's ambient configuration.
        if (!(environment instanceof CredentialAdoptionEnvironment snapshot)) {
            throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_REQUIRED");
        }
        var supplied = new LinkedHashMap<String, Object>(snapshot.values());
        var spring = new StandardEnvironment();
        spring.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        var system = new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, supplied);
        spring.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, system);
        // These are the predecessor application.yml properties, below JSON and direct environment properties.
        var application = new MapPropertySource("predecessor-application", Map.of(
                "saasforge.ai.enabled", "${AI_ENABLED:false}",
                "saasforge.ai.protocol", "${AI_PROTOCOL:openai-compatible}"));
        spring.getPropertySources().addLast(application);
        try {
            new SpringApplicationJsonEnvironmentPostProcessor().postProcessEnvironment(spring, null);
            ConfigurationPropertySources.attach(spring);
            String name = properties.getFirst();
            String value = "saasforge.ai.enabled".equals(name)
                    ? Binder.get(spring).bind(name, Boolean.class).get().toString()
                    : Binder.get(spring).bind(name, String.class).get();
            for (var source : ConfigurationPropertySources.get(spring)) {
                var property = source.getConfigurationProperty(ConfigurationPropertyName.of(name));
                if (property == null) continue;
                if (source.getUnderlyingSource() == application) {
                    // The placeholder may itself come from Spring JSON. Defaults alone are not explicit proof.
                    String alias = properties.getLast();
                    for (var candidate : spring.getPropertySources()) {
                        if (ConfigurationPropertySources.isAttachedConfigurationPropertySource(candidate)
                                || candidate == application || candidate.getProperty(alias) == null) continue;
                        return new EffectiveProperty(candidate == system ? alias : SPRING_APPLICATION_JSON, value);
                    }
                    return null;
                }
                String origin = source.getUnderlyingSource() == system
                        ? ((PropertySourceOrigin) property.getOrigin()).getPropertyName() : SPRING_APPLICATION_JSON;
                return new EffectiveProperty(origin, value);
            }
            return null;
        } catch (RuntimeException invalid) {
            // Boot parsing/binding exceptions may contain the original JSON or values; expose no cause/material.
            throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_INVALID");
        }
    }

    record CloudReference(Long sourceAppId, Long sandboxRouteId, String routeDigest, String targetDigest,
            Long controlSourceId, ManagedFunctionControlPlaneProfile originalProfile, String accountId,
            String controlReference, String accessKeyIdEnv, String secretAccessKeyEnv, String sessionTokenEnv, String sessionExpiryEnv,
            Long runtimeSourceId, String runtimeReference, String runtimeEnv,
            MetadataScope runtimeScope, Long runtimeSourceAppId, String runtimeProvider, String runtimePurpose) {
        CloudReference {
            requireName(accessKeyIdEnv);
            requireName(secretAccessKeyEnv);
            requireName(runtimeEnv);
            if (runtimeScope != MetadataScope.APP && runtimeScope != MetadataScope.GLOBAL
                    || runtimeScope == MetadataScope.APP && !Objects.equals(runtimeSourceAppId, sourceAppId)
                    || runtimeScope == MetadataScope.GLOBAL && runtimeSourceAppId != null
                    || !"cloud-function".equals(runtimeProvider) || !"cloud-function-runtime-invocation".equals(runtimePurpose)) {
                throw failure("MANAGED_FUNCTION_LEGACY_RUNTIME_REFERENCE_INVALID");
            }
            if ((sessionTokenEnv == null) != (sessionExpiryEnv == null)) throw failure("MANAGED_FUNCTION_LEGACY_STS_EXPIRY_REQUIRED");
            if (sessionTokenEnv != null) {
                requireName(sessionTokenEnv);
                requireName(sessionExpiryEnv);
            }
            if (originalProfile == null || !Objects.equals(controlReference, originalProfile.credentialReference())
                    || !originalProfile.allowsAccount(accountId)) throw failure("MANAGED_FUNCTION_LEGACY_CONTROL_PROFILE_INVALID");
        }

        boolean matches(CloudFunctionCredentialInventory.Target target) {
            return target.appId().equals(sourceAppId) && target.routeId().equals(sandboxRouteId) && target.routeDigest().equals(routeDigest)
                    && CloudFunctionCredentialSlots.targetDigest(target.target()).equals(targetDigest)
                    && target.runtimeReference().equals(runtimeReference) && originalProfile.matches(target.target());
        }
    }

    /** Effective predecessor properties. Each value is the name carrying that level's effective value. */
    record LocalReference(String providerCode, String baseUrl, String functionCode, String managedPropertyEnv,
            String springOpenAiPropertyEnv, String directOpenAiEnv, Boolean enabled, String protocol) {
        LocalReference(String providerCode, String baseUrl, String functionCode, String managedPropertyEnv,
                String springOpenAiPropertyEnv, String directOpenAiEnv) {
            this(providerCode, baseUrl, functionCode, managedPropertyEnv, springOpenAiPropertyEnv, directOpenAiEnv, true, "managed-function");
        }

        LocalReference {
            if (!Boolean.TRUE.equals(enabled) || !"managed-function".equals(protocol)) {
                throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_INVALID");
            }
            if (managedPropertyEnv != null) requireName(managedPropertyEnv);
            if (springOpenAiPropertyEnv != null) requireName(springOpenAiPropertyEnv);
            if (directOpenAiEnv != null && !"AI_OPENAI_COMPATIBLE_API_KEY".equals(directOpenAiEnv)) {
                throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_SOURCE_INVALID");
            }
        }

        List<String> precedence() {
            return java.util.stream.Stream.of(managedPropertyEnv, springOpenAiPropertyEnv, directOpenAiEnv)
                    .filter(Objects::nonNull).toList();
        }
    }

    private record Source(Deployment deployment, Function<String, String> environment) implements CredentialAdoptionSource {
        @Override public String batchCode() { return TYPE; }
        @Override public String stageVersion() { return CloudFunctionCredentialSlots.STAGE; }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            return candidates(jdbc).stream().map(candidate -> new InventoryItem(candidate.authorization(),
                    candidate.variables().stream().allMatch(name -> available(environment.apply(name))))).toList();
        }

        @Override
        public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job, sandbox_instance, sandbox_operation, sandbox_provider_route, managed_function_route,
                        managed_function_route_target, ai_invocation, http_provider_registration, http_provider_credential_binding,
                        managed_function_credential_slot in share row exclusive mode
                    """);
        }

        @Override
        public boolean quiescent(JdbcTemplate jdbc) {
            return Boolean.TRUE.equals(jdbc.queryForObject("""
                    select not exists(select 1 from sandbox_operation o join sandbox_instance i
                        on i.id=o.sandbox_id and i.source_app_id=o.source_app_id and i.tenant_id=o.tenant_id
                        where i.provider_code='cloud-function' and (o.status in ('IN_FLIGHT','ACCEPTED') or exists (
                            select 1 from async_job j where j.execution_scope='APP' and j.source_app_id=o.source_app_id
                              and j.tenant_id=o.tenant_id and j.job_type='sandbox.operation.delivery'
                              and j.biz_type='sandbox_operation' and j.biz_id=o.id::text
                              and j.status in ('PENDING','RUNNING','WAITING_RETRY','WAITING_INPUT','WAITING_CALLBACK')
                        ))) and not exists(select 1 from ai_invocation i where i.provider_code=?
                            and i.status in ('PENDING','RUNNING'))
                    """, Boolean.class, deployment.local() == null ? null : deployment.local().providerCode()));
        }

        @Override
        public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            var selected = candidate(jdbc, authorization);
            var values = selected.variables().stream().map(environment).toList();
            if (values.isEmpty() || values.stream().anyMatch(value -> !available(value))) throw failure("MANAGED_FUNCTION_LEGACY_MATERIAL_UNAVAILABLE");
            try {
                if (selected.registration() != null) return new CredentialMaterial.ApiKey(values.getFirst());
                if (selected.slot().plane() == Plane.RUNTIME) {
                    if (values.getFirst().length() < 16) throw failure("MANAGED_FUNCTION_LEGACY_RUNTIME_TOKEN_INVALID");
                    return new CredentialMaterial.BearerToken(values.getFirst(), null);
                }
                Instant expiresAt = values.size() == 4 ? Instant.parse(values.get(3)) : null;
                if (expiresAt != null && !Instant.now().isBefore(expiresAt)) throw failure("MANAGED_FUNCTION_LEGACY_STS_EXPIRED");
                return new CredentialMaterial.CloudAccessKey(CredentialMaterial.CloudVendor.ALIYUN, values.get(0), values.get(1),
                        values.size() == 4 ? values.get(2) : null, expiresAt);
            } catch (RuntimeException invalid) {
                throw failure("MANAGED_FUNCTION_LEGACY_MATERIAL_INVALID");
            }
        }

        @Override
        public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            var selected = candidate(jdbc, authorization);
            return selected.slot() == null ? selected.registration().consumer() : selected.slot().consumer();
        }

        @Override
        public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var selected = candidate(jdbc, authorization);
            if (selected.slot() == null) {
                var registry = new HttpProviderRegistrations(jdbc);
                var registration = selected.registration();
                var existing = registry.current(registration.route().id());
                if (existing.isEmpty()) registry.insert(registration, null, binding.boundBy().executionReference());
                else if (!existing.orElseThrow().equals(registration)) throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_SOURCE_CHANGED");
                registry.attach(registration, binding);
                return;
            }
            var slots = new CloudFunctionCredentialSlots(jdbc);
            var slot = selected.slot().withCredential(binding.credentialId());
            slots.stage(slot);
            slots.connect(slot, binding);
        }

        @Override
        public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var selected = candidate(jdbc, authorization);
            if (selected.slot() == null) {
                var registry = new HttpProviderRegistrations(jdbc);
                var registration = selected.registration();
                return registration.matches(binding) && registry.find(registration.route().id(), registration.route().revision())
                        .filter(registration::equals).flatMap(registry::binding).filter(binding.id()::equals).isPresent();
            }
            var slot = selected.slot();
            return new CloudFunctionCredentialSlots(jdbc).find(slot.appId(), slot.sandboxRouteId(), slot.functionCode(), slot.target(),
                    slot.plane(), false).filter(actual -> actual.matches(binding) && binding.id().equals(actual.bindingId())
                    && actual.id().equals(slot.id()) && actual.policy().equals(slot.policy())).isPresent();
        }

        @Override
        public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            if (!TYPE.equals(source.kind()) || !source.owner().equals(binding.scope())
                    || !source.resourceId().equals(binding.consumer().id())) return false;
            if (HttpProviderRegistrations.TYPE.equals(binding.consumer().type())) {
                var registry = new HttpProviderRegistrations(jdbc);
                boolean removed = registry.findHistorical(binding.consumer().id(), binding.consumerPolicy().revision())
                        .filter(registration -> registration.route().protocol() == Protocol.MANAGED_FUNCTION_OPENAI)
                        .filter(registration -> registration.matches(binding)).isPresent() && registry.detach(binding);
                if (removed) registry.retireStagedRegistration(binding);
                return removed;
            }
            if (!TYPE.equals(binding.consumer().type())) return false;
            return new CloudFunctionCredentialSlots(jdbc).detachStaged(source.owner().appId(), source.resourceId(), binding.id());
        }

        @Override
        public void finishCutover(JdbcTemplate jdbc, long adoptionAttempt, String executionReference) {
            var slots = new CloudFunctionCredentialSlots(jdbc);
            var inventory = new CloudFunctionCredentialInventory(jdbc);
            slots.requireComplete(inventory);
            var publications = jdbc.query("""
                    select r.app_id,r.id,r.version_no,r.route_digest,
                        jsonb_agg(distinct s.target_digest order by s.target_digest)::text
                    from sandbox_provider_route r
                    join managed_function_credential_slot s on s.app_id=r.app_id and s.sandbox_route_id=r.id
                        and s.sandbox_route_digest=r.route_digest and s.plane='CONTROL' and s.material_scope='APP'
                    join credential_import_entry e on e.source_id=s.id and e.target_consumer_id=s.id
                        and e.source_kind=? and e.target_consumer_type=? and e.status='VERIFIED'
                        and e.source_owner_scope='APP' and e.app_id=s.app_id
                        and e.target_owner_scope='APP' and e.target_app_id=s.app_id
                        and e.target_binding_id=s.binding_id and e.target_credential_id=s.credential_id
                    join credential_adoption_batch a on a.id=e.adoption_attempt_id and a.batch_code=e.adoption_batch_code
                        and a.manifest_sha256=e.manifest_sha256 and a.id=? and a.batch_code=? and a.stage_version=?
                        and a.execution_scope='PLATFORM' and a.state='VERIFIED' and a.superseded_by_attempt_id is null
                    where r.enabled and r.metadata_scope='APP' and r.provider_code='cloud-function'
                    group by r.id
                    """, (row, index) -> new ProtectivePublication(row.getLong(1), row.getLong(2), row.getLong(3),
                    row.getString(4), row.getString(5)), TYPE, TYPE, adoptionAttempt, batchCode(), stageVersion());
            for (var publication : publications) {
                jdbc.update("""
                        insert into sandbox_cloud_function_publication(id,app_id,sandbox_route_id,route_version_no,
                            route_digest,target_digests,dispatch_authorized,published_by_type,published_by_id,published_at,
                            recording_reference)
                        select ?,app_id,id,version_no,route_digest,cast(? as jsonb),false,updated_by_type,updated_by_id,
                            updated_at,?
                        from sandbox_provider_route where app_id=? and id=? and version_no=? and route_digest=?
                        on conflict (app_id,sandbox_route_id,route_version_no) do nothing
                        """, MybatisPlusIdGenerator.nextId(), publication.targets(), executionReference, publication.appId(),
                        publication.routeId(), publication.routeVersion(), publication.routeDigest());
            }
            slots.requireFrozen(inventory);
        }

        private record ProtectivePublication(long appId, long routeId, long routeVersion, String routeDigest, String targets) { }

        private SourceCandidate candidate(JdbcTemplate jdbc, Authorization authorization) {
            return candidates(jdbc).stream().filter(item -> item.authorization().equals(authorization)).findFirst()
                    .orElseThrow(() -> failure("MANAGED_FUNCTION_LEGACY_SOURCE_CHANGED"));
        }

        private List<SourceCandidate> candidates(JdbcTemplate jdbc) {
            var inventory = new CloudFunctionCredentialInventory(jdbc);
            List<SourceCandidate> result = new ArrayList<>();
            for (var target : inventory.eligible()) {
                var matching = deployment.cloud().stream().filter(reference -> reference.matches(target)).toList();
                if (matching.size() != 1) throw failure("MANAGED_FUNCTION_LEGACY_EXACT_TARGET_REQUIRED");
                var reference = matching.getFirst();
                var controlVariables = new ArrayList<>(List.of(reference.accessKeyIdEnv(), reference.secretAccessKeyEnv()));
                if (reference.sessionTokenEnv() != null) {
                    controlVariables.add(reference.sessionTokenEnv());
                    controlVariables.add(reference.sessionExpiryEnv());
                }
                result.add(cloud(target, reference, Plane.CONTROL, reference.controlSourceId(), controlVariables));
                result.add(cloud(target, reference, Plane.RUNTIME, reference.runtimeSourceId(), List.of(reference.runtimeEnv())));
            }
            boolean localTarget = inventory.hasLocalTarget("ai.chat-completion");
            if (localTarget && deployment.local() == null
                    && (deployment.localDisabled() == null || !deployment.localDisabled().confirmed(environment))) {
                throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_REQUIRED");
            }
            if (deployment.local() != null) {
                var local = deployment.local();
                if (!"ai.chat-completion".equals(local.functionCode())) throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_FUNCTION_INVALID");
                if (localTarget) {
                    var enabled = effective(environment, AI_ENABLED_PROPERTIES);
                    var protocol = effective(environment, AI_PROTOCOL_PROPERTIES);
                    if (enabled != null && !"true".equalsIgnoreCase(enabled.value())
                            || protocol != null && !"managed-function".equals(protocol.value())) {
                        throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_CONFLICT");
                    }
                    var endpoint = OpenAiCompatibleModelProvider.chatCompletionsUri(URI.create(local.baseUrl()));
                    if (!"https".equalsIgnoreCase(endpoint.getScheme())) throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_ENDPOINT_INVALID");
                    var route = new Route(LEGACY_LOCAL_ID, 1, MetadataOwner.global(), Protocol.MANAGED_FUNCTION_OPENAI, local.providerCode(), endpoint);
                    var registration = new Registration(route, CredentialAuthenticationScheme.API_KEY);
                    var selected = local.precedence().stream().filter(name -> available(environment.apply(name))).findFirst();
                    if (selected.isPresent()) {
                        var scope = registration.scope();
                        String revision = Sha256Digests.framed("managed-function-local-openai-v1", endpoint.toASCIIString(), local.providerCode(),
                                local.functionCode(), selected.orElseThrow(), String.join(",", local.precedence()));
                        result.add(new SourceCandidate(null, registration, List.of(selected.orElseThrow()),
                                new Authorization(new SourceCoordinate(TYPE, scope, LEGACY_LOCAL_ID, null, null, revision),
                                        MaterialOrigin.DEPLOYMENT_VARIABLE, scope, new BindingPlan(scope, registration.consumer().type(),
                                                registration.purpose(), registration.policy(), registration.scheme(), 1, false))));
                    } else {
                        throw failure("MANAGED_FUNCTION_LEGACY_LOCAL_MATERIAL_UNAVAILABLE");
                    }
                }
            }
            if (result.stream().map(item -> item.authorization().source().resourceId()).distinct().count() != result.size()) {
                throw failure("MANAGED_FUNCTION_LEGACY_DUPLICATE_SOURCE");
            }
            return List.copyOf(result);
        }

        private static SourceCandidate cloud(CloudFunctionCredentialInventory.Target target, CloudReference reference,
                Plane plane, Long id, List<String> variables) {
            if (id == null || id <= 0) throw failure("MANAGED_FUNCTION_LEGACY_SOURCE_ID_INVALID");
            boolean control = plane == Plane.CONTROL;
            var slot = new Slot(id, target.appId(), target.routeId(), target.routeDigest(), target.function(), target.target(), plane,
                    control ? reference.originalProfile() : null, control ? reference.accountId() : null,
                    control ? reference.controlReference() : reference.runtimeReference(), id, null,
                    control ? MetadataScope.APP : reference.runtimeScope());
            var scope = slot.credentialOwner();
            String revision = Sha256Digests.framed("managed-function-legacy-reference-v1", slot.policy().securityConfigurationDigest(),
                    String.join(",", variables));
            return new SourceCandidate(slot, null, variables, new Authorization(new SourceCoordinate(TYPE, scope, id, null, null, revision),
                    MaterialOrigin.DEPLOYMENT_VARIABLE, scope,
                    new BindingPlan(scope, TYPE, plane.purpose(), slot.policy(), plane.scheme(), 1, true)));
        }
    }

    private record SourceCandidate(Slot slot, Registration registration, List<String> variables, CredentialAdoptionSource.Authorization authorization) { }

    private static void requireName(String value) {
        if (value == null || !value.matches("[A-Z_][A-Z0-9_]{0,127}")) throw failure("MANAGED_FUNCTION_LEGACY_ENV_REFERENCE_INVALID");
    }

    private static boolean available(String value) { return value != null && !value.isBlank(); }
}
