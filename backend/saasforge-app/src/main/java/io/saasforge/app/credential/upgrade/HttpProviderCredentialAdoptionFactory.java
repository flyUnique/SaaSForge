package io.saasforge.app.credential.upgrade;

import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider;
import io.saasforge.app.credential.httpprovider.HttpProviderCutover;
import io.saasforge.app.credential.httpprovider.HttpProviderRegistrations;
import io.saasforge.app.credential.httpprovider.HttpProviderRegistrations.Registration;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.http.ProviderHttpCredentials.Protocol;
import io.saasforge.common.http.ProviderHttpCredentials.Route;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.metadata.MetadataOwner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import static io.saasforge.app.credential.httpprovider.HttpProviderRegistrations.PURPOSE;
import static io.saasforge.app.credential.httpprovider.HttpProviderRegistrations.TYPE;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

public final class HttpProviderCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    @Override public String batchCode() { return HttpProviderCutover.BATCH; }

    @Override
    public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, new ThreadLocal<>());
    }

    private record Candidate(Registration registration, String secretVariable, CredentialAdoptionSource.Authorization authorization) { }

    private record Source(Function<String, String> environment, ThreadLocal<List<Candidate>> frozen) implements CredentialAdoptionSource {
        @Override public String batchCode() { return HttpProviderCutover.BATCH; }
        @Override public String stageVersion() { return HttpProviderCutover.STAGE; }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            List<Candidate> candidates = candidates();
            if (TransactionSynchronizationManager.isSynchronizationActive()
                    && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                frozen.set(candidates);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) { frozen.remove(); }
                });
            }
            return candidates.stream().map(item -> new InventoryItem(item.authorization(),
                    present(environment.apply(item.secretVariable())))).toList();
        }

        @Override
        public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table agent_run, ai_invocation, async_job, file_parse_debug_run, file_parse_flow_run,
                        file_parse_request, file_parse_tool_debug_run, ocr_recognition, http_provider_registration,
                        http_provider_credential_binding in share row exclusive mode
                    """);
        }

        @Override
        public boolean quiescent(JdbcTemplate jdbc) {
            var candidates = frozen.get() == null ? candidates() : frozen.get();
            for (var candidate : candidates) {
                var route = candidate.registration().route();
                boolean ai = route.protocol() == Protocol.OPENAI_COMPATIBLE;
                if (Boolean.TRUE.equals(jdbc.queryForObject(ai ? """
                        select exists(select 1 from ai_invocation where provider_code=? and status='RUNNING')
                            or exists(select 1 from agent_run where status='RUNNING')
                        """ : """
                        select exists(select 1 from ocr_recognition r left join async_job j on j.job_id=r.async_job_id
                            and j.tenant_id=r.tenant_id and j.source_app_id=r.source_app_id
                            where r.provider_code=? and (r.native_state='DISPATCHED' or j.status='RUNNING'))
                        """, Boolean.class, route.code()))) return false;
                if (Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from file_parse_request where status='PROCESSING')
                            or exists(select 1 from file_parse_debug_run where state='RUNNING')
                            or exists(select 1 from file_parse_flow_run where state='RUNNING')
                            or exists(select 1 from file_parse_tool_debug_run where state='RUNNING')
                        """, Boolean.class))) return false;
            }
            return true;
        }

        @Override
        public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            var item = candidate(authorization);
            CredentialMaterial.ApiKey material;
            try {
                material = new CredentialMaterial.ApiKey(environment.apply(item.secretVariable()));
            } catch (RuntimeException rejected) {
                throw failure("HTTP_PROVIDER_LEGACY_MATERIAL_INVALID");
            }
            String query = item.registration().route().endpoint().getRawQuery();
            String value = material.key();
            if (query != null && (query.contains(value) || value.regionMatches(true, 0, "Bearer ", 0, 7)
                    && query.contains(value.substring(7)))) throw failure("HTTP_PROVIDER_LEGACY_OCR_QUERY_MATERIAL");
            return material;
        }

        @Override
        public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return candidate(authorization).registration().consumer();
        }

        @Override
        public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var registration = candidate(authorization).registration();
            var registry = new HttpProviderRegistrations(jdbc);
            var current = registry.current(registration.route().id());
            if (current.isEmpty()) registry.insert(registration, null, binding.boundBy().executionReference());
            else if (!current.orElseThrow().equals(registration)) throw failure("HTTP_PROVIDER_LEGACY_ROUTE_CHANGED");
            registry.attach(registration, binding);
        }

        @Override
        public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var registration = candidate(authorization).registration();
            var registry = new HttpProviderRegistrations(jdbc);
            return registration.matches(binding) && registry.find(registration.route().id(), registration.route().revision())
                    .filter(registration::equals).flatMap(registry::binding).filter(binding.id()::equals).isPresent();
        }

        @Override
        public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            var registry = new HttpProviderRegistrations(jdbc);
            boolean removed = source.owner().equals(CredentialScope.global()) && source.resourceId().equals(binding.consumer().id())
                    && registry.findHistorical(binding.consumer().id(), binding.consumerPolicy().revision())
                    .filter(registration -> registration.matches(binding)).isPresent() && registry.detach(binding);
            if (removed) registry.retireStagedRegistration(binding);
            return removed;
        }

        private Candidate candidate(Authorization authorization) {
            var inventory = frozen.get();
            if (inventory == null) throw failure("HTTP_PROVIDER_LEGACY_INVENTORY_UNFENCED");
            return inventory.stream().filter(item -> item.authorization().equals(authorization)).findFirst()
                    .orElseThrow(() -> failure("HTTP_PROVIDER_LEGACY_INVENTORY_UNFENCED"));
        }

        private List<Candidate> candidates() {
            try {
                var result = new ArrayList<Candidate>();
                if (enabled("AI_ENABLED") && "openai-compatible".equals(value("AI_PROTOCOL", "openai-compatible"))) {
                    String name = secretVariable("AI_OPENAI_COMPATIBLE_API_KEY");
                    URI base = URI.create(value("AI_OPENAI_COMPATIBLE_BASE_URL", null));
                    URI endpoint = OpenAiCompatibleModelProvider.chatCompletionsUri(base);
                    URI agentEndpoint = OpenAiCompatibleModelProvider.agentScopeChatCompletionsUri(base);
                    String code = value("AI_PROVIDER", null);
                    result.add(candidate(HttpProviderCutover.LEGACY_AI_ID, Protocol.OPENAI_COMPATIBLE, code, endpoint, name));
                    if (!endpoint.equals(agentEndpoint)) {
                        result.add(candidate(HttpProviderCutover.LEGACY_AGENT_ID, Protocol.OPENAI_COMPATIBLE, code, agentEndpoint, name));
                    }
                }
                if (enabled("OCR_ENABLED")) legacyOcr().ifPresent(result::add);
                return List.copyOf(result);
            } catch (IllegalArgumentException | NullPointerException rejected) {
                throw failure("HTTP_PROVIDER_LEGACY_INVENTORY_INVALID");
            }
        }

        private java.util.Optional<Candidate> legacyOcr() {
            String endpoint = value("OCR_CUSTOM_HTTP_BASE_URL", null);
            String mode = value("OCR_CUSTOM_HTTP_AUTH_MODE", null);
            String name = secretVariable("OCR_CUSTOM_HTTP_AUTHORIZATION");
            boolean material = present(environment.apply(name));
            if (endpoint == null && mode == null && !material
                    && !"custom-http".equals(value("OCR_PROVIDER", null))) return java.util.Optional.empty();
            if (mode == null || !Set.of("ANONYMOUS", "AUTHENTICATED").contains(mode)) {
                throw failure("HTTP_PROVIDER_LEGACY_OCR_MODE_REQUIRED");
            }
            if (endpoint == null) throw failure("HTTP_PROVIDER_LEGACY_OCR_TARGET_REQUIRED");
            if ("ANONYMOUS".equals(mode)) {
                if (material) throw failure("HTTP_PROVIDER_LEGACY_OCR_MODE_CONFLICT");
                URI uri = URI.create(endpoint);
                if (uri.getHost() == null || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
                    throw failure("HTTP_PROVIDER_LEGACY_OCR_TARGET_REQUIRED");
                }
                return java.util.Optional.empty();
            }
            if (!material) throw failure("HTTP_PROVIDER_LEGACY_OCR_MATERIAL_REQUIRED");
            try {
                URI uri = URI.create(endpoint);
                if (uri.getRawQuery() != null && !enabled("HTTP_PROVIDER_LEGACY_OCR_PUBLIC_QUERY")) {
                    throw failure("HTTP_PROVIDER_LEGACY_OCR_QUERY_APPROVAL_REQUIRED");
                }
                return java.util.Optional.of(candidate(HttpProviderCutover.LEGACY_OCR_ID, Protocol.CUSTOM_OCR, "custom-http", uri, name));
            } catch (IllegalArgumentException invalid) {
                throw failure("HTTP_PROVIDER_LEGACY_OCR_INSECURE_TARGET");
            }
        }

        private Candidate candidate(long id, Protocol protocol, String code, URI endpoint, String secretVariable) {
            var owner = CredentialScope.global();
            // Custom HTTP used a literal Authorization field. Keeping it literal preserves the exact predecessor bytes.
            var scheme = CredentialAuthenticationScheme.API_KEY;
            var registration = new Registration(new Route(id, 1, MetadataOwner.global(), protocol, code, endpoint), scheme);
            String revision = "v1-" + Sha256Digests.framed(registration.policy().securityConfigurationDigest(), secretVariable);
            var authorization = new Authorization(new SourceCoordinate(TYPE, owner, id, null, null, revision),
                    MaterialOrigin.DEPLOYMENT_VARIABLE, owner, new BindingPlan(owner, TYPE, PURPOSE, registration.policy(), scheme, 1, false));
            return new Candidate(registration, secretVariable, authorization);
        }

        private boolean enabled(String key) {
            return switch (value(key, "false").toLowerCase(java.util.Locale.ROOT)) {
                case "true" -> true;
                case "false" -> false;
                default -> throw failure("HTTP_PROVIDER_LEGACY_INVENTORY_INVALID");
            };
        }

        private String value(String key, String fallback) {
            String override = environment.apply("SAASFORGE_" + key);
            String standard = environment.apply(key);
            if (present(override) && present(standard) && !override.equals(standard)) throw failure("HTTP_PROVIDER_LEGACY_INVENTORY_AMBIGUOUS");
            return present(override) ? override : present(standard) ? standard : fallback;
        }

        private String secretVariable(String key) {
            // Reading the selected material and proving it matches the operator authorization happens only in readMaterial.
            boolean override = present(environment.apply("SAASFORGE_" + key));
            if (override && present(environment.apply(key))) throw failure("HTTP_PROVIDER_LEGACY_SOURCE_AMBIGUOUS");
            return override ? "SAASFORGE_" + key : key;
        }
    }

    private static boolean present(String value) { return value != null && !value.isBlank(); }
}
