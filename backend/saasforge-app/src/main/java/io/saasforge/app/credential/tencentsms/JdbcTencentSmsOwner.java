package io.saasforge.app.credential.tencentsms;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.notification.port.NotificationSmsEffectPort;
import io.saasforge.notification.port.SendMessageResult;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Target;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;

import java.net.URI;
import java.util.Optional;
import java.util.List;
import io.saasforge.security.SecurityContext;
import java.util.Set;

import static io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsMessageChannelPort.PROVIDER_ROUTE;

/** JDBC persistence of native registration, selection and effects owned by notification. */
public final class JdbcTencentSmsOwner implements NotificationSmsEffectPort {
    private final JdbcTemplate jdbc;

    public JdbcTencentSmsOwner(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean register(TencentSmsRegistration registration, String sourceRevision, String executionReference) {
        jdbc.update("""
                insert into notification_tencent_sms_provider(id,scope,app_id,provider_code,latest_revision,version_no,
                    created_by_type,created_by_id,created_execution_reference,created_at,
                    updated_by_type,updated_by_id,updated_execution_reference,updated_at)
                values(?,'GLOBAL',null,?,?,1,'SYSTEM',null,?,clock_timestamp(),'SYSTEM',null,?,clock_timestamp())
                on conflict(id) do nothing
                """, registration.id(), registration.target().providerCode(), registration.revision(),
                executionReference, executionReference);
        return register(registration, registration.id(), sourceRevision, "SYSTEM", null, executionReference);
    }

    public boolean registerUser(TencentSmsRegistration registration, Long providerId, SecurityContext context) {
        return register(registration, providerId, "user:" + registration.id(), "SYS_USER", context.actor().actorId(), null);
    }

    private boolean register(TencentSmsRegistration registration, Long providerId, String sourceRevision,
            String actorType, Long actorId, String executionReference) {
        var target = registration.target();
        return jdbc.update("""
                insert into notification_tencent_sms_registration(id,provider_id,revision,scope,app_id,provider_route,provider_code,
                    origin,region,sdk_app_id,sign_name,sender_id,template_ids,policy_digest,source_revision,created_at,
                    actor_type,actor_id,execution_reference)
                values(?, ?,?,'GLOBAL',null,'TENCENT_CLOUD',?,?,?,?,?,?,cast(? as text[]),?,?,clock_timestamp(),?,?,?)
                on conflict (source_revision) do nothing
                """, registration.id(), providerId, registration.revision(), target.providerCode(), target.origin().toString(),
                target.region(), target.sdkAppId(), target.sign(), target.senderId(),
                jdbcArray(registration.templateIds()), registration.policy().securityConfigurationDigest(),
                sourceRevision, actorType, actorId, executionReference) == 1;
    }

    public List<Long> providerIds() {
        return jdbc.queryForList("select id from notification_tencent_sms_provider where scope='GLOBAL' order by id", Long.class);
    }

    public Optional<TencentSmsRegistration> findRevision(Long providerId, long revision) {
        return registration("where r.provider_id=? and r.revision=?", providerId, revision);
    }

    public List<TencentSmsRegistration> revisions(Long providerId) {
        return jdbc.queryForList("select revision from notification_tencent_sms_registration where provider_id=? order by revision",
                Long.class, providerId).stream().map(revision -> findRevision(providerId, revision).orElseThrow()).toList();
    }

    public Optional<TencentSmsRegistration> findSelected(Long appId) {
        return registration("""
                join notification_tencent_sms_app_selection s on s.registration_id=r.id and s.revision=r.revision and s.provider_id=r.provider_id
                where s.app_id=?
                """, appId);
    }

    public Long providerId(TencentSmsRegistration registration) {
        return jdbc.queryForObject("select provider_id from notification_tencent_sms_registration where id=? and revision=?",
                Long.class, registration.id(), registration.revision());
    }

    public boolean authorized(TencentSmsRegistration registration, Long appId, boolean lock) {
        return !jdbc.query("""
                select app_id from notification_tencent_sms_app_grant where provider_id=? and app_id=? and authorized
                """ + (lock ? " for share" : ""), (row, index) -> row.getLong(1), providerId(registration), appId).isEmpty();
    }

    public boolean accepted() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from notification_tencent_sms_activation where scope='GLOBAL')", Boolean.class));
    }

    public Optional<TencentSmsRegistration> findSource(String sourceRevision) {
        return registration("where r.source_revision=?", sourceRevision);
    }

    public Optional<TencentSmsRegistration> findActive() {
        return registration("""
                join notification_tencent_sms_activation a on a.registration_id=r.id and a.revision=r.revision
                where a.scope='GLOBAL'
                """);
    }

    public Optional<Long> activeAttempt() {
        return jdbc.query("""
                select cutover_attempt_id from notification_tencent_sms_activation where scope='GLOBAL'
                """, (row, index) -> row.getLong(1)).stream().findFirst();
    }

    public boolean activate(TencentSmsRegistration registration, Long attemptId, List<Long> appIds) {
        String reference = "credential-adoption:attempt:" + attemptId;
        boolean inserted = jdbc.update("""
                insert into notification_tencent_sms_activation(scope,registration_id,revision,cutover_attempt_id,
                    source_kind,actor_type,actor_id,execution_reference,accepted_at)
                values('GLOBAL',?,?,?,'ADOPTION','SYSTEM',null,?,clock_timestamp()) on conflict do nothing
                """, registration.id(), registration.revision(), attemptId, reference) == 1;
        if (inserted) appIds.forEach(appId -> adoptApp(registration, appId, reference));
        return inserted;
    }

    private void adoptApp(TencentSmsRegistration registration, Long appId, String reference) {
        Long provider = providerId(registration);
        jdbc.update("""
                insert into notification_tencent_sms_app_grant(provider_id,app_id,authorized,version_no,
                    created_by_type,created_execution_reference,created_at,updated_by_type,updated_execution_reference,updated_at)
                values(?,?,true,1,'SYSTEM',?,clock_timestamp(),'SYSTEM',?,clock_timestamp())
                """, provider, appId, reference, reference);
        jdbc.update("""
                insert into notification_tencent_sms_app_selection(app_id,provider_id,registration_id,revision,version_no,
                    created_by_type,created_execution_reference,created_at,updated_by_type,updated_execution_reference,updated_at)
                values(?,?,?,?,1,'SYSTEM',?,clock_timestamp(),'SYSTEM',?,clock_timestamp())
                """, appId, provider, registration.id(), registration.revision(), reference, reference);
        jdbc.update("""
                insert into notification_tencent_sms_action(id,action,provider_id,registration_id,target_app_id,after_reference,
                    after_version,actor_type,execution_reference,occurred_at)
                values(?,'GRANT_APP',?,?,?,null,1,'SYSTEM',?,clock_timestamp()),
                    (?,'SELECT_REVISION',?,?,?,?,1,'SYSTEM',?,clock_timestamp())
                """, MybatisPlusIdGenerator.nextId(), provider, registration.id(), appId, reference,
                MybatisPlusIdGenerator.nextId(), provider, registration.id(), appId, registration.id(), reference);
    }

    public Optional<Pin> findPin(Long tenantId, Long appId, Long deliveryId) {
        if (tenantId == null || appId == null || deliveryId == null) return Optional.empty();
        return jdbc.query("""
                select registration_id,revision,binding_id,binding_generation from notification_tencent_sms_delivery_pin
                where tenant_id=? and source_app_id=? and delivery_id=?
                """, (row, index) -> new Pin(row.getLong("registration_id"), row.getLong("revision"),
                row.getObject("binding_id", Long.class), row.getObject("binding_generation", Long.class)),
                tenantId, appId, deliveryId).stream().findFirst();
    }

    @Override
    public Optional<String> pinnedProviderRoute(Long tenantId, Long sourceAppId, Long deliveryId) {
        return findPin(tenantId, sourceAppId, deliveryId).map(pin -> PROVIDER_ROUTE);
    }

    public Optional<TencentSmsRegistration> findRegistration(Long id, long revision) {
        return registration("where r.id=? and r.revision=?", id, revision);
    }

    public boolean pin(Long tenantId, Long appId, Long deliveryId, Pin pin) {
        return jdbc.update("""
                insert into notification_tencent_sms_delivery_pin(tenant_id,source_app_id,delivery_id,registration_id,
                    revision,binding_id,binding_generation,pinned_at)
                select d.tenant_id,r.source_app_id,d.id,?,?,?,?,clock_timestamp()
                from message_delivery d join message_request r on r.id=d.request_id and r.tenant_id=d.tenant_id
                where d.tenant_id=? and r.source_app_id=? and d.id=? and d.channel='SMS' and d.status='PENDING'
                    and d.wrapped_sms_effect_version is null
                on conflict do nothing
                """, pin.registrationId(), pin.revision(), pin.bindingId(), pin.bindingGeneration(),
                tenantId, appId, deliveryId) == 1 || findPin(tenantId, appId, deliveryId).filter(pin::equals).isPresent();
    }

    private Optional<TencentSmsRegistration> registration(String clause, Object... args) {
        return jdbc.query("""
                select r.id,r.revision,r.origin,r.region,r.provider_code,r.sdk_app_id,r.sign_name,r.sender_id,
                    r.template_ids,r.policy_digest from notification_tencent_sms_registration r
                """ + clause, (row, index) -> {
            var target = new Target(
                    URI.create(row.getString("origin")), row.getString("region"), row.getString("provider_code"),
                    row.getString("sdk_app_id"), row.getString("sign_name"), row.getString("sender_id"));
            var registration = new TencentSmsRegistration(row.getLong("id"), row.getLong("revision"), target,
                    Set.of((String[]) row.getArray("template_ids").getArray()));
            if (!registration.policy().securityConfigurationDigest().equals(row.getString("policy_digest"))) {
                throw new IllegalStateException("TENCENT_SMS_REGISTRATION_DIGEST_MISMATCH");
            }
            return registration;
        }, args).stream().findFirst();
    }

    private static SqlArrayValue jdbcArray(Set<String> values) {
        return new SqlArrayValue("text", values.stream().sorted().toArray());
    }

    public record Pin(Long registrationId, long revision, Long bindingId, Long bindingGeneration) { }

    public boolean lockRegistration(TencentSmsRegistration registration) {
        return !jdbc.query("""
                select 1 from notification_tencent_sms_registration where id=? and revision=? and policy_digest=? for update
                """, (row, index) -> row.getInt(1), registration.id(), registration.revision(),
                registration.policy().securityConfigurationDigest()).isEmpty();
    }

    @Override
    public Optional<Effect> find(Long tenantId, Long sourceAppId, Long deliveryId, long deliveryVersion) {
        return jdbc.query("""
                select delivery_version,admitted_at,provider_code,provider_status,provider_serial,accepted
                from notification_tencent_sms_effect where tenant_id=? and source_app_id=? and delivery_id=?
                    and (delivery_version=? or accepted is distinct from false)
                order by delivery_version desc limit 1
                """, (row, index) -> {
            String status = row.getString("provider_status");
            boolean accepted = row.getBoolean("accepted");
            var result = status == null ? null : new SendMessageResult(accepted, row.getString("provider_serial"), status,
                    accepted ? null : "SMS_SEND_FAILED", accepted ? null : "Tencent Cloud SMS delivery failed",
                    row.getString("provider_code"));
            return new Effect(row.getLong("delivery_version"), row.getTimestamp("admitted_at").toInstant(), result);
        }, tenantId, sourceAppId, deliveryId, deliveryVersion).stream().findFirst();
    }

    public boolean admit(ManagedTencentSmsCredentials.EffectIdentity identity) {
        return jdbc.update("""
                insert into notification_tencent_sms_effect(tenant_id,source_app_id,delivery_id,delivery_version,registration_id,revision,
                    binding_id,binding_generation,provider_code,execution_reference,job_id,job_attempt,session_id,actor_type,actor_id,admitted_at)
                select p.tenant_id,p.source_app_id,p.delivery_id,?,p.registration_id,p.revision,p.binding_id,p.binding_generation,
                    ?,?,?,?,?,?,?,clock_timestamp()
                from notification_tencent_sms_delivery_pin p
                where p.tenant_id=? and p.source_app_id=? and p.delivery_id=? and p.registration_id=? and p.revision=?
                    and p.binding_id=? and p.binding_generation=?
                on conflict do nothing
                """, identity.deliveryVersion(), identity.providerCode(), identity.executionReference(),
                identity.jobId(), identity.jobAttempt(), identity.sessionId(), identity.actorType(), identity.actorId(),
                identity.tenantId(), identity.sourceAppId(), identity.deliveryId(), identity.registrationId(),
                identity.revision(), identity.bindingId(), identity.bindingGeneration()) == 1;
    }

    public boolean confirm(ManagedTencentSmsCredentials.EffectIdentity identity, SendMessageResult result) {
        return jdbc.update("""
                update notification_tencent_sms_effect set returned_at=clock_timestamp(),provider_status=?,provider_serial=?,accepted=?
                where tenant_id=? and source_app_id=? and delivery_id=? and delivery_version=?
                    and registration_id=? and revision=? and binding_id=? and binding_generation=?
                    and provider_code=? and execution_reference=?
                    and job_id is not distinct from cast(? as bigint)
                    and job_attempt is not distinct from cast(? as integer)
                    and session_id is not distinct from cast(? as bigint)
                    and actor_type=? and actor_id is not distinct from cast(? as bigint) and returned_at is null
                """, result.providerStatus(), result.providerMessageId(), result.accepted(), identity.tenantId(), identity.sourceAppId(),
                identity.deliveryId(), identity.deliveryVersion(), identity.registrationId(), identity.revision(), identity.bindingId(),
                identity.bindingGeneration(), identity.providerCode(), identity.executionReference(), identity.jobId(),
                identity.jobAttempt(), identity.sessionId(), identity.actorType(), identity.actorId()) == 1;
    }
}
