package io.saasforge.app.credential.payment;

import com.wechat.pay.java.core.http.HostName;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.domain.PaymentAttemptStatus;
import io.saasforge.payment.domain.PaymentStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import io.saasforge.security.crypto.EncryptedCredential;

import java.math.BigDecimal;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

final class JdbcWechatPaymentState {
    enum Operation { PREPAY, QUERY, CLOSE }
    enum Outcome { ADMITTED, UNKNOWN, CONFIRMED, NOT_CLOSABLE }

    record Coordinates(Long tenantId, Long appId, Long paymentId, Long attemptId, String tradeNo) { }
    record Owner(Coordinates coordinates, PaymentStatus paymentStatus, PaymentAttemptStatus attemptStatus,
            String merchantProfileCode, long attemptVersion, Instant paymentDeadline, BigDecimal amount, String currency) { }
    record Pin(Long targetId, Long bindingId, long bindingGeneration) { }
    record Ingress(WechatMerchantTarget target, Instant cutoff) { }
    record Effect(Long id, Outcome outcome, EncryptedCredential launch, Instant launchExpiresAt) { }

    private static final RowMapper<WechatMerchantTarget> TARGET = (rs, row) -> {
        var target = new WechatMerchantTarget(rs.getLong("id"), rs.getString("merchant_id"), rs.getString("provider_app_id"),
                HostName.valueOf(rs.getString("endpoint")), URI.create(rs.getString("notify_url")),
                rs.getString("merchant_serial"), rs.getString("provider_serial"), rs.getString("public_key_base64"),
                instant(rs, "aes_overlap_until"));
        if (!target.configurationDigest().equals(rs.getString("configuration_digest"))) {
            throw PaymentException.channelUnavailable();
        }
        return target;
    };
    private static final String TARGET_COLUMNS = """
            r.id, r.merchant_id, r.provider_app_id, r.endpoint, r.notify_url, r.merchant_serial, r.provider_serial,
            r.public_key_base64, r.aes_overlap_until, r.configuration_digest
            """;

    private final JdbcTemplate jdbc;

    JdbcWechatPaymentState(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Owner owner(Coordinates key, boolean lock) {
        var payment = one(jdbc.query("""
                select status, expires_at, amount, currency from payment where tenant_id=? and source_app_id=? and id=?
                """ + (lock ? " for update" : ""), (rs, row) -> new PaymentFact(
                PaymentStatus.valueOf(rs.getString("status")), instant(rs, "expires_at"), rs.getBigDecimal("amount"),
                rs.getString("currency")),
                key.tenantId(), key.appId(), key.paymentId())).orElseThrow(PaymentException::channelUnavailable);
        return one(jdbc.query("""
                select status, merchant_profile_code, version_no from payment_attempt
                where tenant_id=? and payment_id=? and id=? and channel='WECHAT_JSAPI' and merchant_trade_no=?
                """ + (lock ? " for update" : ""), (rs, row) -> new Owner(key, payment.status(),
                PaymentAttemptStatus.valueOf(rs.getString("status")), rs.getString("merchant_profile_code"),
                rs.getLong("version_no"), payment.deadline(), payment.amount(), payment.currency()), key.tenantId(), key.paymentId(), key.attemptId(),
                key.tradeNo())).orElseThrow(PaymentException::channelUnavailable);
    }

    void lockActiveAppScope(Coordinates key) {
        if (jdbc.queryForList("""
                select t.id from sys_tenant t join sys_tenant_app g on g.tenant_id=t.id
                    join sys_app a on a.id=g.app_id
                where t.id=? and a.id=? and t.status='ACTIVE' and g.status='ACTIVE' and a.status='ACTIVE'
                for share of t,g,a
                """, Long.class, key.tenantId(), key.appId()).size() != 1) throw PaymentException.channelUnavailable();
    }

    void lockPlatformTenant(Long id) {
        if (jdbc.queryForList("""
                select id from sys_tenant where id=? and tenant_type='ADMIN' and status='ACTIVE' for share
                """, Long.class, id).size() != 1) throw PaymentException.notificationInvalid();
    }

    WechatMerchantTarget selectedFor(Owner owner, boolean lock) {
        return one(jdbc.query("select " + TARGET_COLUMNS + """
                from payment_wechat_merchant_selection s
                join payment_wechat_app_grant a on a.merchant_revision_id=s.current_revision_id
                join payment_wechat_merchant_revision r on r.id=s.current_revision_id
                where s.singleton_id=1 and a.app_id=? and a.merchant_profile_code=?
                """ + (lock ? " for share of s,a,r" : ""), TARGET, owner.coordinates().appId(),
                owner.merchantProfileCode())).orElseThrow(PaymentException::channelUnavailable);
    }

    Ingress callbackFor(String serial, Instant now, boolean lock) {
        return one(jdbc.query("select " + TARGET_COLUMNS + """
                , case when r.id=s.current_revision_id then null else s.previous_until end as ingress_cutoff
                from payment_wechat_merchant_selection s
                join payment_wechat_merchant_revision r on
                    (r.id=s.current_revision_id or (r.id=s.previous_revision_id and s.previous_until>?))
                where s.singleton_id=1 and r.provider_serial=?
                order by (r.id=s.current_revision_id) desc limit 1
                """ + (lock ? " for share of s,r" : ""),
                (rs, row) -> new Ingress(TARGET.mapRow(rs, row), instant(rs, "ingress_cutoff")), Timestamp.from(now), serial))
                .orElseThrow(PaymentException::notificationInvalid);
    }

    WechatMerchantTarget target(Long id, boolean lock) {
        return one(jdbc.query("select " + TARGET_COLUMNS + """
                from payment_wechat_merchant_revision r where r.id=?
                """ + (lock ? " for share of r" : ""), TARGET, id)).orElseThrow(PaymentException::channelUnavailable);
    }

    Optional<Pin> pin(Coordinates key) {
        return one(jdbc.query("""
                select merchant_revision_id, signing_binding_id, signing_binding_generation
                from payment_wechat_attempt_pin where tenant_id=? and source_app_id=? and payment_id=? and attempt_id=?
                """, (rs, row) -> new Pin(rs.getLong("merchant_revision_id"), rs.getLong("signing_binding_id"),
                rs.getLong("signing_binding_generation")), key.tenantId(), key.appId(), key.paymentId(), key.attemptId()));
    }

    Optional<EncryptedCredential> reservedStart(Coordinates key) {
        return one(jdbc.query("""
                select a.managed_prepay_intent_ciphertext, a.managed_prepay_intent_nonce, a.managed_prepay_intent_key_version
                from payment_attempt a join payment p on p.tenant_id=a.tenant_id and p.id=a.payment_id
                where p.tenant_id=? and p.source_app_id=? and p.id=? and a.id=? and a.merchant_trade_no=?
                  and a.channel='WECHAT_JSAPI' and a.managed_prepay_intent_ciphertext is not null
                """, (rs, row) -> new EncryptedCredential(rs.getString(1), rs.getString(2), rs.getString(3)),
                key.tenantId(), key.appId(), key.paymentId(), key.attemptId(), key.tradeNo()));
    }

    boolean reserveStart(Coordinates key, EncryptedCredential intent) {
        return jdbc.update("""
                update payment_attempt a set managed_prepay_intent_ciphertext=?, managed_prepay_intent_nonce=?,
                    managed_prepay_intent_key_version=?
                from payment p where p.tenant_id=a.tenant_id and p.id=a.payment_id
                  and p.tenant_id=? and p.source_app_id=? and p.id=? and a.id=? and a.merchant_trade_no=?
                  and a.channel='WECHAT_JSAPI' and a.status='INITIATING' and a.managed_prepay_intent_ciphertext is null
                """, intent.ciphertext(), intent.nonce(), intent.keyVersion(), key.tenantId(), key.appId(),
                key.paymentId(), key.attemptId(), key.tradeNo()) == 1;
    }

    Optional<Effect> effect(Coordinates key, Operation operation) {
        return one(jdbc.query("""
                select id, outcome, launch_ciphertext, launch_nonce, launch_key_version, launch_expires_at
                from payment_wechat_provider_effect
                where tenant_id=? and source_app_id=? and payment_id=? and attempt_id=? and operation=?
                """, (rs, row) -> {
            var ciphertext = rs.getString("launch_ciphertext");
            return new Effect(rs.getLong("id"), Outcome.valueOf(rs.getString("outcome")),
                    ciphertext == null ? null : new EncryptedCredential(ciphertext, rs.getString("launch_nonce"),
                            rs.getString("launch_key_version")),
                    ciphertext == null ? null : rs.getTimestamp("launch_expires_at").toInstant());
        }, key.tenantId(), key.appId(), key.paymentId(), key.attemptId(), operation.name()));
    }

    boolean existingPrepay(Coordinates key) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from payment_wechat_provider_effect
                where tenant_id=? and source_app_id=? and payment_id=? and operation='PREPAY')
                """, Boolean.class, key.tenantId(), key.appId(), key.paymentId()));
    }

    Long admit(Coordinates key, Operation operation, WechatMerchantTarget target, CredentialBinding binding, Instant now) {
        if (operation == Operation.PREPAY) {
            if (existingPrepay(key) || reservedStart(key).isEmpty()) throw PaymentException.providerResultUnknown();
            jdbc.update("""
                    insert into payment_wechat_attempt_pin (tenant_id, source_app_id, payment_id, attempt_id,
                        merchant_revision_id, signing_binding_id, signing_binding_generation, pinned_at)
                    values (?,?,?,?,?,?,?,?)
                    """, key.tenantId(), key.appId(), key.paymentId(), key.attemptId(), target.id(), binding.id(),
                    binding.bindingGeneration(), Timestamp.from(now));
        }
        if (effect(key, operation).isPresent()) throw PaymentException.providerResultUnknown();
        Long id = MybatisPlusIdGenerator.nextId();
        jdbc.update("""
                insert into payment_wechat_provider_effect (id, tenant_id, source_app_id, payment_id, attempt_id, operation,
                    merchant_revision_id, signing_binding_id, signing_binding_generation, outcome, origin, admitted_at)
                values (?,?,?,?,?,?,?,?,?,'ADMITTED','MANAGED_WIRE',?)
                """, id, key.tenantId(), key.appId(), key.paymentId(), key.attemptId(), operation.name(), target.id(),
                binding.id(), binding.bindingGeneration(), Timestamp.from(now));
        return id;
    }

    boolean finish(Coordinates key, Long effectId, Outcome outcome, Instant now) {
        return jdbc.update("""
                update payment_wechat_provider_effect set outcome=?, outcome_at=?
                where id=? and tenant_id=? and source_app_id=? and payment_id=? and attempt_id=?
                  and outcome in ('ADMITTED','UNKNOWN')
                """, outcome.name(), Timestamp.from(now), effectId, key.tenantId(), key.appId(), key.paymentId(),
                key.attemptId()) == 1;
    }

    void settleTerminalTrade(Coordinates key, Outcome closeOutcome, Instant now) {
        jdbc.update("""
                update payment_wechat_provider_effect
                set outcome=case when operation='PREPAY' then 'CONFIRMED' else ? end, outcome_at=?
                where tenant_id=? and source_app_id=? and payment_id=? and attempt_id=?
                  and operation in ('PREPAY','CLOSE') and outcome in ('ADMITTED','UNKNOWN')
                """, closeOutcome.name(), Timestamp.from(now), key.tenantId(), key.appId(), key.paymentId(), key.attemptId());
    }

    boolean confirmLaunch(Coordinates key, Long effectId, EncryptedCredential launch, Instant expiresAt, Instant now) {
        return jdbc.update("""
                update payment_wechat_provider_effect
                set outcome='CONFIRMED', outcome_at=?, launch_ciphertext=?, launch_nonce=?, launch_key_version=?, launch_expires_at=?
                where id=? and tenant_id=? and source_app_id=? and payment_id=? and attempt_id=? and operation='PREPAY'
                  and origin='MANAGED_WIRE' and launch_ciphertext is null
                """, Timestamp.from(now), launch.ciphertext(), launch.nonce(), launch.keyVersion(), Timestamp.from(expiresAt),
                effectId, key.tenantId(), key.appId(), key.paymentId(), key.attemptId()) == 1;
    }

    boolean bindingStillNeeded(CredentialBinding binding) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                    select 1 from payment_wechat_merchant_selection s
                    join payment_wechat_merchant_revision r on r.id=?
                    where (s.current_revision_id=r.id or (s.previous_revision_id=r.id and s.previous_until>clock_timestamp()))
                      and (? <> 'WECHAT_CALLBACK_OVERLAP' or r.aes_overlap_until>clock_timestamp())
                    union all
                    select 1 from payment_wechat_attempt_pin pin
                    join payment p on p.id=pin.payment_id and p.tenant_id=pin.tenant_id and p.source_app_id=pin.source_app_id
                    where pin.signing_binding_id=? and p.status='PENDING'
                    union all
                    select 1 from payment_wechat_provider_effect e
                    where e.signing_binding_id=? and e.outcome in ('ADMITTED','UNKNOWN')
                )
                """, Boolean.class, binding.consumer().id(), binding.purpose(), binding.id(), binding.id()));
    }

    Optional<Coordinates> verifiedTrade(String tradeNo) {
        return one(jdbc.query("""
                select p.tenant_id,p.source_app_id,p.id as payment_id,a.id as attempt_id,a.merchant_trade_no
                from payment_attempt a join payment p on p.id=a.payment_id and p.tenant_id=a.tenant_id
                where a.channel='WECHAT_JSAPI' and a.merchant_trade_no=?
                """, (rs, row) -> new Coordinates(rs.getLong("tenant_id"), rs.getLong("source_app_id"),
                rs.getLong("payment_id"), rs.getLong("attempt_id"), rs.getString("merchant_trade_no")), tradeNo));
    }

    private static <T> Optional<T> one(List<T> rows) {
        if (rows.size() > 1) throw PaymentException.channelUnavailable();
        return rows.stream().findFirst();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private record PaymentFact(PaymentStatus status, Instant deadline, BigDecimal amount, String currency) { }
}
