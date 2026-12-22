package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.payment.WechatPaymentCutover;
import io.saasforge.app.credential.payment.WechatLegacyGateFixture;
import io.saasforge.payment.adapter.channel.wechat.ControlledWechatSdkPeer;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.port.PaymentChannelStartRequest;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class WechatPaymentCredentialAdoptionPostgresTest {
    private static final String KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private static final String API_KEY = "temporary-fixture-only-aes-key!!";

    @TempDir Path files;

    public static void verifyEmpty(DataSource db) {
        var stage = command(db, Map.of("PAYMENT_WECHAT_ENABLED", "false"))
                .run(Phase.STAGE, new Manifest(List.of()), proof("explicit-empty"), null);
        assertThat(stage.state()).isEqualTo("VERIFIED_EMPTY");
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void explicitOriginalSourcesAreReenteredAndLiveAttemptIsPinnedWithoutNewWire(String image) throws Exception {
        try (var container = new PostgreSQLContainer(image); var peer = new ControlledWechatSdkPeer();
                var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            container.start();
            var db = new DriverManagerDataSource(container.getJdbcUrl(), container.getUsername(), container.getPassword());
            Flyway.configure().dataSource(db).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(db);
            PlatformSchemaFixture.seedScope(db, 902L, 903L);
            oldAttempt(jdbc, 1L, 1L, 9101L, 9201L, "INITIATING");
            oldAttempt(jdbc, 902L, 903L, 9102L, 9202L, "AWAITING_PAYMENT");
            existingPaymentAttempt(jdbc, 903L, 9102L, 9203L, "AWAITING_PAYMENT");

            Map<String, String> effective = new HashMap<>(effective(peer));
            var source = factory().create(effective::get);
            var manifest = new Manifest(source.inventory(jdbc).stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            assertThat(manifest.authorizations()).hasSize(2);
            var run = command(db, effective);

            assertThat(run.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null).ready()).isFalse();
            assertThat(run.run(Phase.PREFLIGHT, manifest, null, null).ready()).isTrue();
            jdbc.update("update payment_attempt set version_no=1 where id=9201");
            assertThat(FileParseDeliveryAdoptionFixture.restage(run, manifest, proof("drift")).code()).isEqualTo("SOURCE_NOT_QUIESCENT");
            jdbc.update("update payment_attempt set version_no=0 where id=9201");
            var staged = FileParseDeliveryAdoptionFixture.restage(run, manifest, proof("stage"));
            assertThat(staged.state()).isEqualTo("STAGED");
            long attempt = Long.parseLong(staged.attemptId());

            assertThat(run.run(Phase.IMPORT, manifest, proof("import"), attempt).state()).isEqualTo("IMPORTED");
            assertThat(run.run(Phase.IMPORT, manifest, proof("reenter"), attempt).reentry()).isTrue();
            assertThat(jdbc.queryForObject("select count(*) from payment_wechat_merchant_revision", Long.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from payment_wechat_merchant_selection", Long.class)).isZero();
            var drifted = new HashMap<>(effective);
            drifted.put("PAYMENT_WECHAT_API_V3_KEY", "different-fixture-aes-secret!!!!");
            assertThat(command(db, drifted).run(Phase.VERIFY, manifest, proof("secret-drift"), attempt).ready()).isFalse();
            assertThat(run.run(Phase.VERIFY, manifest, proof("verify"), attempt).state()).isEqualTo("VERIFIED");

            var gate = WechatLegacyGateFixture.gate(db);
            var request = new PaymentChannelStartRequest(1L, 1L, 9101L, 9201L, "WP9201",
                    new BigDecimal("88.50"), "CNY", "Original before cutover", Instant.now().plusSeconds(120), "controlled-payer");

            var enteredSupplier = new CountDownLatch(1);
            var releaseSupplier = new CountDownLatch(1);
            peer.beforeResponding = () -> {
                enteredSupplier.countDown();
                await(releaseSupplier);
            };
            var original = workers.submit(() -> peer.openLegacy(gate, API_KEY, () -> { }).start(request));
            try {
                await(enteredSupplier);
                assertThat(run.run(Phase.CUTOVER, manifest, proof("wire-still-open"), attempt).code())
                        .isEqualTo("ADOPTION_ALREADY_RUNNING");
            } finally {
                releaseSupplier.countDown();
            }
            assertThat(original.get(10, TimeUnit.SECONDS).launch()).isNotNull();
            assertThat(peer.outbound()).containsExactly("POST:WP9201");
            var enteredSdk = new CountDownLatch(1);
            var releaseSdk = new CountDownLatch(1);
            var delayed = workers.submit(() -> peer.openLegacy(gate, API_KEY, () -> {
                enteredSdk.countDown();
                await(releaseSdk);
            }).start(request));
            try {
                await(enteredSdk);
                assertThat(run.run(Phase.CUTOVER, manifest, proof("cutover"), attempt).state()).isEqualTo("CUTOVER");
            } finally {
                releaseSdk.countDown();
            }
            assertThatThrownBy(() -> delayed.get(10, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .satisfies(failure -> assertThat(failure.getCause()).isInstanceOfAny(IllegalStateException.class, PaymentException.class));
            assertThat(peer.outbound()).containsExactly("POST:WP9201");
            assertThat(run.run(Phase.CUTOVER, manifest, proof("receipt"), attempt).reentry()).isTrue();
            assertThat(new CredentialAdoptionReadiness(db).status(WechatPaymentCutover.BATCH, WechatPaymentCutover.STAGE, false))
                    .isEqualTo(CredentialAdoptionReadiness.Status.CUTOVER);
            assertThat(jdbc.queryForList("""
                    select outcome from payment_wechat_provider_effect order by attempt_id
                    """, String.class)).containsExactly("UNKNOWN", "CONFIRMED", "CONFIRMED");
            assertThat(jdbc.queryForList("""
                    select source_app_id from payment_wechat_attempt_pin order by attempt_id
                    """, Long.class)).containsExactly(1L, 902L, 902L);
            assertThat(jdbc.queryForList("""
                    select distinct origin from payment_wechat_provider_effect
                    """, String.class)).containsExactly("LEGACY_ADOPTION");
            assertThat(jdbc.queryForObject("""
                    select updated_execution_reference from payment_wechat_merchant_selection
                    """, String.class)).isEqualTo("credential-adoption:wechat-fixture:cutover");
            assertThat(jdbc.queryForList("""
                    select status from payment_attempt where id in (9201,9202,9203) order by id
                    """, String.class)).containsExactly("INITIATING", "AWAITING_PAYMENT", "AWAITING_PAYMENT");
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
        }
    }

    private Map<String, String> effective(ControlledWechatSdkPeer peer) throws Exception {
        var privateFile = Files.writeString(files.resolve("merchant-key.pem"),
                pem("PRIVATE KEY", Base64.getDecoder().decode(peer.merchantKey())));
        var publicFile = Files.writeString(files.resolve("provider-key.pem"),
                pem("PUBLIC KEY", Base64.getDecoder().decode(peer.providerKey())));
        return Map.ofEntries(
                Map.entry("PAYMENT_WECHAT_ENABLED", "true"),
                Map.entry("PAYMENT_WECHAT_MERCHANT_ID", "1234567890"),
                Map.entry("PAYMENT_WECHAT_APP_ID", ControlledWechatSdkPeer.APP),
                Map.entry("PAYMENT_WECHAT_NOTIFY_URL", "https://merchant.example.test/api/v1/payment/notifications/wechat"),
                Map.entry("PAYMENT_WECHAT_MERCHANT_CERTIFICATE_SERIAL_NO", ControlledWechatSdkPeer.MERCHANT_SERIAL),
                Map.entry("PAYMENT_WECHAT_PUBLIC_KEY_ID", ControlledWechatSdkPeer.PROVIDER_SERIAL),
                Map.entry("PAYMENT_WECHAT_MERCHANT_PRIVATE_KEY_PATH", privateFile.toString()),
                Map.entry("PAYMENT_WECHAT_PUBLIC_KEY_PATH", publicFile.toString()),
                Map.entry("PAYMENT_WECHAT_API_V3_KEY", API_KEY),
                Map.entry("SAASFORGE_WECHAT_LEGACY_KEY_ROOT", files.toString()),
                Map.entry("SAASFORGE_WECHAT_LEGACY_EFFECTIVE_REVISION", "fixture-release-7"),
                Map.entry("SAASFORGE_WECHAT_LEGACY_APP_GRANTS", """
                        [{"appId":1,"merchantProfileCode":"legacy-profile"},{"appId":902,"merchantProfileCode":"legacy-profile"}]
                        """),
                Map.entry("SAASFORGE_WECHAT_LEGACY_ATTEMPTS", """
                        [{"tenantId":1,"appId":1,"paymentId":9101,"attemptId":9201,"attemptVersion":0,
                          "merchantProfileCode":"legacy-profile","tradeNo":"WP9201","merchantId":"1234567890","providerAppId":"wx-credential-fixture"},
                         {"tenantId":903,"appId":902,"paymentId":9102,"attemptId":9202,"attemptVersion":0,
                          "merchantProfileCode":"legacy-profile","tradeNo":"WP9202","merchantId":"1234567890","providerAppId":"wx-credential-fixture"},
                         {"tenantId":903,"appId":902,"paymentId":9102,"attemptId":9203,"attemptVersion":0,
                          "merchantProfileCode":"legacy-profile","tradeNo":"WP9203","merchantId":"1234567890","providerAppId":"wx-credential-fixture"}]
                        """));
    }

    private static void oldAttempt(JdbcTemplate jdbc, Long app, Long tenant, Long payment, Long attempt, String status) {
        jdbc.update("""
                insert into payment (id,payment_no,tenant_id,amount,currency,status,expires_at,idempotency_key,version_no,
                    created_at,updated_at,source_app_id)
                values (?,?,?,88.50,'CNY','PENDING',clock_timestamp()+interval '1 day',?,0,clock_timestamp(),clock_timestamp(),?)
                """, payment, "P" + payment, tenant, "legacy-" + payment, app);
        existingPaymentAttempt(jdbc, tenant, payment, attempt, status);
    }

    private static void existingPaymentAttempt(JdbcTemplate jdbc, Long tenant, Long payment, Long attempt, String status) {
        jdbc.update("""
                insert into payment_attempt (id,tenant_id,payment_id,channel,merchant_profile_code,merchant_trade_no,status,
                    version_no,created_at,updated_at) values (?,?,?,'WECHAT_JSAPI','legacy-profile',?,?,0,clock_timestamp(),clock_timestamp())
                """, attempt, tenant, payment, "WP" + attempt, status);
    }

    private static CredentialConsumerAdoptionCommand command(DataSource db, Map<String, String> environment) {
        return new CredentialConsumerAdoptionCommand(db, factory().create(environment::get), Map.of("test", KEY),
                "test", Clock.systemUTC(), MybatisPlusIdGenerator::nextId);
    }

    private static CredentialAdoptionSource.Factory factory() {
        return ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                .filter(candidate -> candidate.batchCode().equals(WechatPaymentCutover.BATCH)).findFirst().orElseThrow();
    }

    private static CredentialConsumerAdoptionCommand.MaintenanceProof proof(String phase) {
        return new CredentialConsumerAdoptionCommand.MaintenanceProof("credential-adoption:wechat-fixture:" + phase,
                Instant.now().plusSeconds(150));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Fixture interrupted", interrupted);
        }
    }

    private static String pem(String kind, byte[] bytes) {
        return "-----BEGIN " + kind + "-----\n" + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(bytes)
                + "\n-----END " + kind + "-----\n";
    }
}
