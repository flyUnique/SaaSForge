package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget;
import io.saasforge.app.credential.esignbao.ManagedEsignbaoConfiguration;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.CALLBACK;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.GLOBAL;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.OUTBOUND;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.SCHEME;
import static io.saasforge.app.credential.esignbao.EsignbaoCredentialTarget.TYPE;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.digest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Imports authorized material references from a captured effective deployment, without starting the legacy provider. */
public final class EsignbaoCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    static final String EFFECTIVE_CONFIG = "SAASFORGE_ESIGNBAO_LEGACY_INVENTORY";
    private static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_SECRET_BYTES = 16 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    @Override
    public String batchCode() { return ManagedEsignbaoConfiguration.BATCH; }

    @Override
    public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, new ThreadLocal<>());
    }

    record Reference(String environmentVariable, String file) {
        Reference {
            if ((environmentVariable == null) == (file == null)
                    || environmentVariable != null && !environmentVariable.matches("[A-Z][A-Z0-9_]{0,127}")
                    || file != null && !Path.of(file).isAbsolute()) throw failure("ESIGNBAO_SOURCE_REFERENCE_INVALID");
        }

        boolean available(Function<String, String> environment) {
            if (environmentVariable != null) return text(environment.apply(environmentVariable));
            return Files.isRegularFile(Path.of(file), LinkOption.NOFOLLOW_LINKS) && Files.isReadable(Path.of(file));
        }

        String read(Function<String, String> environment) throws IOException {
            if (environmentVariable != null) {
                String value = environment.apply(environmentVariable);
                if (!text(value) || value.length() > MAX_SECRET_BYTES) throw failure("ESIGNBAO_MATERIAL_UNAVAILABLE");
                return value;
            }
            byte[] bytes = readBounded(Path.of(file), MAX_SECRET_BYTES);
            try {
                String value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                if (!text(value)) throw failure("ESIGNBAO_MATERIAL_UNAVAILABLE");
                return value.replaceFirst("\\r?\\n\\z", "");
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    record FlowProof(Long tenantId, Long sourceAppId, Long flowId, long versionNo, String providerFlowId, String providerFileId) { }

    record EffectiveDeployment(String provider, String providerAppId, String baseUrl, String callbackUrl, Long revision,
            EsignbaoCredentialTarget.Configuration configuration, Reference outbound, Reference callback,
            List<Long> authorizedApps, List<FlowProof> existingFlows) { }

    private record Candidate(EffectiveDeployment deployment, EsignbaoCredentialTarget expected,
            List<FlowProof> flows, List<CredentialAdoptionSource.Authorization> authorizations, List<Long> apps) { }

    private record Source(Function<String, String> environment, ThreadLocal<Candidate> frozen) implements CredentialAdoptionSource {
        @Override public String batchCode() { return ManagedEsignbaoConfiguration.BATCH; }
        @Override public String stageVersion() { return ManagedEsignbaoConfiguration.STAGE; }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            Candidate current = scan(jdbc);
            if (current == null) return List.of();
            if (TransactionSynchronizationManager.isSynchronizationActive()
                    && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                frozen.set(current);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) { frozen.remove(); }
                });
            }
            return current.authorizations().stream().map(authorization ->
                    new InventoryItem(authorization, reference(current, authorization).available(environment))).toList();
        }

        @Override
        public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job, esign_flow, esign_signer, esignbao_provider_revision, esignbao_provider_selection,
                        esignbao_provider_app_grant, esignbao_execution_pin, esignbao_provider_effect in share row exclusive mode
                    """);
        }

        @Override
        public boolean quiescent(JdbcTemplate jdbc) {
            return Boolean.TRUE.equals(jdbc.queryForObject("""
                    select not exists (select 1 from async_job where job_type in
                        ('esign_prepare_flow','esign_archive_signed_file','contract_generate',
                         'contract_template_preview','contract_installation_preview') and status='RUNNING')
                    and not exists (select 1 from esignbao_provider_effect where status='ADMITTED')
                    """, Boolean.class));
        }

        @Override
        public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            Candidate current = candidate(authorization);
            try {
                byte[] key = reference(current, authorization).read(environment).getBytes(StandardCharsets.UTF_8);
                try {
                    return new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.NATIVE_HMAC_SHA256,
                            Base64.getEncoder().encodeToString(key));
                } finally {
                    Arrays.fill(key, (byte) 0);
                }
            } catch (IOException | RuntimeException denied) {
                throw failure("ESIGNBAO_MATERIAL_UNAVAILABLE");
            }
        }

        @Override
        public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return registered(jdbc, candidate(authorization)).consumer();
        }

        @Override
        public CredentialConsumerRef prepareConsumer(JdbcTemplate jdbc, Authorization authorization, String executionReference) {
            var current = candidate(authorization);
            var target = current.expected();
            jdbc.update("""
                    insert into esignbao_provider_revision(id,owner_scope,provider_app_id,api_origin,callback_url,public_configuration,
                        revision_no,created_by_type,created_at,registration_execution_ref)
                    values(?,'GLOBAL',?,?,?,?::jsonb,?,'SYSTEM',clock_timestamp(),?) on conflict do nothing
                    """, MybatisPlusIdGenerator.nextId(), target.providerAppId(), target.apiOrigin().toASCIIString(),
                    target.callbackUrl().toASCIIString(), JSON.writeValueAsString(target.configuration()), target.revision(), executionReference);
            return registered(jdbc, current).consumer();
        }

        @Override
        public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            if (!bindingMatches(jdbc, authorization, binding)) throw failure("ESIGNBAO_LEGACY_BINDING_CHANGED");
        }

        @Override
        public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var target = registered(jdbc, candidate(authorization));
            return target.owns(binding, authorization.binding().purpose()) && binding.fixedMaterialVersion().equals(1L);
        }

        @Override
        public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            if (!GLOBAL.equals(binding.scope()) || !GLOBAL.equals(binding.consumerScope())
                    || !TYPE.equals(binding.consumer().type()) || !TYPE.equals(source.kind())
                    || !(OUTBOUND.equals(binding.purpose()) || CALLBACK.equals(binding.purpose()))) return false;
            return Boolean.TRUE.equals(jdbc.queryForObject("""
                    select not exists(select 1 from esignbao_provider_selection where revision_id=?)
                    and not exists(select 1 from esignbao_execution_pin where revision_id=? or binding_id=?)
                    and not exists(select 1 from esignbao_provider_effect where revision_id=? or binding_id=?)
                    """, Boolean.class, binding.consumer().id(), binding.consumer().id(), binding.id(), binding.consumer().id(), binding.id()));
        }

        @Override
        public void finishCutover(JdbcTemplate jdbc, String executionReference) {
            var current = frozen.get();
            if (current == null) throw failure("ESIGNBAO_SOURCE_UNFENCED");
            var target = registered(jdbc, current);
            var outbound = jdbc.query("""
                    select id,binding_generation from credential_binding where consumer_owner_scope='GLOBAL'
                        and consumer_type=? and consumer_id=? and use_purpose=? and status='ACTIVE'
                    """, (row, i) -> new OutboundBinding(row.getLong(1), row.getLong(2)),
                    TYPE, target.id(), OUTBOUND).stream().findFirst().orElseThrow(() -> failure("ESIGNBAO_LEGACY_BINDING_CHANGED"));
            if (!activeFlows(jdbc).equals(current.flows())) throw failure("ESIGNBAO_LEGACY_FLOWS_CHANGED");
            for (Long app : current.apps()) {
                int added = jdbc.update("""
                        insert into esignbao_provider_app_grant(app_id,revision_id,granted_by_type,granted_at,grant_execution_ref)
                        select id,?,'SYSTEM',clock_timestamp(),? from sys_app where id=? and status='ACTIVE'
                        on conflict do nothing
                        """, target.id(), executionReference, app);
                if (added != 1) throw failure("ESIGNBAO_APP_GRANT_CHANGED");
            }
            for (var flow : current.flows()) {
                int added = jdbc.update("""
                        insert into esignbao_execution_pin(tenant_id,source_app_id,owner_kind,owner_id,revision_id,binding_id,
                            binding_generation,pinned_at) values(?,?,'FLOW',?,?,?,?,clock_timestamp()) on conflict do nothing
                        """, flow.tenantId(), flow.sourceAppId(), flow.flowId(), target.id(), outbound.id(), outbound.generation());
                if (added != 1) throw failure("ESIGNBAO_LEGACY_FLOWS_CHANGED");
            }
            int selected = jdbc.update("""
                    insert into esignbao_provider_selection(id,owner_scope,revision_id,version_no,created_by_type,created_at,
                        updated_by_type,updated_at,execution_reference)
                    values(?,'GLOBAL',?,0,'SYSTEM',clock_timestamp(),'SYSTEM',clock_timestamp(),?) on conflict do nothing
                    """, MybatisPlusIdGenerator.nextId(), target.id(), executionReference);
            if (selected != 1) throw failure("ESIGNBAO_LEGACY_SELECTION_CHANGED");
        }

        private Candidate scan(JdbcTemplate jdbc) {
            var flows = activeFlows(jdbc);
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from esign_flow f where f.provider='ESIGNBAO' and f.status='PREPARING'
                        and f.provider_flow_id is null and f.provider_file_id is null
                        and not exists(select 1 from async_job j where j.tenant_id=f.tenant_id and j.source_app_id=f.source_app_id
                            and j.job_type='esign_prepare_flow' and j.biz_type='esign_flow' and j.biz_id=f.id::text
                            and j.payload->>'flowId'=f.id::text and j.status='PENDING' and j.attempts=0))
                    or exists(select 1 from async_job where job_type in
                        ('contract_generate','contract_template_preview','contract_installation_preview')
                        and status in ('PENDING','RUNNING','WAITING_RETRY','WAITING_CALLBACK','WAITING_INPUT')
                        and attempts>0 and exists(select 1 from jsonb_array_elements(steps_payload) step
                            where step->>'stepName'='esign-document-upload'))
                    """, Boolean.class))) throw failure("ESIGNBAO_LEGACY_EFFECT_UNPROVEN");
            var deployment = deployment();
            if (!"esignbao".equalsIgnoreCase(deployment.provider())) {
                if (!flows.isEmpty()) throw failure("ESIGNBAO_LEGACY_DEPLOYMENT_REQUIRED");
                return null;
            }
            try {
                var target = new EsignbaoCredentialTarget(1L, Objects.requireNonNull(deployment.revision()), deployment.providerAppId(),
                        URI.create(deployment.baseUrl()), URI.create(deployment.callbackUrl()), deployment.configuration());
                if (deployment.outbound() == null) throw failure("ESIGNBAO_SOURCE_REFERENCE_INVALID");
                var apps = deployment.authorizedApps().stream().distinct().sorted().toList();
                if (apps.isEmpty() || apps.size() != deployment.authorizedApps().size() || apps.stream().anyMatch(app -> app <= 0)) {
                    throw failure("ESIGNBAO_APP_GRANT_CHANGED");
                }
                var explicit = deployment.existingFlows().stream().sorted(Comparator.comparing(FlowProof::flowId)).toList();
                if (!explicit.equals(flows) || explicit.stream().anyMatch(flow -> !apps.contains(flow.sourceAppId())
                        || flow.providerFileId() == null || flow.providerFlowId() == null)) {
                    throw failure("ESIGNBAO_LEGACY_FLOWS_CHANGED");
                }
                var sourceFacts = List.of(apps, flows, deployment.outbound().toString(),
                        deployment.callback() == null ? "OUTBOUND_SOURCE_SHARED" : deployment.callback().toString());
                List<Authorization> plans = List.of(OUTBOUND, CALLBACK).stream().map(purpose -> {
                    var ref = CALLBACK.equals(purpose) && deployment.callback() != null ? deployment.callback() : deployment.outbound();
                    var policy = target.policy(purpose);
                    String coordinate = "v" + target.revision() + "-" + digest(List.of(policy, sourceFacts));
                    return new Authorization(new SourceCoordinate(TYPE, GLOBAL, null, "effective-esignbao",
                            OUTBOUND.equals(purpose) ? "outbound" : "callback", coordinate),
                            ref.file() == null ? MaterialOrigin.DEPLOYMENT_VARIABLE : MaterialOrigin.CONTROLLED_FILE, GLOBAL,
                            new BindingPlan(GLOBAL, TYPE, purpose, policy, SCHEME, 1, true));
                }).toList();
                return new Candidate(deployment, target, flows, plans, apps);
            } catch (IllegalArgumentException | NullPointerException invalid) {
                throw failure("ESIGNBAO_EFFECTIVE_INVENTORY_INVALID");
            }
        }

        private EffectiveDeployment deployment() {
            String file = environment.apply(EFFECTIVE_CONFIG);
            if (!text(file)) {
                String provider = environment.apply("SAASFORGE_ESIGN_PROVIDER");
                if (!text(provider)) provider = environment.apply("ESIGN_PROVIDER");
                if ("noop".equalsIgnoreCase(provider) || "disabled".equalsIgnoreCase(provider)) {
                    return new EffectiveDeployment(provider, null, null, null, null, null, null, null, List.of(), List.of());
                }
                throw failure("ESIGNBAO_EFFECTIVE_INVENTORY_REQUIRED");
            }
            try {
                Path path = Path.of(file);
                if (!path.isAbsolute()) throw failure("ESIGNBAO_EFFECTIVE_INVENTORY_INVALID");
                byte[] bytes = readBounded(path, MAX_BYTES);
                try {
                    var config = JSON.readValue(bytes, EffectiveDeployment.class);
                    if (!Set.of("esignbao", "noop", "disabled").contains(config.provider().toLowerCase(java.util.Locale.ROOT))) {
                        throw failure("ESIGNBAO_EFFECTIVE_INVENTORY_INVALID");
                    }
                    return config;
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            } catch (IOException | RuntimeException denied) {
                throw failure("ESIGNBAO_EFFECTIVE_INVENTORY_INVALID");
            }
        }

        private Candidate candidate(Authorization authorization) {
            var current = frozen.get();
            if (current == null || !current.authorizations().contains(authorization)) throw failure("ESIGNBAO_SOURCE_UNFENCED");
            return current;
        }
    }

    private record OutboundBinding(Long id, long generation) { }

    private static List<FlowProof> activeFlows(JdbcTemplate jdbc) {
        return jdbc.query("""
                select tenant_id,source_app_id,id,version_no,provider_flow_id,provider_file_id from esign_flow
                where provider='ESIGNBAO' and status in ('PREPARING','SIGN_URL_READY','SIGNING','COMPLETED_PENDING_ARCHIVE')
                    and (provider_flow_id is not null or provider_file_id is not null) order by id
                """, (r, i) -> new FlowProof(r.getLong(1), r.getLong(2), r.getLong(3), r.getLong(4), r.getString(5), r.getString(6)));
    }

    private static Reference reference(Candidate candidate, CredentialAdoptionSource.Authorization authorization) {
        return CALLBACK.equals(authorization.binding().purpose()) && candidate.deployment().callback() != null
                ? candidate.deployment().callback() : candidate.deployment().outbound();
    }

    private static EsignbaoCredentialTarget registered(JdbcTemplate jdbc, Candidate current) {
        var target = current.expected();
        return jdbc.query("""
                select id,revision_no,provider_app_id,api_origin,callback_url,public_configuration
                from esignbao_provider_revision where owner_scope='GLOBAL' and app_id is null and provider_app_id=? and revision_no=?
                """, (row, i) -> new EsignbaoCredentialTarget(row.getLong(1), row.getLong(2), row.getString(3),
                URI.create(row.getString(4)), URI.create(row.getString(5)), JSON.readValue(row.getString(6), EsignbaoCredentialTarget.Configuration.class)),
                target.providerAppId(), target.revision()).stream().findFirst()
                .filter(saved -> saved.policy(OUTBOUND).equals(target.policy(OUTBOUND)) && saved.policy(CALLBACK).equals(target.policy(CALLBACK)))
                .orElseThrow(() -> failure("ESIGNBAO_LEGACY_REGISTRATION_CHANGED"));
    }

    private static byte[] readBounded(Path path, int limit) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("legacy source unavailable");
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) {
                Arrays.fill(bytes, (byte) 0);
                throw new IOException("legacy source too large");
            }
            return bytes;
        }
    }

    private static boolean text(String value) { return value != null && !value.isBlank(); }
}
