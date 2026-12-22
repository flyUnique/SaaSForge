package io.saasforge.app.credential.upgrade;

import com.wechat.pay.java.core.http.HostName;
import com.wechat.pay.java.core.util.PemUtil;
import io.saasforge.app.credential.payment.WechatMerchantTarget;
import io.saasforge.app.credential.payment.WechatPaymentCutover;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.BindingPlan;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.MaterialOrigin;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.SourceCoordinate;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_CALLBACK_DECRYPT;
import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_REQUEST_SIGN;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class WechatPaymentCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    private static final CredentialScope GLOBAL = CredentialScope.global();
    private static final String ENABLED = "PAYMENT_WECHAT_ENABLED";
    private static final String PRIVATE_KEY = "PAYMENT_WECHAT_MERCHANT_PRIVATE_KEY_PATH";
    private static final String API_V3_KEY = "PAYMENT_WECHAT_API_V3_KEY";
    private static final String PUBLIC_KEY = "PAYMENT_WECHAT_PUBLIC_KEY_PATH";
    private static final String SOURCE_ROOT = "SAASFORGE_WECHAT_LEGACY_KEY_ROOT";
    private static final String REVISION = "SAASFORGE_WECHAT_LEGACY_EFFECTIVE_REVISION";
    private static final String APP_GRANTS = "SAASFORGE_WECHAT_LEGACY_APP_GRANTS";
    private static final String ATTEMPTS = "SAASFORGE_WECHAT_LEGACY_ATTEMPTS";
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private static final int MAX_PEM_BYTES = 32768;

    @Override public String batchCode() {
        return WechatPaymentCutover.BATCH;
    }

    @Override public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment);
    }

    record Grant(long appId, String merchantProfileCode) {
        Grant {
            if (appId <= 0 || !validCode(merchantProfileCode)) throw failure("WECHAT_LEGACY_APP_GRANT_INVALID");
        }
    }

    record Attempt(long tenantId, long appId, long paymentId, long attemptId, long attemptVersion,
            String merchantProfileCode, String tradeNo, String merchantId, String providerAppId) {
        Attempt {
            if (tenantId <= 0 || appId <= 0 || paymentId <= 0 || attemptId <= 0 || attemptVersion < 0
                    || !validCode(merchantProfileCode) || !validCode(tradeNo) || !validCode(merchantId)
                    || !validCode(providerAppId)) throw failure("WECHAT_LEGACY_ATTEMPT_INVALID");
        }
    }

    private record Eligible(Attempt attempt, String status, Timestamp acceptedAt) { }

    private record Plan(WechatMerchantTarget target, String sourceRevision, Path signingPath,
            List<Grant> grants, List<Attempt> attempts) {
        Authorization authorization(WechatMerchantTarget.Use use) {
            var source = new SourceCoordinate(batch(), GLOBAL, null, "wechat-pay-effective", use.name(), sourceRevision);
            return new Authorization(source, use == WECHAT_REQUEST_SIGN ? MaterialOrigin.CONTROLLED_FILE
                    : MaterialOrigin.DEPLOYMENT_VARIABLE, GLOBAL,
                    new BindingPlan(GLOBAL, batch(), use.name(), target.policy(use), use.scheme(), 1L, true));
        }

        WechatMerchantTarget.Use use(Authorization authorization) {
            if (authorization(WECHAT_REQUEST_SIGN).equals(authorization)) return WECHAT_REQUEST_SIGN;
            if (authorization(WECHAT_CALLBACK_DECRYPT).equals(authorization)) return WECHAT_CALLBACK_DECRYPT;
            throw failure("WECHAT_LEGACY_SOURCE_CHANGED");
        }
    }

    private record Source(Function<String, String> environment) implements CredentialAdoptionSource {
        @Override public String batchCode() { return batch(); }
        @Override public String stageVersion() { return WechatPaymentCutover.STAGE; }

        @Override public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var plan = plan();
            if (plan == null) return List.of();
            return List.of(new InventoryItem(plan.authorization(WECHAT_REQUEST_SIGN), Files.isReadable(plan.signingPath())),
                    new InventoryItem(plan.authorization(WECHAT_CALLBACK_DECRYPT), environment.apply(API_V3_KEY) != null));
        }

        @Override public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table payment, payment_attempt, payment_wechat_merchant_revision,
                        payment_wechat_merchant_selection, payment_wechat_app_grant,
                        payment_wechat_attempt_pin, payment_wechat_provider_effect in share row exclusive mode
                    """);
        }

        @Override public boolean quiescent(JdbcTemplate jdbc) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from payment_attempt a
                        join payment p on p.id=a.payment_id and p.tenant_id=a.tenant_id
                        where a.channel='WECHAT_JSAPI' and a.status='FAILED'
                          and a.failure_code='PAYMENT_CHANNEL_START_FAILED' and p.status='PENDING')
                    """, Boolean.class))) return false;
            var plan = plan();
            var actual = eligible(jdbc, plan);
            return plan == null ? actual.isEmpty() : actual.stream().map(Eligible::attempt).toList().equals(plan.attempts())
                    && plan.attempts().stream().allMatch(item -> plan.grants().contains(new Grant(item.appId(), item.merchantProfileCode())));
        }

        @Override public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            var plan = requirePlan();
            if (plan.use(authorization) == WECHAT_REQUEST_SIGN) {
                try {
                    String key = Base64.getEncoder().encodeToString(PemUtil.loadPrivateKeyFromString(pem(plan.signingPath())).getEncoded());
                    return new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.RSA_PKCS8, key);
                } catch (RuntimeException rejected) {
                    throw failure("WECHAT_LEGACY_SIGNING_KEY_INVALID");
                }
            }
            byte[] plaintext = required(environment, API_V3_KEY).getBytes(UTF_8);
            try {
                if (plaintext.length != 32) throw failure("WECHAT_LEGACY_AES_KEY_INVALID");
                return new CredentialMaterial.Aes256GcmKey(Base64.getEncoder().encodeToString(plaintext));
            } finally {
                Arrays.fill(plaintext, (byte) 0);
            }
        }

        @Override public CredentialConsumerRef prepareConsumer(JdbcTemplate jdbc, Authorization authorization, String reference) {
            var plan = requirePlan();
            plan.use(authorization);
            var target = plan.target();
            jdbc.update("""
                    insert into payment_wechat_merchant_revision (id,merchant_id,provider_app_id,endpoint,notify_url,merchant_serial,
                        provider_serial,public_key_base64,configuration_digest,created_by_type,created_execution_reference,created_at)
                    values (?,?,?,?,?,?,?,?,?,'SYSTEM',?,clock_timestamp()) on conflict (configuration_digest) where created_by_type = 'SYSTEM' do nothing
                    """, MybatisPlusIdGenerator.nextId(), target.merchantId(), target.providerAppId(), target.host().name(),
                    target.notifyUrl().toASCIIString(), target.merchantSerial(), target.providerSerial(), target.publicKeyBase64(),
                    target.configurationDigest(), reference);
            return consumer(jdbc, authorization);
        }

        @Override public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            var plan = requirePlan();
            plan.use(authorization);
            Long id = jdbc.query("""
                    select id from payment_wechat_merchant_revision where configuration_digest=? and merchant_id=? and created_by_type='SYSTEM'
                        and provider_app_id=? and endpoint=? and notify_url=? and merchant_serial=? and provider_serial=?
                        and public_key_base64=? and aes_overlap_until is null
                    """, (rs, row) -> rs.getLong(1), plan.target().configurationDigest(), plan.target().merchantId(),
                    plan.target().providerAppId(), plan.target().host().name(), plan.target().notifyUrl().toASCIIString(),
                    plan.target().merchantSerial(), plan.target().providerSerial(), plan.target().publicKeyBase64())
                    .stream().findFirst().orElseThrow(() -> failure("WECHAT_MERCHANT_REGISTRATION_MISSING"));
            return new CredentialConsumerRef(batch(), id);
        }

        @Override public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            if (!bindingMatches(jdbc, authorization, binding)) throw failure("WECHAT_MERCHANT_BINDING_MISMATCH");
        }

        @Override public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var use = requirePlan().use(authorization);
            return consumer(jdbc, authorization).equals(binding.consumer())
                    && GLOBAL.equals(binding.scope()) && GLOBAL.equals(binding.consumerScope())
                    && use.name().equals(binding.purpose()) && use.scheme() == binding.scheme()
                    && authorization.binding().policy().equals(binding.consumerPolicy())
                    && Long.valueOf(1L).equals(binding.fixedMaterialVersion()) && binding.status() == CredentialBinding.Status.ACTIVE;
        }

        @Override public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            return source.kind().equals(batch()) && source.code().equals(binding.purpose()) && GLOBAL.equals(binding.scope())
                    && !Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from payment_wechat_merchant_selection where current_revision_id=? or previous_revision_id=?
                        union all select 1 from payment_wechat_attempt_pin where signing_binding_id=?)
                    """, Boolean.class, binding.consumer().id(), binding.consumer().id(), binding.id()));
        }

        @Override public void finishCutover(JdbcTemplate jdbc, String reference) {
            var plan = requirePlan();
            if (!quiescent(jdbc)) throw failure("WECHAT_LEGACY_ATTEMPT_INVENTORY_CHANGED");
            var consumer = consumer(jdbc, plan.authorization(WECHAT_REQUEST_SIGN));
            var signing = jdbc.query("""
                    select e.target_binding_id,e.target_binding_generation from credential_import_entry e
                    join credential_adoption_batch b on b.id=e.adoption_attempt_id
                    where b.batch_code=? and b.superseded_by_attempt_id is null and e.source_code=? and e.target_consumer_id=?
                    """, (rs, row) -> new Signing(rs.getLong(1), rs.getLong(2)),
                    batch(), WECHAT_REQUEST_SIGN.name(), consumer.id())
                    .stream().findFirst().orElseThrow(() -> failure("WECHAT_SIGNING_BINDING_MISSING"));
            if (jdbc.update("""
                    insert into payment_wechat_merchant_selection (singleton_id,current_revision_id,version_no,created_by_type,
                        created_execution_reference,created_at,updated_by_type,updated_execution_reference,updated_at)
                    values (1,?,0,'SYSTEM',?,clock_timestamp(),'SYSTEM',?,clock_timestamp())
                    on conflict (singleton_id) do nothing
                    """, consumer.id(), reference, reference) != 1) throw failure("WECHAT_MERCHANT_ALREADY_SELECTED");
            jdbc.update("""
                    insert into payment_wechat_merchant_selection_event (id,selected_revision_id,actor_type,
                        execution_reference,occurred_at) values (?,?,'SYSTEM',?,clock_timestamp())
                    """, MybatisPlusIdGenerator.nextId(), consumer.id(), reference);
            for (Grant grant : plan.grants()) {
                if (jdbc.update("""
                        insert into payment_wechat_app_grant (app_id,merchant_profile_code,merchant_revision_id,granted_by_type,
                            grant_execution_reference,granted_at)
                        select id,?,?,'SYSTEM',?,clock_timestamp() from sys_app where id=? and status='ACTIVE'
                        """, grant.merchantProfileCode(), consumer.id(), reference, grant.appId()) != 1) {
                    throw failure("WECHAT_LEGACY_APP_GRANT_CHANGED");
                }
            }
            for (Eligible item : eligible(jdbc, plan)) pin(jdbc, item, consumer.id(), signing, reference);
        }

        private Plan requirePlan() {
            var plan = plan();
            if (plan == null) throw failure("WECHAT_LEGACY_SOURCE_CHANGED");
            return plan;
        }

        private Plan plan() {
            String enabled = required(environment, ENABLED);
            if ("false".equalsIgnoreCase(enabled)) return null;
            if (!"true".equalsIgnoreCase(enabled)) throw failure("WECHAT_LEGACY_EFFECTIVE_CONFIGURATION_REQUIRED");
            Path privateKey = keyPath(environment, PRIVATE_KEY);
            Path publicKey = keyPath(environment, PUBLIC_KEY);
            String version = required(environment, REVISION);
            if (!validCode(version)) throw failure("WECHAT_LEGACY_EFFECTIVE_CONFIGURATION_REQUIRED");
            String encoded;
            try {
                encoded = Base64.getEncoder().encodeToString(PemUtil.loadPublicKeyFromString(pem(publicKey)).getEncoded());
            } catch (RuntimeException invalid) {
                throw failure("WECHAT_LEGACY_PUBLIC_KEY_INVALID");
            }
            var target = new WechatMerchantTarget(1L, required(environment, "PAYMENT_WECHAT_MERCHANT_ID"),
                    required(environment, "PAYMENT_WECHAT_APP_ID"), HostName.API,
                    URI.create(required(environment, "PAYMENT_WECHAT_NOTIFY_URL")),
                    required(environment, "PAYMENT_WECHAT_MERCHANT_CERTIFICATE_SERIAL_NO"),
                    required(environment, "PAYMENT_WECHAT_PUBLIC_KEY_ID"), encoded, null);
            List<Grant> grants = JSON.readValue(required(environment, APP_GRANTS), new TypeReference<List<Grant>>() { });
            List<Attempt> attempts = JSON.readValue(required(environment, ATTEMPTS), new TypeReference<List<Attempt>>() { })
                    .stream().sorted(Comparator.comparingLong(Attempt::attemptId)).toList();
            if (grants.isEmpty() || grants.stream().distinct().count() != grants.size()
                    || attempts.stream().map(Attempt::attemptId).distinct().count() != attempts.size()) {
                throw failure("WECHAT_LEGACY_INVENTORY_INVALID");
            }
            String revision = "v1-" + Sha256Digests.framed(version, target.configurationDigest(), privateKey.toString(),
                    JSON.writeValueAsString(grants), JSON.writeValueAsString(attempts));
            return new Plan(target, revision, privateKey, List.copyOf(grants), attempts);
        }
    }

    private record Signing(Long id, long generation) { }

    private static void pin(JdbcTemplate jdbc, Eligible item, Long target, Signing signing, String reference) {
        var attempt = item.attempt();
        jdbc.update("""
                insert into payment_wechat_attempt_pin (tenant_id,source_app_id,payment_id,attempt_id,merchant_revision_id,
                    signing_binding_id,signing_binding_generation,pinned_at) values (?,?,?,?,?,?,?,clock_timestamp())
                """, attempt.tenantId(), attempt.appId(), attempt.paymentId(), attempt.attemptId(), target, signing.id(), signing.generation());
        if ("SUCCEEDED".equals(item.status())) return;
        jdbc.update("""
                insert into payment_wechat_provider_effect (id,tenant_id,source_app_id,payment_id,attempt_id,operation,merchant_revision_id,
                    signing_binding_id,signing_binding_generation,outcome,origin,adoption_execution_reference,admitted_at,outcome_at)
                values (?,?,?,?,?,'PREPAY',?,?,?,?,'LEGACY_ADOPTION',?,?,clock_timestamp())
                """, MybatisPlusIdGenerator.nextId(), attempt.tenantId(), attempt.appId(), attempt.paymentId(), attempt.attemptId(),
                target, signing.id(), signing.generation(), "INITIATING".equals(item.status()) ? "UNKNOWN" : "CONFIRMED",
                reference, item.acceptedAt());
    }

    private static List<Eligible> eligible(JdbcTemplate jdbc, Plan plan) {
        return jdbc.query("""
                select p.tenant_id,p.source_app_id,p.id as payment_id,a.id,a.version_no,a.merchant_profile_code,a.merchant_trade_no,
                    a.status,a.created_at
                from payment_attempt a join payment p on p.id=a.payment_id and p.tenant_id=a.tenant_id
                where a.channel='WECHAT_JSAPI' and (a.status='SUCCEEDED' or
                    p.status='PENDING' and a.status in ('INITIATING','AWAITING_PAYMENT'))
                order by a.id
                """, (rs, row) -> new Eligible(new Attempt(rs.getLong("tenant_id"), rs.getLong("source_app_id"),
                rs.getLong("payment_id"), rs.getLong("id"), rs.getLong("version_no"), rs.getString("merchant_profile_code"),
                rs.getString("merchant_trade_no"), plan == null ? "unconfigured" : plan.target().merchantId(),
                plan == null ? "unconfigured" : plan.target().providerAppId()), rs.getString("status"), rs.getTimestamp("created_at")));
    }

    private static Path keyPath(Function<String, String> environment, String key) {
        try {
            Path root = Path.of(required(environment, SOURCE_ROOT));
            String location = required(environment, key);
            Path path = location.startsWith("file:") ? Path.of(URI.create(location)) : Path.of(location);
            if (!root.isAbsolute() || !path.isAbsolute()) throw failure("WECHAT_LEGACY_PEM_SOURCE_DENIED");
            var verified = path.toRealPath();
            if (!verified.startsWith(root.toRealPath()) || !Files.isRegularFile(verified)) {
                throw failure("WECHAT_LEGACY_PEM_SOURCE_DENIED");
            }
            return verified;
        } catch (IOException | IllegalArgumentException invalid) {
            throw failure("WECHAT_LEGACY_PEM_SOURCE_DENIED");
        }
    }

    private static String pem(Path path) {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_PEM_BYTES + 1);
            try {
                if (bytes.length > MAX_PEM_BYTES) throw failure("WECHAT_LEGACY_PEM_SOURCE_DENIED");
                return new String(bytes, UTF_8);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (IOException rejected) {
            throw failure("WECHAT_LEGACY_PEM_SOURCE_DENIED");
        }
    }

    private static String required(Function<String, String> environment, String key) {
        String value = environment.apply(key);
        if (value == null || value.isBlank()) throw failure("WECHAT_LEGACY_EFFECTIVE_CONFIGURATION_REQUIRED");
        return value;
    }

    private static boolean validCode(String value) {
        return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}");
    }

    private static String batch() { return WechatPaymentCutover.BATCH; }
}
