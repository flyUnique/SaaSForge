package io.saasforge.app.credential.payment;

import com.wechat.pay.java.core.http.HostName;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_CALLBACK_DECRYPT;
import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_CALLBACK_OVERLAP;
import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_REQUEST_SIGN;

final class WechatMerchantManagement {
    static final String RECORD = "credential:platform-record";
    static final String BINDING = "credential:platform-binding";
    private static final Duration MAX_OVERLAP = Duration.ofMinutes(10);
    private static final CredentialScope GLOBAL = CredentialScope.global();

    record Selection(Long revisionId, long version) { }
    record Revision(Long id, String merchantId, String providerAppId, String endpoint, String notifyUrl,
            String merchantSerial, String providerSerial, Instant overlapUntil, boolean selected) { }

    private final JdbcTemplate jdbc;
    private final JdbcWechatPaymentState state;
    private final CurrentCredentialUser users;
    private final CredentialRepository credentials;
    private final CredentialBindingRepository bindings;
    private final CredentialBindingService bindingService;
    private final TransactionTemplate transactions;
    private final Clock clock;

    WechatMerchantManagement(JdbcTemplate jdbc, CurrentCredentialUser users, CredentialRepository credentials,
            CredentialBindingRepository bindings, CredentialBindingService bindingService, PlatformTransactionManager manager, Clock clock) {
        this.jdbc = jdbc;
        this.state = new JdbcWechatPaymentState(jdbc);
        this.users = users;
        this.credentials = credentials;
        this.bindings = bindings;
        this.bindingService = bindingService;
        this.transactions = new TransactionTemplate(manager);
        this.clock = clock;
    }

    List<Revision> list(SecurityContext supplied) {
        manager(supplied, "read");
        return jdbc.query("""
                select r.id,r.merchant_id,r.provider_app_id,r.endpoint,r.notify_url,r.merchant_serial,r.provider_serial,
                    r.aes_overlap_until,coalesce(s.current_revision_id=r.id,false) as selected
                from payment_wechat_merchant_revision r left join payment_wechat_merchant_selection s on s.singleton_id=1
                order by r.created_at desc,r.id desc limit 100
                """, (row, index) -> new Revision(row.getLong("id"), row.getString("merchant_id"), row.getString("provider_app_id"),
                row.getString("endpoint"), row.getString("notify_url"), row.getString("merchant_serial"), row.getString("provider_serial"),
                row.getTimestamp("aes_overlap_until") == null ? null : row.getTimestamp("aes_overlap_until").toInstant(),
                row.getBoolean("selected")));
    }

    Selection selection(SecurityContext supplied) {
        manager(supplied, "read");
        return current(false);
    }

    WechatMerchantTarget register(SecurityContext supplied, String merchantId, String providerAppId, HostName host,
            URI notifyUrl, String merchantSerial, String providerSerial, String publicKey, Instant overlapUntil) {
        var actor = manager(supplied, "write");
        var target = new WechatMerchantTarget(MybatisPlusIdGenerator.nextId(), merchantId, providerAppId, host, notifyUrl,
                merchantSerial, providerSerial, publicKey, boundedOverlap(overlapUntil));
        jdbc.update("""
                insert into payment_wechat_merchant_revision (id,merchant_id,provider_app_id,endpoint,notify_url,merchant_serial,
                    provider_serial,public_key_base64,aes_overlap_until,configuration_digest,created_by_type,created_by_id,created_at)
                values (?,?,?,?,?,?,?,?,?,?,'SYS_USER',?,clock_timestamp())
                """, target.id(), target.merchantId(), target.providerAppId(), target.host().name(), target.notifyUrl().toASCIIString(),
                target.merchantSerial(), target.providerSerial(), target.publicKeyBase64(), timestamp(target.aesOverlapUntil()),
                target.configurationDigest(), actor.actor().actorId());
        return target;
    }

    void grant(SecurityContext supplied, Long revisionId, Long appId, String profile) {
        var actor = manager(supplied, "write");
        if (profile == null || !profile.matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}")) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "WECHAT_MERCHANT_PROFILE_INVALID");
        }
        transactions.executeWithoutResult(status -> {
            var target = state.target(revisionId, true);
            if (jdbc.update("""
                    insert into payment_wechat_app_grant (app_id,merchant_profile_code,merchant_revision_id,granted_by_type,granted_by_id,granted_at)
                    select id,?,?,'SYS_USER',?,clock_timestamp() from sys_app where id=? and status='ACTIVE'
                    """, profile, target.id(), actor.actor().actorId(), appId) != 1) throw denied();
        });
    }

    CredentialBinding bind(SecurityContext supplied, Long revisionId, WechatMerchantTarget.Use use, Long credentialId) {
        var actor = manager(supplied, "read");
        if (!actor.hasPermission(BINDING + ":write") || !actor.hasDataScope(BINDING, DataScopeType.ALL)) throw denied();
        var target = state.target(revisionId, false);
        var root = credentials.find(GLOBAL, credentialId).orElseThrow(WechatMerchantManagement::denied);
        return bindingService.bindScoped(actor, new BindCredentialCommand(GLOBAL, root.id(), GLOBAL,
                target.consumer(), use.name(), target.policy(use), use.scheme(), root.currentVersion()));
    }

    Selection select(SecurityContext supplied, Long revisionId, Long expectedRevision, long expectedVersion, Instant previousUntil) {
        var actor = manager(supplied, "write");
        return transactions.execute(status -> {
            Selection current = current(true);
            if (!Objects.equals(current.revisionId(), expectedRevision) || current.version() != expectedVersion) throw conflict();
            var target = state.target(revisionId, true);
            var previous = expectedRevision == null ? null
                    : revisionId.equals(expectedRevision) ? target : state.target(expectedRevision, true);
            binding(target, WECHAT_REQUEST_SIGN);
            binding(target, WECHAT_CALLBACK_DECRYPT);
            if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from payment_wechat_app_grant g join sys_app a on a.id=g.app_id
                      where g.merchant_revision_id=? and a.status='ACTIVE')
                    """, Boolean.class, revisionId))) throw denied();
            if (revisionId.equals(expectedRevision)) return current;

            Instant until = boundedOverlap(previousUntil);
            if (expectedRevision == null) {
                if (until != null || target.aesOverlapUntil() != null) throw denied();
            } else {
                if (!target.sameMerchant(previous) && outstanding(expectedRevision)) throw conflict();
                if (until != null && previous.providerSerial().equals(target.providerSerial())
                        && !previous.publicKeyBase64().equals(target.publicKeyBase64())) throw conflict();
                var oldKey = until == null && target.aesOverlapUntil() == null ? null : binding(previous, WECHAT_CALLBACK_DECRYPT);
                if (target.aesOverlapUntil() != null) {
                    boundedOverlap(target.aesOverlapUntil());
                    var overlap = binding(target, WECHAT_CALLBACK_OVERLAP);
                    if (!target.sameMerchant(previous) || !oldKey.credentialId().equals(overlap.credentialId())
                            || !Objects.equals(oldKey.fixedMaterialVersion(), overlap.fixedMaterialVersion())) throw denied();
                }
            }
            Long actorId = actor.actor().actorId();
            int written = expectedRevision == null ? jdbc.update("""
                    insert into payment_wechat_merchant_selection (singleton_id,current_revision_id,version_no,created_by_type,
                        created_by_id,created_at,updated_by_type,updated_by_id,updated_at)
                    values (1,?,0,'SYS_USER',?,clock_timestamp(),'SYS_USER',?,clock_timestamp())
                    on conflict (singleton_id) do nothing
                    """, revisionId, actorId, actorId) : jdbc.update("""
                    update payment_wechat_merchant_selection set current_revision_id=?,previous_revision_id=?,previous_until=?,
                      version_no=version_no+1,updated_by_type='SYS_USER',updated_by_id=?,updated_execution_reference=null,updated_at=clock_timestamp()
                    where singleton_id=1 and current_revision_id=? and version_no=?
                    """, revisionId, until == null ? null : expectedRevision, timestamp(until), actorId, expectedRevision, expectedVersion);
            if (written != 1) throw conflict();
            jdbc.update("""
                    insert into payment_wechat_merchant_selection_event (id,original_revision_id,selected_revision_id,
                        previous_until,actor_type,actor_id,occurred_at) values (?,?,?,?,'SYS_USER',?,clock_timestamp())
                    """, MybatisPlusIdGenerator.nextId(), expectedRevision, revisionId, timestamp(until), actorId);
            return new Selection(revisionId, expectedRevision == null ? 0 : expectedVersion + 1);
        });
    }

    private Selection current(boolean lock) {
        return jdbc.query("""
                select current_revision_id,version_no from payment_wechat_merchant_selection where singleton_id=1
                """ + (lock ? " for update" : ""), (row, index) -> new Selection(row.getLong(1), row.getLong(2)))
                .stream().findFirst().orElse(new Selection(null, 0));
    }

    private boolean outstanding(Long revisionId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                    select 1 from payment_wechat_attempt_pin pin
                    join payment p on p.id=pin.payment_id and p.tenant_id=pin.tenant_id and p.source_app_id=pin.source_app_id
                    where pin.merchant_revision_id=? and p.status='PENDING'
                    union all
                    select 1 from payment_wechat_provider_effect where merchant_revision_id=? and outcome in ('ADMITTED','UNKNOWN')
                )
                """, Boolean.class, revisionId, revisionId));
    }

    private CredentialBinding binding(WechatMerchantTarget target, WechatMerchantTarget.Use use) {
        var binding = bindings.findActiveConsumer(GLOBAL, target.consumer(), use.name())
                .filter(value -> GLOBAL.equals(value.scope()) && value.scheme() == use.scheme()
                        && GLOBAL.equals(value.consumerScope()) && target.consumer().equals(value.consumer())
                        && target.policy(use).equals(value.consumerPolicy()) && value.fixedMaterialVersion() != null)
                .orElseThrow(WechatMerchantManagement::denied);
        var root = credentials.findForUpdate(GLOBAL, binding.credentialId()).orElseThrow(WechatMerchantManagement::denied);
        var material = credentials.version(GLOBAL, root.id(), binding.fixedMaterialVersion())
                .orElseThrow(WechatMerchantManagement::denied);
        Instant now = clock.instant();
        if (root.status() != CredentialStatus.ACTIVE || root.currentVersion() != binding.fixedMaterialVersion()
                || root.policyGeneration() != binding.policyGeneration() || root.kind() != material.kind()
                || root.kind() != use.scheme().kind()
                || credentials.secret(GLOBAL, root.id(), root.currentVersion()).isEmpty()
                || root.expiresAt() != null && !now.isBefore(root.expiresAt())
                || material.expiresAt() != null && !now.isBefore(material.expiresAt())
                || bindings.findForUpdate(GLOBAL, binding.id()).filter(binding::equals).isEmpty()) throw denied();
        return binding;
    }

    private SecurityContext manager(SecurityContext supplied, String action) {
        var current = users.requireRecord(supplied, GLOBAL, action);
        if (!current.hasDataScope(RECORD, DataScopeType.ALL)) throw denied();
        return current;
    }

    private Instant boundedOverlap(Instant until) {
        if (until == null) return null;
        Instant now = clock.instant();
        if (!now.isBefore(until) || until.isAfter(now.plus(MAX_OVERLAP))) {
            throw new CredentialException(ErrorType.BAD_REQUEST, "WECHAT_MERCHANT_OVERLAP_INVALID");
        }
        return until.truncatedTo(ChronoUnit.MICROS);
    }

    private static Timestamp timestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static CredentialException denied() {
        return new CredentialException(ErrorType.FORBIDDEN, "WECHAT_PAYMENT_CREDENTIAL_DENIED");
    }

    private static CredentialException conflict() {
        return new CredentialException(ErrorType.CONFLICT, "WECHAT_MERCHANT_SELECTION_CONFLICT");
    }
}
