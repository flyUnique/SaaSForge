package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistration;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.ocr.adapter.provider.huawei.HuaweiOcrBindingDigests;
import io.saasforge.ocr.adapter.provider.huawei.HuaweiOcrProvider.TextOperation;
import io.saasforge.ocr.port.OcrNativeCredentials.BindingIdentity;
import io.saasforge.ocr.port.OcrNativeCredentials.Selection;
import io.saasforge.ocr.port.OcrNativeCredentials.Target;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.origin.PropertySourceOrigin;
import org.springframework.boot.support.SpringApplicationJsonEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import static io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistration.PURPOSE;
import static io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistration.STAGE;
import static io.saasforge.app.credential.httpprovider.NativeOcrProviderRegistration.TYPE;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

public final class NativeOcrProviderAdoptionFactory implements CredentialAdoptionSource.Factory {
    @Override public String batchCode() { return TYPE; }

    @Override public CredentialAdoptionSource create(Function<String, String> environment) {
        if (!(environment instanceof CredentialAdoptionEnvironment snapshot)) throw failure("OCR_NATIVE_DEPLOYMENT_SNAPSHOT_REQUIRED");
        return new Source(snapshot, new ThreadLocal<>(), false);
    }

    public static final class Signed implements CredentialAdoptionSource.Factory {
        @Override public String batchCode() { return NativeOcrProviderRegistration.SIGNED_BATCH; }
        @Override public CredentialAdoptionSource create(Function<String, String> environment) {
            if (!(environment instanceof CredentialAdoptionEnvironment snapshot))
                throw failure("OCR_NATIVE_DEPLOYMENT_SNAPSHOT_REQUIRED");
            return new Source(snapshot, new ThreadLocal<>(), true);
        }
    }

    private record Effective(String source, String value) {
        boolean present() { return value != null && !value.isBlank(); }
        @Override public String toString() { return "NativeOcrEffectiveProperty[" + source + "]"; }
    }

    private record Candidate(NativeOcrProviderRegistration registration, CredentialAdoptionSource.Authorization authorization,
            Effective id, Effective secret, Effective session, Effective expiry, HuaweiSource huaweiSource) {
        boolean available() { return id.present() && secret.present() && session.present() == expiry.present(); }
    }

    private record HuaweiSource(URI endpoint, String project, TextOperation operation, boolean orientation, boolean eraseSeal,
            Duration timeout) { }

    private record Source(CredentialAdoptionEnvironment snapshot, ThreadLocal<List<Candidate>> frozen, boolean signed) implements CredentialAdoptionSource {
        private static final String VERIFIED_REGISTRATIONS = """
                from ocr_native_provider_registration r
                join credential_adoption_batch a on a.id=? and a.batch_code=? and a.stage_version=?
                    and a.execution_scope='PLATFORM' and a.state='VERIFIED' and a.superseded_by_attempt_id is null
                join credential_import_entry i on i.adoption_attempt_id=a.id and i.adoption_batch_code=a.batch_code
                    and i.manifest_sha256=a.manifest_sha256 and i.status='VERIFIED'
                    and i.target_consumer_type='OCR_NATIVE_PROVIDER'
                    and i.target_consumer_id=r.provider_id and i.target_binding_id=r.binding_id
                join credential_binding b on b.id=r.binding_id and b.binding_generation=i.target_binding_generation
                    and b.owner_scope='GLOBAL' and b.consumer_owner_scope='GLOBAL' and b.consumer_type='OCR_NATIVE_PROVIDER'
                    and b.consumer_id=r.provider_id and b.security_configuration_digest=r.configuration_digest and b.status='ACTIVE'
                """;

        @Override public String batchCode() { return signed ? NativeOcrProviderRegistration.SIGNED_BATCH : TYPE; }
        @Override public String stageVersion() { return signed ? NativeOcrProviderRegistration.SIGNED_STAGE : STAGE; }

        @Override public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var candidates = candidates();
            if (TransactionSynchronizationManager.isSynchronizationActive() && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                frozen.set(candidates);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) { frozen.remove(); }
                });
            }
            return candidates.stream().map(value -> new InventoryItem(value.authorization(), value.available())).toList();
        }

        @Override public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job,ocr_recognition,file_parse_request,file_parse_resource_lease,file_parse_debug_run,
                        file_parse_debug_ocr_call,file_parse_flow_run,file_parse_tool_debug_run,
                        ocr_native_provider_registration,ocr_native_provider_dispatch in share row exclusive mode
                    """);
            if (signed) jdbc.execute("lock table file_parse_profile,file_parse_profile_version in share row exclusive mode");
        }

        @Override public boolean quiescent(JdbcTemplate jdbc) {
            List<Candidate> candidates = frozen.get() == null ? candidates() : frozen.get();
            if (candidates.isEmpty()) return true;
            return !Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from ocr_recognition r join async_job j on j.job_id=r.async_job_id
                        and j.tenant_id=r.tenant_id and j.source_app_id=r.source_app_id
                        where r.provider_code in ('aliyun','tencent','volcengine','huawei') and r.completed_at is null and j.attempts>0
                          and not (j.status='FAILED' and coalesce(j.last_error,'')
                            ~ '^(ALIYUN|TENCENT|VOLCENGINE|HUAWEI)_OCR_(AUTH_FAILED|INVALID_REQUEST|REJECTED)$'))
                    or exists(select 1 from file_parse_request where status='PROCESSING')
                    or exists(select 1 from file_parse_resource_lease where outcome_unknown)
                    or exists(select 1 from file_parse_debug_ocr_call where state in ('UNKNOWN','RETURNED'))
                    or exists(select 1 from file_parse_debug_run where state='RUNNING')
                    or exists(select 1 from file_parse_flow_run where state='RUNNING')
                    or exists(select 1 from file_parse_tool_debug_run where state='RUNNING'
                        or (? and state in ('PENDING','WAITING_RESOURCE') and tool_code in ('document.ocr-extract','document.layout-extract')))
                    """, Boolean.class, signed));
        }

        @Override public CloudAccessKey readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            var selected = candidate(authorization);
            try {
                if (!selected.available()) throw new IllegalArgumentException();
                Instant expiry = selected.expiry().present() ? Instant.parse(selected.expiry().value()) : null;
                return new CloudAccessKey(selected.registration().target().vendor(), selected.id().value(), selected.secret().value(),
                        selected.session().present() ? selected.session().value() : null, expiry);
            } catch (RuntimeException invalid) { throw failure("OCR_NATIVE_LEGACY_MATERIAL_INVALID"); }
        }

        @Override public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return candidate(authorization).registration().consumer();
        }

        @Override public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var registration = candidate(authorization).registration();
            var target = registration.target();
            if (!registration.matches(binding)) throw failure("OCR_NATIVE_LEGACY_REGISTRATION_CHANGED");
            int inserted;
            if (signed) {
                inserted = jdbc.update("""
                        insert into ocr_native_provider_registration(provider_id,revision,owner_scope,cloud_vendor,https_origin,region,
                            protocol_version,configuration_digest,binding_id,state,prepared_at,prepared_execution_ref,project_id,options_digest)
                        values (?,?,'GLOBAL',?,?,?,?,?,?,'STAGED',clock_timestamp(),?,?,?) on conflict do nothing
                        """, target.selection().id(), target.selection().revision(), target.vendor().name(), target.origin().toString(),
                        target.region(), registration.protocolVersion(), registration.policy().securityConfigurationDigest(),
                        binding.id(), binding.boundBy().executionReference(), target.projectId(), target.optionsDigest());
            } else {
                inserted = jdbc.update("""
                        insert into ocr_native_provider_registration(provider_id,revision,owner_scope,cloud_vendor,https_origin,region,
                            protocol_version,configuration_digest,binding_id,state,prepared_at,prepared_execution_ref)
                        values (?,?,'GLOBAL',?,?,?,?,?,?,'STAGED',clock_timestamp(),?) on conflict do nothing
                        """, target.selection().id(), target.selection().revision(), target.vendor().name(), target.origin().toString(),
                        target.region(), registration.protocolVersion(), registration.policy().securityConfigurationDigest(),
                        binding.id(), binding.boundBy().executionReference());
            }
            if (inserted != 1) throw failure("OCR_NATIVE_LEGACY_REGISTRATION_CHANGED");
        }

        @Override public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var registration = candidate(authorization).registration();
            var target = registration.target();
            if (!registration.matches(binding)) return false;
            boolean baseMatches = Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from ocr_native_provider_registration where provider_id=? and revision=? and binding_id=?
                        and owner_scope='GLOBAL' and cloud_vendor=? and https_origin=? and region=? and protocol_version=?
                        and configuration_digest=? and state in ('STAGED','ACTIVE'))
                    """, Boolean.class, target.selection().id(), target.selection().revision(), binding.id(), target.vendor().name(),
                    target.origin().toString(), target.region(), registration.protocolVersion(), registration.policy().securityConfigurationDigest()));
            return baseMatches && (!signed || Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from ocr_native_provider_registration where provider_id=? and revision=?
                        and project_id is not distinct from cast(? as text) and options_digest is not distinct from cast(? as text))
                    """, Boolean.class, target.selection().id(), target.selection().revision(), target.projectId(), target.optionsDigest())));
        }

        @Override public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            if (!TYPE.equals(source.kind()) || !CredentialScope.global().equals(source.owner())
                    || !binding.consumer().id().equals(source.resourceId())) return false;
            return jdbc.update("""
                    delete from ocr_native_provider_registration r where r.provider_id=? and r.revision=? and r.binding_id=?
                        and r.state='STAGED' and not exists(select 1 from ocr_native_provider_dispatch d
                            where d.provider_id=r.provider_id and d.provider_revision=r.revision and d.binding_id=r.binding_id)
                    """, source.resourceId(), binding.consumerPolicy().revision(), binding.id()) == 1;
        }

        @Override public void finishCutover(JdbcTemplate jdbc, long adoptionAttempt, String executionReference) {
            if (frozen.get() == null) throw failure("OCR_NATIVE_LEGACY_INVENTORY_UNFENCED");
            for (var selected : frozen.get()) {
                var target = selected.registration().target();
                if (jdbc.update("""
                        update ocr_native_provider_registration set state='ACTIVE'
                        where provider_id=? and revision=? and state='STAGED' and binding_id is not null
                        """, target.selection().id(), target.selection().revision()) != 1)
                    throw failure("OCR_NATIVE_LEGACY_REGISTRATION_CHANGED");
                if (selected.huaweiSource() != null) stageHistoricalHuawei(jdbc, selected, adoptionAttempt, executionReference);
            }
            preserveApprovedApps(jdbc, adoptionAttempt, executionReference);
        }

        private void preserveApprovedApps(JdbcTemplate jdbc, long adoptionAttempt, String executionReference) {
            // The command has reverified this attempt. Grants and the final CUTOVER receipt commit together.
            jdbc.update("""
                    insert into ocr_native_provider_app_grant (provider_id,provider_revision,app_id,granted_execution_ref,granted_at)
                    select distinct r.provider_id,r.revision,p.source_app_id,?,statement_timestamp()
                    """ + VERIFIED_REGISTRATIONS + """
                    join (
                        select provider_id,provider_revision,binding_id,binding_generation,target_digest,job_id,source_app_id,tenant_id
                        from ocr_native_provider_effect_pin
                        union all
                        select provider_id,provider_revision,binding_id,binding_generation,null,job_id,source_app_id,tenant_id
                        from ocr_native_provider_dispatch
                    ) p on p.provider_id=r.provider_id and p.provider_revision=r.revision
                        and p.binding_id=b.id and p.binding_generation=b.binding_generation
                        and (p.target_digest is null or p.target_digest=r.configuration_digest)
                    join async_job j on j.job_id=p.job_id and j.source_app_id=p.source_app_id and j.tenant_id=p.tenant_id
                        and j.execution_scope='APP'
                    join sys_app app on app.id=p.source_app_id and app.status='ACTIVE'
                    join sys_tenant_app t on t.app_id=p.source_app_id and t.tenant_id=p.tenant_id and t.status='ACTIVE'
                    join sys_tenant n on n.id=p.tenant_id and n.status='ACTIVE'
                    where r.state='ACTIVE' and r.owner_scope='GLOBAL' and r.registered_by_id is null
                    on conflict do nothing
                    """, executionReference, adoptionAttempt, batchCode(), stageVersion());
            if (!signed) return;
            jdbc.update("""
                    insert into ocr_native_provider_app_grant (provider_id,provider_revision,app_id,granted_execution_ref,granted_at)
                    select distinct r.provider_id,r.revision,h.source_app_id,?,statement_timestamp()
                    """ + VERIFIED_REGISTRATIONS + """
                    join ocr_huawei_historical_target_alias h on h.adoption_attempt_id=a.id and h.cutover_execution_ref=?
                        and h.target_provider_id=r.provider_id and h.target_provider_revision=r.revision
                        and h.target_binding_id=b.id and h.target_binding_generation=b.binding_generation
                    join file_parse_profile_version v on v.id=h.profile_version_id and v.app_id=h.source_app_id
                        and v.content_hash=h.profile_content_hash and v.status in ('PUBLISHED','RETIRED') and v.published_at is not null
                    join sys_app app on app.id=h.source_app_id and app.status='ACTIVE'
                    where r.state='ACTIVE' and r.owner_scope='GLOBAL' and r.cloud_vendor='HUAWEI' and r.registered_by_id is null
                    on conflict do nothing
                    """, executionReference, adoptionAttempt, batchCode(), stageVersion(), executionReference);
        }

        private static void stageHistoricalHuawei(JdbcTemplate jdbc, Candidate selected, long attempt, String reference) {
            var source = selected.huaweiSource();
            var target = selected.registration().target();
            var binding = jdbc.query("""
                    select r.binding_id,b.binding_generation from ocr_native_provider_registration r
                    join credential_binding b on b.id=r.binding_id and b.consumer_id=r.provider_id
                    where r.provider_id=? and r.revision=? and r.state='ACTIVE' and r.cloud_vendor='HUAWEI'
                    and b.consumer_type=? and b.status='ACTIVE'
                    """, (row, index) -> new BindingIdentity(target.selection().id(), target.selection().revision(),
                    row.getLong(1), row.getLong(2)), target.selection().id(), target.selection().revision(), TYPE)
                    .stream().findFirst().orElseThrow(() -> failure("OCR_NATIVE_LEGACY_REGISTRATION_CHANGED"));
            String original = HuaweiOcrBindingDigests.legacy(source.endpoint(), source.project(), selected.id().value(),
                    selected.secret().value(), selected.session().value(), source.operation(), source.orientation(), source.eraseSeal(), source.timeout());
            String managed = HuaweiOcrBindingDigests.managed(target, binding, source.operation(), source.orientation(),
                    source.eraseSeal(), source.timeout());
            HistoricalHuaweiOcrAdoption.stage(jdbc, original, managed, binding, attempt, reference);
        }

        private Candidate candidate(Authorization authorization) {
            var candidates = frozen.get();
            if (candidates == null) throw failure("OCR_NATIVE_LEGACY_INVENTORY_UNFENCED");
            return candidates.stream().filter(value -> value.authorization().equals(authorization)).findFirst()
                    .orElseThrow(() -> failure("OCR_NATIVE_LEGACY_SOURCE_CHANGED"));
        }

        private List<Candidate> candidates() {
            try {
                var environment = new EffectiveDeployment(snapshot);
                String enabled = environment.property("enabled", "OCR_ENABLED", "false").value();
                if (!"true".equalsIgnoreCase(enabled) && !"false".equalsIgnoreCase(enabled)) throw new IllegalArgumentException();
                if (!Boolean.parseBoolean(enabled)) return List.of();
                String defaultProvider = environment.property("provider", "OCR_PROVIDER", "").value();
                var candidates = new ArrayList<Candidate>();
                if (signed) {
                    addSigned(candidates, environment, CloudVendor.VOLCENGINE, defaultProvider);
                    addSigned(candidates, environment, CloudVendor.HUAWEI, defaultProvider);
                } else {
                    add(candidates, environment, CloudVendor.ALIYUN, defaultProvider);
                    add(candidates, environment, CloudVendor.TENCENT, defaultProvider);
                }
                return List.copyOf(candidates);
            } catch (RuntimeException rejected) { throw failure("OCR_NATIVE_LEGACY_INVENTORY_INVALID"); }
        }

        private static void addSigned(List<Candidate> candidates, EffectiveDeployment environment, CloudVendor vendor,
                String defaultProvider) {
            String code = vendor.name().toLowerCase(java.util.Locale.ROOT);
            String prefix = "OCR_" + vendor;
            var id = environment.property(code + ".access-key-id", prefix + "_ACCESS_KEY_ID", "");
            var secret = environment.property(code + ".secret-access-key", prefix + "_SECRET_ACCESS_KEY", "");
            var session = environment.property(code + ".session-token", prefix + "_SESSION_TOKEN", "");
            var expiry = environment.property(code + ".credential-expires-at", prefix + "_CREDENTIAL_EXPIRES_AT", "");
            if (!id.present() && !secret.present() && !session.present() && !expiry.present() && !code.equals(defaultProvider)) return;
            boolean huawei = vendor == CloudVendor.HUAWEI;
            var endpoint = environment.property(code + ".endpoint", prefix + "_ENDPOINT",
                    huawei ? "https://ocr.cn-north-4.myhuaweicloud.com" : "https://visual.volcengineapi.com");
            var region = environment.property(code + ".region", prefix + "_REGION", huawei ? "cn-north-4" : "cn-north-1");
            var project = environment.property("huawei.project-id", "OCR_HUAWEI_PROJECT_ID", "");
            String options = null;
            HuaweiSource huaweiSource = null;
            if (huawei) {
                var operation = environment.property("huawei.text-operation", "OCR_HUAWEI_TEXT_OPERATION", "GENERAL_TEXT");
                var orientation = environment.property("huawei.single-orientation-mode", "OCR_HUAWEI_SINGLE_ORIENTATION_MODE", "false");
                var seal = environment.property("huawei.erase-seal", "OCR_HUAWEI_ERASE_SEAL", "true");
                var conversion = ApplicationConversionService.getSharedInstance();
                var kind = Objects.requireNonNull(conversion.convert(operation.value(), TextOperation.class));
                boolean oriented = Objects.requireNonNull(conversion.convert(orientation.value(), Boolean.class));
                boolean erase = Objects.requireNonNull(conversion.convert(seal.value(), Boolean.class));
                Duration timeout = Objects.requireNonNull(conversion.convert(
                        environment.property("request-timeout", "OCR_REQUEST_TIMEOUT", "30s").value(), Duration.class));
                if (timeout.isNegative() || timeout.isZero()) throw new IllegalArgumentException();
                huaweiSource = new HuaweiSource(URI.create(endpoint.value()), project.value(), kind, oriented, erase, timeout);
                options = io.saasforge.ocr.port.OcrNativeCredentials.huaweiOptionsDigest(kind.name(), oriented, erase);
            }
            var scope = CredentialScope.global();
            var target = new Target(vendor, URI.create(endpoint.value()), region.value(), huawei ? project.value() : null,
                    new Selection(huawei ? NativeOcrProviderRegistration.LEGACY_HUAWEI_ID
                            : NativeOcrProviderRegistration.LEGACY_VOLCENGINE_ID, 1), options);
            var registration = new NativeOcrProviderRegistration(scope, target);
            String publicIdentity = registration.policy().securityConfigurationDigest();
            if (huaweiSource != null) publicIdentity = Sha256Digests.framed(publicIdentity,
                    huaweiSource.endpoint().toASCIIString(), huaweiSource.timeout().toString());
            String revision = "v1-" + Sha256Digests.framed(publicIdentity, id.source(), secret.source(), session.source(),
                    expiry.source(), endpoint.source(), region.source(), project.source());
            var authorization = new Authorization(new SourceCoordinate(TYPE, scope, target.selection().id(), null, null, revision),
                    MaterialOrigin.DEPLOYMENT_VARIABLE, scope, new BindingPlan(scope, TYPE, PURPOSE, registration.policy(),
                    registration.scheme(), 1, true));
            candidates.add(new Candidate(registration, authorization, id, secret, session, expiry, huaweiSource));
        }

        private static void add(List<Candidate> candidates, EffectiveDeployment environment, CloudVendor vendor, String defaultProvider) {
            boolean aliyun = vendor == CloudVendor.ALIYUN;
            String code = aliyun ? "aliyun" : "tencent";
            var id = environment.property(code + (aliyun ? ".access-key-id" : ".secret-id"),
                    aliyun ? "OCR_ALIYUN_ACCESS_KEY_ID" : "OCR_TENCENT_SECRET_ID", "");
            var secret = environment.property(code + (aliyun ? ".access-key-secret" : ".secret-key"),
                    aliyun ? "OCR_ALIYUN_ACCESS_KEY_SECRET" : "OCR_TENCENT_SECRET_KEY", "");
            var session = environment.property(code + ".session-token", "OCR_" + vendor + "_SESSION_TOKEN", "");
            var expiry = environment.property(code + ".credential-expires-at", "OCR_" + vendor + "_CREDENTIAL_EXPIRES_AT", "");
            if (!id.present() && !secret.present() && !session.present() && !expiry.present() && !code.equals(defaultProvider)) return;
            var endpoint = aliyun ? environment.property("aliyun.endpoint", "OCR_ALIYUN_ENDPOINT", "ocr-api.cn-hangzhou.aliyuncs.com")
                    : new Effective("SDK_DEFAULT", "ocr.tencentcloudapi.com");
            var region = aliyun ? new Effective("SDK_DEFAULT", "cn-hangzhou")
                    : environment.property("tencent.region", "OCR_TENCENT_REGION", "ap-hongkong");
            String origin = endpoint.value().contains("://") ? endpoint.value() : "https://" + endpoint.value();
            var scope = CredentialScope.global();
            var target = new Target(vendor, URI.create(origin), region.value(), new Selection(aliyun
                    ? NativeOcrProviderRegistration.LEGACY_ALIYUN_ID : NativeOcrProviderRegistration.LEGACY_TENCENT_ID, 1));
            var registration = new NativeOcrProviderRegistration(scope, target);
            String revision = "v1-" + Sha256Digests.framed(registration.policy().securityConfigurationDigest(), id.source(), secret.source(),
                    session.source(), expiry.source(), endpoint.source(), region.source());
            var grant = new Authorization(new SourceCoordinate(TYPE, scope, target.selection().id(), null, null, revision),
                    MaterialOrigin.DEPLOYMENT_VARIABLE, scope, new BindingPlan(scope, TYPE, PURPOSE, registration.policy(),
                    registration.scheme(), 1, true));
            candidates.add(new Candidate(registration, grant, id, secret, session, expiry, null));
        }
    }

    private static final class EffectiveDeployment {
        private static final String JSON = "SPRING_APPLICATION_JSON";
        private final StandardEnvironment environment = new StandardEnvironment();
        private final SystemEnvironmentPropertySource system;
        private final MapPropertySource predecessor;
        private final Map<String, Object> placeholders = new LinkedHashMap<>();

        EffectiveDeployment(CredentialAdoptionEnvironment snapshot) {
            environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
            system = new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                    new LinkedHashMap<>(snapshot.values()));
            environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, system);
            predecessor = new MapPropertySource("predecessor-ocr-application", placeholders);
            environment.getPropertySources().addLast(predecessor);
            new SpringApplicationJsonEnvironmentPostProcessor().postProcessEnvironment(environment, null);
            ConfigurationPropertySources.attach(environment);
        }

        Effective property(String property, String alias, String fallback) {
            String name = "saasforge.ocr." + property;
            placeholders.put(name, "${" + alias + ":" + fallback + "}");
            String value = Binder.get(environment).bind(name, String.class).orElse(fallback);
            for (var source : ConfigurationPropertySources.get(environment)) {
                var effective = source.getConfigurationProperty(ConfigurationPropertyName.of(name));
                if (effective == null) continue;
                if (source.getUnderlyingSource() == system)
                    return new Effective(((PropertySourceOrigin) effective.getOrigin()).getPropertyName(), value);
                if (source.getUnderlyingSource() != predecessor) return new Effective(JSON, value);
                for (var candidate : environment.getPropertySources()) {
                    if (candidate != predecessor && !ConfigurationPropertySources.isAttachedConfigurationPropertySource(candidate)
                            && candidate.getProperty(alias) != null) return new Effective(candidate == system ? alias : JSON, value);
                }
                break;
            }
            return new Effective("DEFAULT", value);
        }
    }
}
