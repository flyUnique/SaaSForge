package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.tencentsms.JdbcTencentSmsOwner;
import io.saasforge.app.credential.tencentsms.TencentSmsCredentialCutover;
import io.saasforge.app.credential.tencentsms.TencentSmsRegistration;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Target;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.stream.Collectors;
import java.util.function.Function;

import static io.saasforge.app.credential.tencentsms.TencentSmsRegistration.PURPOSE;
import static io.saasforge.app.credential.tencentsms.TencentSmsRegistration.SCHEME;
import static io.saasforge.app.credential.tencentsms.TencentSmsRegistration.TYPE;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

public final class TencentSmsCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    private static final CredentialScope GLOBAL = CredentialScope.global();

    @Override
    public String batchCode() {
        return TYPE;
    }

    @Override
    public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, new ThreadLocal<>());
    }

    private record Candidate(TencentSmsRegistration registration, TencentSmsLegacyDeployment.SelectedMaterial material,
            CredentialAdoptionSource.Authorization authorization, List<Long> appIds) {
        String sourceRevision() {
            return authorization.source().revision();
        }
    }

    private record PublishedTemplate(Long appId, String templateId) { }

    private static final class Prepared {
        private TencentSmsLegacyDeployment deployment;
        private Candidate candidate;
    }

    private record Source(Function<String, String> environment, ThreadLocal<Prepared> prepared) implements CredentialAdoptionSource {
        @Override public String batchCode() { return TYPE; }
        @Override public String stageVersion() { return TencentSmsCredentialCutover.STAGE; }

        @Override
        public InventoryPreparation prepareInventory(JdbcTemplate jdbc) {
            prepared.set(new Prepared());
            return prepared::remove;
        }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var deployment = deployment();
            var settings = deployment.settings();
            if (!settings.isEnabled()) return List.of();
            var templates = jdbc.query("""
                    select distinct t.app_id,t.provider_template_id from message_template t
                    join sys_app a on a.id=t.app_id and a.status='ACTIVE'
                    where t.status='PUBLISHED' and t.channels @> '["SMS"]'::jsonb
                        and nullif(btrim(t.provider_template_id),'') is not null
                        and coalesce(nullif(btrim(t.config_payload->>'providerRoute'),''),'TENCENT_CLOUD')='TENCENT_CLOUD'
                        and coalesce(nullif(btrim(t.config_payload->>'providerSendMode'),''),'TEMPLATE_CODE')='TEMPLATE_CODE'
                        and jsonb_typeof(t.config_payload->'providerParameterKeys')='array'
                    order by t.app_id,t.provider_template_id
                    """, (row, index) -> new PublishedTemplate(row.getLong(1), row.getString(2)));
            var templateIds = templates.stream().map(PublishedTemplate::templateId).collect(Collectors.toUnmodifiableSet());
            var appIds = templates.stream().map(PublishedTemplate::appId).distinct().toList();
            var appTemplates = Sha256Digests.framed(templates.stream()
                    .map(template -> Sha256Digests.framed(template.appId().toString(), template.templateId())).toArray(String[]::new));
            if (templateIds.isEmpty()) throw failure("TENCENT_SMS_LEGACY_TEMPLATES_REQUIRED");
            TencentSmsRegistration registration;
            try {
                // The predecessor's SDK uses these defaults. Its public properties cannot override either one.
                var target = new Target(URI.create("https://sms.tencentcloudapi.com"), "ap-guangzhou", settings.getProviderCode(),
                        settings.getSdkAppId(), settings.getSign(), settings.getSenderId());
                registration = new TencentSmsRegistration(1L, 1L, target, templateIds);
            } catch (RuntimeException invalid) {
                throw failure("TENCENT_SMS_LEGACY_TARGET_INVALID");
            }
            var material = deployment.material();
            var policy = registration.policy();
            String revision = "v1-" + Sha256Digests.framed(deployment.deploymentRevision(), policy.securityConfigurationDigest(),
                    material.identity(), appTemplates);
            var coordinate = new SourceCoordinate(TYPE, GLOBAL, null, "effective-spring-deployment", "tencent-sms", revision);
            var authorization = new Authorization(coordinate, material.origin(), GLOBAL,
                    new BindingPlan(GLOBAL, TYPE, PURPOSE, policy, SCHEME, 1, false));
            var current = prepared.get();
            if (current != null) current.candidate = new Candidate(registration, material, authorization, appIds);
            return List.of(new InventoryItem(authorization, material.available(environment)));
        }

        @Override
        public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job, sys_app, message_request, message_delivery, message_template,
                        notification_tencent_sms_provider, notification_tencent_sms_registration, notification_tencent_sms_activation,
                        notification_tencent_sms_app_grant, notification_tencent_sms_app_selection, notification_tencent_sms_action,
                        notification_tencent_sms_delivery_pin, notification_tencent_sms_effect in share row exclusive mode
                    """);
        }

        @Override
        public boolean quiescent(JdbcTemplate jdbc) {
            var owner = new JdbcTencentSmsOwner(jdbc);
            if (owner.accepted() && owner.activeAttempt().isEmpty()) return false;
            if (!deployment().settings().isEnabled()) return true;
            return Boolean.TRUE.equals(jdbc.queryForObject("""
                    select not exists (
                        select 1 from message_delivery d
                        join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                        left join message_template t on t.id=d.template_id and t.app_id=r.source_app_id
                            and t.version=d.template_version and (t.tenant_id is null or t.tenant_id=d.tenant_id)
                        where d.channel='SMS' and d.wrapped_sms_effect_version is null
                            and coalesce(nullif(btrim(t.config_payload->>'providerRoute'),''),'TENCENT_CLOUD')='TENCENT_CLOUD'
                            and (d.status in ('PENDING','RETRYING','SENDING') or exists (
                                select 1 from async_job j where j.tenant_id=d.tenant_id and j.source_app_id=r.source_app_id
                                    and j.job_type='notification.send-delivery' and j.biz_type='message_delivery'
                                    and j.biz_id=d.id::text and j.status in ('PENDING','RUNNING','WAITING_RETRY',
                                        'WAITING_INPUT','WAITING_CALLBACK')))
                    )
                    """, Boolean.class));
        }

        @Override
        public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            var material = candidate(authorization).material();
            try {
                // The old property contract supplied only long-lived keys. It never sent an STS session token.
                return new CredentialMaterial.CloudAccessKey(CloudVendor.TENCENT,
                        material.accessId().reference().read(environment), material.secretKey().reference().read(environment),
                        null, null);
            } catch (IOException | RuntimeException invalid) {
                throw failure("TENCENT_SMS_LEGACY_MATERIAL_UNAVAILABLE");
            }
        }

        @Override
        public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return registration(jdbc, candidate(authorization)).consumer();
        }

        @Override
        public CredentialConsumerRef prepareConsumer(JdbcTemplate jdbc, Authorization authorization, String executionReference) {
            var source = candidate(authorization);
            var draft = source.registration();
            var store = new JdbcTencentSmsOwner(jdbc);
            if (store.findSource(source.sourceRevision()).isEmpty()) {
                var registration = new TencentSmsRegistration(MybatisPlusIdGenerator.nextId(), draft.revision(),
                        draft.target(), draft.templateIds());
                if (!store.register(registration, source.sourceRevision(), executionReference)) {
                    throw failure("TENCENT_SMS_LEGACY_REGISTRATION_CHANGED");
                }
            }
            return registration(jdbc, source).consumer();
        }

        @Override
        public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            if (!bindingMatches(jdbc, authorization, binding)) throw failure("TENCENT_SMS_LEGACY_BINDING_CHANGED");
        }

        @Override
        public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            return registration(jdbc, candidate(authorization)).matchesBinding(binding);
        }

        @Override
        public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            var store = new JdbcTencentSmsOwner(jdbc);
            return TYPE.equals(source.kind()) && GLOBAL.equals(source.owner()) && store.activeAttempt().isEmpty()
                    && store.findSource(source.revision()).filter(registration -> registration.matchesBinding(binding)).isPresent();
        }

        @Override
        public void finishCutover(JdbcTemplate jdbc) {
            var current = prepared.get();
            if (current == null || current.candidate == null) throw failure("TENCENT_SMS_LEGACY_INVENTORY_UNFENCED");
            var registration = registration(jdbc, current.candidate);
            Long attemptId = jdbc.queryForObject("""
                    select id from credential_adoption_batch where batch_code=? and stage_version=? and state='VERIFIED'
                        and execution_scope='PLATFORM' and superseded_by_attempt_id is null
                    """, Long.class, batchCode(), stageVersion());
            if (attemptId == null || !new JdbcTencentSmsOwner(jdbc).activate(registration, attemptId, current.candidate.appIds())) {
                throw failure("TENCENT_SMS_LEGACY_REGISTRATION_CHANGED");
            }
        }

        private TencentSmsLegacyDeployment deployment() {
            var current = prepared.get();
            if (current == null) return TencentSmsLegacyDeployment.load(environment);
            if (current.deployment == null) current.deployment = TencentSmsLegacyDeployment.load(environment);
            return current.deployment;
        }

        private Candidate candidate(Authorization authorization) {
            var current = prepared.get();
            if (current == null || current.candidate == null || !current.candidate.authorization().equals(authorization)) {
                throw failure("TENCENT_SMS_LEGACY_INVENTORY_UNFENCED");
            }
            return current.candidate;
        }

        private static TencentSmsRegistration registration(JdbcTemplate jdbc, Candidate source) {
            return new JdbcTencentSmsOwner(jdbc).findSource(source.sourceRevision())
                    .filter(registration -> registration.policy().equals(source.registration().policy()))
                    .orElseThrow(() -> failure("TENCENT_SMS_LEGACY_REGISTRATION_CHANGED"));
        }
    }
}
