package io.saasforge.app.credential.payment;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credential.upgrade.WechatPaymentCredentialAdoptionPostgresTest;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.payment.adapter.channel.wechat.ControlledWechatSdkPeer;
import io.saasforge.payment.application.CreatePaymentCommand;
import io.saasforge.payment.application.PaymentApplicationService;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.application.ReconcilePaymentCommand;
import io.saasforge.payment.application.StartPaymentAttemptCommand;
import io.saasforge.payment.application.ClosePaymentCommand;
import io.saasforge.payment.adapter.channel.wechat.WechatJsapiLaunchParams;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialKeyReferencePort;
import org.springframework.dao.DataIntegrityViolationException;
import io.saasforge.payment.domain.PaymentChannel;
import io.saasforge.payment.domain.PaymentStatus;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_CALLBACK_DECRYPT;
import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_CALLBACK_OVERLAP;
import static io.saasforge.app.credential.payment.WechatMerchantTarget.Use.WECHAT_REQUEST_SIGN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedWechatPaymentPostgresTest {
    private static final String MANAGEMENT_PATH = "/api/v1/credential-wechat-merchants";
    private static final JsonMapper JSON = new JsonMapper();
    private static final CredentialScope GLOBAL = CredentialScope.global();
    private static final String PROFILE = "fixture-merchant";
    private static final long APP_A = 1L;
    private static final long TENANT_A = 1L;
    private static final long APP_B = 97020L;
    private static final long TENANT_B = 97021L;

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void realVaultAndOriginalPaymentControlEverySignatureAndCallback(String image) throws Exception {
        try (var db = new PostgreSQLContainer(image); var peer = new ControlledWechatSdkPeer()) {
            db.start();
            var source = new DriverManagerDataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword());
            FileParseDeliveryAdoptionFixture.migrateEmpty(Flyway.configure().dataSource(source).locations("classpath:db/migration").load());
            WechatPaymentCredentialAdoptionPostgresTest.verifyEmpty(source);
            try (var app = new SpringApplicationBuilder(SaaSForgeApplication.class)
                    .initializers(context -> ((GenericApplicationContext) context).registerBean(
                            WechatManagedPaymentChannel.GatewayFactory.class,
                            () -> (target, signing, confirm) -> peer.open(signing, confirm)))
                    .run("--server.port=0", "--spring.datasource.url=" + db.getJdbcUrl(),
                            "--spring.datasource.username=" + db.getUsername(), "--spring.datasource.password=" + db.getPassword(),
                            "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                            "--saasforge.ai.enabled=false", "--saasforge.ocr.enabled=false", "--saasforge.sandbox.enabled=false",
                            "--saasforge.scheduled-task.bootstrap-enabled=false", "--spring.main.keep-alive=false",
                            "--saasforge.payment.wechat.enabled=true", "--saasforge.payment.wechat.credential-mode=VAULT",
                            "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=wechat-vault-fixture",
                            "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Controlled-" + UUID.randomUUID(),
                            "--saasforge.credential.keyring.active-version=test",
                            "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                            "--saasforge.verification.code-secret=synthetic-test-verification-code-secret")) {
                exercise(app, peer);
            }
        }
    }

    private void exercise(ApplicationContext app, ControlledWechatSdkPeer peer) throws Exception {
        var jdbc = app.getBean(JdbcTemplate.class);
        assertThat(app.getBeansOfType(WechatManagedPaymentChannel.class)).hasSize(1);
        assertThat(jdbc.queryForObject("""
                select count(*) from pg_constraint where contype='f' and connamespace='public'::regnamespace
                """, Long.class)).isZero();
        var service = app.getBean(PaymentApplicationService.class);
        var manager = manager(app);
        int port = ((WebServerApplicationContext) app).getWebServer().getPort();
        String token = app.getBean(AuthTokenService.class).issueToken(manager).accessToken();
        assertThat(adminRequest(port, null, "GET", "", null).statusCode()).isEqualTo(401);
        var vault = app.getBean(CredentialManagementService.class);
        var management = app.getBean(WechatMerchantManagement.class);
        seedScope(jdbc);
        var target = management.register(manager, ControlledWechatSdkPeer.MERCHANT, ControlledWechatSdkPeer.APP,
                ControlledWechatSdkPeer.HOST, URI.create("https://merchant.example.test/api/v1/payment/notifications/wechat"),
                ControlledWechatSdkPeer.MERCHANT_SERIAL, ControlledWechatSdkPeer.PROVIDER_SERIAL,
                peer.providerKey(), null);
        management.grant(manager, target.id(), APP_A, PROFILE);

        var rsa = vault.create(manager, new CreateCredentialCommand(GLOBAL, "fixture-wechat-rsa", "Controlled RSA",
                new CredentialMaterial.SigningKey(CredentialMaterial.SigningAlgorithm.RSA_PKCS8, peer.merchantKey()), null));
        byte[] currentAes = new byte[32];
        byte[] oldAes = new byte[32];
        new java.security.SecureRandom().nextBytes(currentAes);
        new java.security.SecureRandom().nextBytes(oldAes);
        var current = vault.create(manager, new CreateCredentialCommand(GLOBAL, "fixture-wechat-aes", "Controlled AES",
                aes(currentAes), null));
        var old = vault.create(manager, new CreateCredentialCommand(GLOBAL, "fixture-wechat-aes-overlap", "Controlled overlap",
                aes(oldAes), null));
        var signing = management.bind(manager, target.id(), WECHAT_REQUEST_SIGN, rsa.id());
        var decrypt = management.bind(manager, target.id(), WECHAT_CALLBACK_DECRYPT, old.id());
        assertThat(management.select(manager, target.id(), null, 0, null).revisionId()).isEqualTo(target.id());

        Long denied = payment(service, APP_B, TENANT_B);
        assertThatThrownBy(() -> service.start(start(APP_B, TENANT_B, denied))).isInstanceOf(PaymentException.class);
        assertThat(peer.outbound()).isEmpty();
        var catalog = successful(adminRequest(port, token, "GET", "", null));
        assertThat(catalog.path("selection").path("revisionId").textValue()).isEqualTo(target.id().toString());
        assertThat(catalog.path("selection").path("version").textValue()).isEqualTo("0");
        assertThat(catalog.path("revisions").get(0).path("id").textValue()).isEqualTo(target.id().toString());
        assertThat(catalog.toString()).doesNotContain(peer.merchantKey(), Base64.getEncoder().encodeToString(oldAes));
        successful(adminRequest(port, token, "POST", "/" + target.id() + "/app-grants",
                Map.of("appId", Long.toString(APP_B), "merchantProfileCode", PROFILE)));

        Long paid = payment(service, APP_A, TENANT_A);
        Long attempt = service.start(start(APP_A, TENANT_A, paid)).attemptId();
        String trade = "WP" + attempt;
        assertThat(peer.outbound()).containsExactly("POST:" + trade);
        assertThat(effect(jdbc, paid)).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("""
                select count(*) from credential_use_log where binding_id=? and execution_scope='APP'
                  and execution_tenant_id=? and source_app_id=? and actor_type='SYSTEM' and actor_id is null
                  and admission_phase='DISPATCH_ADMITTED'
                """, Long.class, signing.id(), TENANT_A, APP_A)).isEqualTo(1);

        var replacement = management.register(manager, ControlledWechatSdkPeer.MERCHANT, ControlledWechatSdkPeer.APP,
                ControlledWechatSdkPeer.HOST, target.notifyUrl(), ControlledWechatSdkPeer.MERCHANT_SERIAL,
                ControlledWechatSdkPeer.PROVIDER_SERIAL, peer.providerKey(), Instant.now().plusSeconds(300));
        management.grant(manager, replacement.id(), APP_A, PROFILE);
        management.grant(manager, replacement.id(), APP_B, PROFILE);
        var replacementSigning = management.bind(manager, replacement.id(), WECHAT_REQUEST_SIGN, rsa.id());
        var replacementDecrypt = successful(adminRequest(port, token, "PUT",
                "/" + replacement.id() + "/bindings/" + WECHAT_CALLBACK_DECRYPT,
                Map.of("credentialId", current.id().toString())));
        assertThat(replacementDecrypt.path("credentialId").textValue()).isEqualTo(current.id().toString());
        Long replacementDecryptId = Long.valueOf(replacementDecrypt.path("id").textValue());
        var overlap = management.bind(manager, replacement.id(), WECHAT_CALLBACK_OVERLAP, old.id());
        var selection = successful(adminRequest(port, token, "PUT", "/selection", Map.of(
                "revisionId", replacement.id().toString(),
                "expectedCurrentRevisionId", target.id().toString(),
                "selectionVersion", "0",
                "previousCallbackUntil", Instant.now().plusSeconds(240).toString())));
        assertThat(selection.path("revisionId").textValue()).isEqualTo(replacement.id().toString());
        assertThat(selection.path("version").textValue()).isEqualTo("1");
        assertThatThrownBy(() -> management.select(manager, target.id(), target.id(), 0, null))
                .hasMessage("WECHAT_MERCHANT_SELECTION_CONFLICT");
        assertThat(jdbc.queryForList("""
                select actor_id from payment_wechat_merchant_selection_event order by occurred_at,id
                """, Long.class)).containsExactly(manager.actor().actorId(), manager.actor().actorId());

        var original = peer.notification(currentAes, trade, "fixture-event-original", ControlledWechatSdkPeer.APP, 8850);
        assertThat(callback(port, new PaymentNotificationRequest(original.headers(), original.rawBody().replace("original", "changed"))))
                .isEqualTo(400);
        assertThat(uses(jdbc, decrypt.id())).isZero();
        assertThat(uses(jdbc, replacementDecryptId)).isZero();
        assertThat(callback(port, peer.notification(currentAes, trade, "fixture-wrong-app", "wrong-app", 8850))).isEqualTo(400);
        assertThat(callback(port, peer.notification(currentAes, trade, "fixture-wrong-amount", ControlledWechatSdkPeer.APP, 8750)))
                .isEqualTo(400);
        assertThat(jdbc.queryForObject("select status from payment where id=?", String.class, paid)).isEqualTo("PENDING");
        assertThat(callback(port, original)).isEqualTo(200);
        assertThat(callback(port, original)).isEqualTo(200);
        assertThat(jdbc.queryForObject("select status from payment where id=?", String.class, paid)).isEqualTo("SUCCEEDED");
        assertThat(jdbc.queryForObject("select count(*) from payment_callback_record where payment_id=?", Long.class, paid)).isEqualTo(1);
        assertThat(uses(jdbc, replacementDecryptId)).isPositive();

        Long second = payment(service, APP_B, TENANT_B);
        var secondAttempt = service.start(start(APP_B, TENANT_B, second)).attemptId();
        String secondTrade = "WP" + secondAttempt;
        assertThatThrownBy(() -> service.reconcile(new ReconcilePaymentCommand(TENANT_B, APP_A, second, secondAttempt)))
                .isInstanceOfSatisfying(PaymentException.class, error -> assertThat(error.errorCode()).isEqualTo("PAYMENT_NOT_FOUND"));
        assertThat(callback(port, peer.notification(oldAes, secondTrade, "fixture-overlap", ControlledWechatSdkPeer.APP, 8850)))
                .isEqualTo(200);
        assertThat(uses(jdbc, overlap.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select status from payment where id=?", String.class, second)).isEqualTo("SUCCEEDED");

        Long lost = payment(service, APP_B, TENANT_B);
        peer.losePrepay = true;
        assertThatThrownBy(() -> service.start(start(APP_B, TENANT_B, lost)))
                .isInstanceOfSatisfying(PaymentException.class, error ->
                        assertThat(error.errorCode()).isEqualTo(PaymentException.PROVIDER_RESULT_UNKNOWN));
        Long lostAttempt = jdbc.queryForObject("select attempt_id from payment_wechat_attempt_pin where payment_id=?", Long.class, lost);
        String lostTrade = "WP" + lostAttempt;
        assertThat(effect(jdbc, lost)).isEqualTo("UNKNOWN");
        assertThat(jdbc.queryForObject("select status from payment_attempt where id=?", String.class, lostAttempt)).isEqualTo("INITIATING");
        assertThatThrownBy(() -> service.start(start(APP_B, TENANT_B, lost))).isInstanceOf(PaymentException.class);
        assertThat(peer.outbound()).containsExactly("POST:" + trade, "POST:" + secondTrade, "POST:" + lostTrade);
        assertThat(service.reconcile(new ReconcilePaymentCommand(TENANT_B, APP_B, lost, lostAttempt)).status())
                .isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(effect(jdbc, lost)).isEqualTo("CONFIRMED");
        assertThat(peer.outbound()).containsExactly("POST:" + trade, "POST:" + secondTrade, "POST:" + lostTrade, "GET:" + lostTrade);

        peer.losePrepay = false;
        Long interrupted = payment(service, APP_B, TENANT_B);
        jdbc.execute("alter table payment_attempt add constraint fixture_block_start_writeback"
                + " check (status <> 'AWAITING_PAYMENT') not valid");
        try {
            assertThatThrownBy(() -> service.start(start(APP_B, TENANT_B, interrupted)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("alter table payment_attempt drop constraint fixture_block_start_writeback");
        }
        Long interruptedAttempt = jdbc.queryForObject("select attempt_id from payment_wechat_attempt_pin where payment_id=?",
                Long.class, interrupted);
        assertThat(effect(jdbc, interrupted)).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("select status from payment_attempt where id=?", String.class, interruptedAttempt))
                .isEqualTo("INITIATING");
        var recovered = service.start(start(APP_B, TENANT_B, interrupted));
        assertThat(recovered.attemptId()).isEqualTo(interruptedAttempt);
        assertThat(recovered.launch()).isInstanceOfSatisfying(
                WechatJsapiLaunchParams.class,
                launch -> assertThat(launch.packageValue()).isEqualTo("prepay_id=synthetic-WP" + interruptedAttempt));
        assertThat(jdbc.queryForObject("select count(*) from payment_attempt where payment_id=?", Long.class, interrupted))
                .isEqualTo(1);
        assertThat(peer.outbound()).hasSize(5);

        assertThat(service.start(start(APP_B, TENANT_B, interrupted))).isEqualTo(recovered);
        var recoveryKey = jdbc.queryForObject("select launch_key_version from payment_wechat_provider_effect where payment_id=?",
                String.class, interrupted);
        assertThat(jdbc.queryForObject("select launch_ciphertext from payment_wechat_provider_effect where payment_id=?",
                String.class, interrupted)).isNotBlank().doesNotContain("synthetic-WP" + interruptedAttempt);
        assertThat(app.getBean("wechatLaunchKeyUsage", CredentialKeyReferencePort.class).countForKey(recoveryKey)).isEqualTo(4);
        assertThat(app.getBean(CredentialEnvelopeMaintenanceService.class).platformKeyAssessment(recoveryKey).envelopes())
                .isGreaterThan(3);
        assertThatThrownBy(() -> service.start(new StartPaymentAttemptCommand(APP_B, TENANT_B, interrupted,
                PaymentChannel.WECHAT_JSAPI, PROFILE, "Different intent", "different-payer")))
                .isInstanceOfSatisfying(PaymentException.class, error ->
                        assertThat(error.errorCode()).isEqualTo(PaymentException.PROVIDER_RESULT_UNKNOWN));

        assertThat(callback(port, peer.notification(currentAes, "WP" + interruptedAttempt, "fixture-recovered-launch",
                ControlledWechatSdkPeer.APP, 8850))).isEqualTo(200);
        assertThat(jdbc.queryForObject("select status from payment where id=?", String.class, interrupted))
                .isEqualTo("SUCCEEDED");

        Long closing = payment(service, APP_B, TENANT_B);
        Long closingAttempt = service.start(start(APP_B, TENANT_B, closing)).attemptId();
        String closingTrade = "WP" + closingAttempt;
        peer.loseClose = true;
        peer.queryState = "NOTPAY";
        assertThatThrownBy(() -> service.close(new ClosePaymentCommand(APP_B, TENANT_B, closing)))
                .isInstanceOfSatisfying(PaymentException.class, error ->
                        assertThat(error.errorCode()).isEqualTo(PaymentException.PROVIDER_RESULT_UNKNOWN));
        assertThat(jdbc.queryForObject("""
                select outcome from payment_wechat_provider_effect where payment_id=? and operation='CLOSE'
                """, String.class, closing)).isEqualTo("UNKNOWN");
        var revokedCandidate = management.register(manager, target.merchantId(), target.providerAppId(), target.host(),
                target.notifyUrl(), target.merchantSerial(), target.providerSerial(), peer.providerKey(), null);
        assertThat(revokedCandidate.id()).isNotEqualTo(target.id());
        assertThat(revokedCandidate.configurationDigest()).isEqualTo(target.configurationDigest());
        management.grant(manager, revokedCandidate.id(), APP_A, PROFILE);
        management.bind(manager, revokedCandidate.id(), WECHAT_REQUEST_SIGN, rsa.id());
        management.bind(manager, revokedCandidate.id(), WECHAT_CALLBACK_DECRYPT, current.id());
        vault.changeStatus(manager, GLOBAL, current.id(), current.versionNo(), CredentialStatus.REVOKED);
        assertThatThrownBy(() -> management.select(manager, revokedCandidate.id(), replacement.id(), 1, null))
                .hasMessage("WECHAT_PAYMENT_CREDENTIAL_DENIED");

        var emergency = management.register(manager, target.merchantId(), target.providerAppId(), target.host(),
                target.notifyUrl(), target.merchantSerial(), target.providerSerial(), peer.providerKey(), null);
        assertThat(emergency.id()).isNotIn(target.id(), revokedCandidate.id());
        assertThat(emergency.configurationDigest()).isEqualTo(revokedCandidate.configurationDigest());
        var emergencyKey = vault.create(manager, new CreateCredentialCommand(GLOBAL, "fixture-wechat-aes-emergency",
                "Emergency AES", aes(oldAes), null));
        management.grant(manager, emergency.id(), APP_A, PROFILE);
        var emergencySigning = management.bind(manager, emergency.id(), WECHAT_REQUEST_SIGN, rsa.id());
        management.bind(manager, emergency.id(), WECHAT_CALLBACK_DECRYPT, emergencyKey.id());
        var finalSelection = management.select(manager, emergency.id(), replacement.id(), 1, null);
        assertThat(finalSelection.revisionId()).isEqualTo(emergency.id());
        assertThat(jdbc.queryForObject("select previous_revision_id from payment_wechat_merchant_selection", Long.class)).isNull();

        var bindingService = app.getBean(CredentialBindingService.class);
        assertThatThrownBy(() -> bindingService.unbindScoped(manager, GLOBAL, replacementSigning.id(),
                replacementSigning.versionNo())).hasMessage("WECHAT_PAYMENT_CREDENTIAL_DENIED");
        peer.queryState = "CLOSED";
        assertThat(service.close(new ClosePaymentCommand(APP_B, TENANT_B, closing)).status()).isEqualTo(PaymentStatus.CLOSED);
        assertThat(jdbc.queryForObject("select status from payment_attempt where id=?", String.class, closingAttempt))
                .isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("""
                select outcome from payment_wechat_provider_effect where payment_id=? and attempt_id=? and operation='CLOSE'
                """, String.class, closing, closingAttempt)).isEqualTo("CONFIRMED");
        assertThat(peer.outbound().subList(5, peer.outbound().size())).containsExactly(
                "POST:" + closingTrade, "POST:" + closingTrade, "GET:" + closingTrade, "GET:" + closingTrade);
        assertThat(bindingService.unbindScoped(manager, GLOBAL, replacementSigning.id(), replacementSigning.versionNo()).status())
                .isEqualTo(CredentialBinding.Status.UNBOUND);

        var stale = management.register(manager, target.merchantId(), target.providerAppId(), target.host(),
                target.notifyUrl(), target.merchantSerial(), target.providerSerial(), peer.providerKey(), null);
        var rotatedKey = vault.create(manager, new CreateCredentialCommand(GLOBAL, "fixture-wechat-aes-stale",
                "Stale AES", aes(oldAes), null));
        management.grant(manager, stale.id(), APP_A, PROFILE);
        management.bind(manager, stale.id(), WECHAT_REQUEST_SIGN, rsa.id());
        vault.rotate(manager, new RotateCredentialCommand(GLOBAL, rotatedKey.id(), rotatedKey.versionNo(), aes(currentAes), null));
        var staleBinding = management.bind(manager, stale.id(), WECHAT_CALLBACK_DECRYPT, rotatedKey.id());
        jdbc.update("update credential_binding set fixed_material_version=1 where id=?", staleBinding.id());
        assertThatThrownBy(() -> management.select(manager, stale.id(), emergency.id(), 2, null))
                .hasMessage("WECHAT_PAYMENT_CREDENTIAL_DENIED");

        var expiring = management.register(manager, target.merchantId(), target.providerAppId(), target.host(),
                target.notifyUrl(), target.merchantSerial(), target.providerSerial(), peer.providerKey(), null);
        var expiredKey = vault.create(manager, new CreateCredentialCommand(GLOBAL, "fixture-wechat-aes-expired",
                "Expired AES", aes(oldAes), null));
        management.grant(manager, expiring.id(), APP_A, PROFILE);
        management.bind(manager, expiring.id(), WECHAT_REQUEST_SIGN, rsa.id());
        management.bind(manager, expiring.id(), WECHAT_CALLBACK_DECRYPT, expiredKey.id());
        jdbc.update("update credential set expires_at=clock_timestamp()-interval '1 second' where id=?", expiredKey.id());
        assertThatThrownBy(() -> management.select(manager, expiring.id(), emergency.id(), 2, null))
                .hasMessage("WECHAT_PAYMENT_CREDENTIAL_DENIED");

        org.junit.jupiter.api.Assertions.assertAll(
                () -> preAdmissionRecovery(service, jdbc, peer, port, oldAes),
                () -> terminalEvidence(service, jdbc, peer, port, oldAes)
        );

        var next = management.register(manager, emergency.merchantId(), emergency.providerAppId(), emergency.host(),
                emergency.notifyUrl(), emergency.merchantSerial(), emergency.providerSerial(), peer.providerKey(), null);
        management.grant(manager, next.id(), APP_A, PROFILE);
        management.bind(manager, next.id(), WECHAT_REQUEST_SIGN, rsa.id());
        management.bind(manager, next.id(), WECHAT_CALLBACK_DECRYPT, emergencyKey.id());
        management.select(manager, next.id(), emergency.id(), 2, null);
        assertThat(bindingService.unbindScoped(manager, GLOBAL, emergencySigning.id(), emergencySigning.versionNo()).status())
                .isEqualTo(CredentialBinding.Status.UNBOUND);

        int beforeRevocation = peer.outbound().size();
        vault.changeStatus(manager, GLOBAL, rsa.id(), rsa.versionNo(), CredentialStatus.REVOKED);
        Long revoked = payment(service, APP_A, TENANT_A);
        assertThatThrownBy(() -> service.start(start(APP_A, TENANT_A, revoked))).isInstanceOf(PaymentException.class);
        assertThat(peer.outbound()).hasSize(beforeRevocation);
        Arrays.fill(currentAes, (byte) 0);
        Arrays.fill(oldAes, (byte) 0);
    }

    private static void preAdmissionRecovery(PaymentApplicationService service, JdbcTemplate jdbc, ControlledWechatSdkPeer peer,
            int port, byte[] callbackKey) throws Exception {
        Long payment = payment(service, APP_A, TENANT_A);
        int wireCount = peer.outbound().size();
        peer.beforeManagedOpen = () -> { throw new AssertionError("original process stopped before SDK admission"); };
        try {
            assertThatThrownBy(() -> service.start(start(APP_A, TENANT_A, payment)))
                    .isInstanceOf(AssertionError.class).hasMessage("original process stopped before SDK admission");
        } finally {
            peer.beforeManagedOpen = () -> { };
        }
        Long attempt = jdbc.queryForObject("select id from payment_attempt where payment_id=? and status='INITIATING'",
                Long.class, payment);
        assertThat(jdbc.queryForObject("select count(*) from payment_wechat_provider_effect where payment_id=?",
                Long.class, payment)).isZero();
        assertThat(peer.outbound()).hasSize(wireCount);
        var intent = jdbc.queryForObject("select managed_prepay_intent_ciphertext from payment_attempt where id=?",
                String.class, attempt);
        assertThat(intent).isNotBlank().doesNotContain("different payer", "WP" + attempt);
        assertThatThrownBy(() -> service.start(start(APP_B, TENANT_A, payment)))
                .isInstanceOfSatisfying(PaymentException.class, error -> assertThat(error.errorCode()).isEqualTo("PAYMENT_NOT_FOUND"));
        assertThatThrownBy(() -> service.start(new StartPaymentAttemptCommand(APP_A, TENANT_A, payment,
                PaymentChannel.WECHAT_JSAPI, PROFILE, "different intent", "different payer"))).isInstanceOf(PaymentException.class);
        assertThat(peer.outbound()).hasSize(wireCount);

        var contenders = new CountDownLatch(2);
        var admit = new CountDownLatch(1);
        peer.beforeManagedOpen = () -> {
            contenders.countDown();
            await(admit);
        };
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(() -> service.start(start(APP_A, TENANT_A, payment)));
            var second = workers.submit(() -> service.start(start(APP_A, TENANT_A, payment)));
            try {
                await(contenders);
            } finally {
                admit.countDown();
            }
            int successes = 0;
            for (var contender : java.util.List.of(first, second)) {
                try {
                    assertThat(contender.get(10, TimeUnit.SECONDS).attemptId()).isEqualTo(attempt);
                    successes++;
                } catch (ExecutionException failure) {
                    assertThat(failure.getCause()).isInstanceOfSatisfying(PaymentException.class,
                            error -> assertThat(error.errorCode()).isEqualTo(PaymentException.PROVIDER_RESULT_UNKNOWN));
                }
            }
            assertThat(successes).isPositive();
        } finally {
            peer.beforeManagedOpen = () -> { };
        }
        assertThat(jdbc.queryForObject("select count(*) from payment_attempt where payment_id=?", Long.class, payment)).isEqualTo(1);
        assertThat(effect(jdbc, payment)).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("select managed_prepay_intent_ciphertext from payment_attempt where id=?",
                String.class, attempt)).isEqualTo(intent);
        assertThat(peer.outbound().subList(wireCount, peer.outbound().size())).containsExactly("POST:WP" + attempt);
        assertThat(callback(port, peer.notification(callbackKey, "WP" + attempt, "fixture-reservation-recovery-" + attempt,
                ControlledWechatSdkPeer.APP, 8850))).isEqualTo(200);
    }

    private static void terminalEvidence(PaymentApplicationService service, JdbcTemplate jdbc, ControlledWechatSdkPeer peer,
            int port, byte[] callbackKey) throws Exception {
        org.junit.jupiter.api.Assertions.assertAll(
                () -> closedTradeSettlesPrepay(service, jdbc, peer, false),
                () -> closedTradeSettlesPrepay(service, jdbc, peer, true),
                () -> paidTradeSettlesClose(service, jdbc, peer, port, callbackKey, false),
                () -> paidTradeSettlesClose(service, jdbc, peer, port, callbackKey, true)
        );
    }

    private static void closedTradeSettlesPrepay(PaymentApplicationService service, JdbcTemplate jdbc,
            ControlledWechatSdkPeer peer, boolean loseClose) {
        int wireCount = peer.outbound().size();
        Long payment = payment(service, APP_A, TENANT_A);
        peer.losePrepay = true;
        try {
            assertThatThrownBy(() -> service.start(start(APP_A, TENANT_A, payment))).isInstanceOf(PaymentException.class);
        } finally {
            peer.losePrepay = false;
        }
        assertThat(effect(jdbc, payment)).isEqualTo("UNKNOWN");
        Long attempt = jdbc.queryForObject("select id from payment_attempt where payment_id=?", Long.class, payment);
        peer.loseClose = loseClose;
        peer.queryState = "CLOSED";
        assertThat(service.close(new ClosePaymentCommand(APP_A, TENANT_A, payment)).status()).isEqualTo(PaymentStatus.CLOSED);
        assertThat(effect(jdbc, payment)).isEqualTo("CONFIRMED");
        assertThat(closeEffect(jdbc, payment)).isEqualTo("CONFIRMED");
        assertThat(peer.outbound().subList(wireCount, peer.outbound().size())).containsExactlyElementsOf(
                loseClose ? java.util.List.of("POST:WP" + attempt, "POST:WP" + attempt, "GET:WP" + attempt)
                        : java.util.List.of("POST:WP" + attempt, "POST:WP" + attempt));
    }

    private static void paidTradeSettlesClose(PaymentApplicationService service, JdbcTemplate jdbc,
            ControlledWechatSdkPeer peer, int port, byte[] callbackKey, boolean callback) throws Exception {
        int wireCount = peer.outbound().size();
        Long payment = payment(service, APP_A, TENANT_A);
        Long attempt = service.start(start(APP_A, TENANT_A, payment)).attemptId();
        peer.loseClose = true;
        peer.queryState = "NOTPAY";
        assertThatThrownBy(() -> service.close(new ClosePaymentCommand(APP_A, TENANT_A, payment)))
                .isInstanceOf(PaymentException.class);
        assertThat(closeEffect(jdbc, payment)).isEqualTo("UNKNOWN");
        if (callback) {
            assertThat(callback(port, peer.notification(callbackKey, "WP" + attempt, "fixture-paid-" + attempt,
                    ControlledWechatSdkPeer.APP, 8850))).isEqualTo(200);
        } else {
            peer.queryState = "SUCCESS";
            service.reconcile(new ReconcilePaymentCommand(TENANT_A, APP_A, payment, attempt));
        }
        assertThat(jdbc.queryForObject("select status from payment where id=?", String.class, payment)).isEqualTo("SUCCEEDED");
        assertThat(closeEffect(jdbc, payment)).isEqualTo("NOT_CLOSABLE");
        assertThat(peer.outbound().subList(wireCount, peer.outbound().size())).containsExactlyElementsOf(
                callback ? java.util.List.of("POST:WP" + attempt, "POST:WP" + attempt, "GET:WP" + attempt)
                        : java.util.List.of("POST:WP" + attempt, "POST:WP" + attempt, "GET:WP" + attempt, "GET:WP" + attempt));
    }

    private static String closeEffect(JdbcTemplate jdbc, Long payment) {
        return jdbc.queryForObject("select outcome from payment_wechat_provider_effect where payment_id=? and operation='CLOSE'",
                String.class, payment);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Fixture interrupted", interrupted);
        }
    }

    private static HttpResponse<String> adminRequest(int port, String token, String method, String path, Object body)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + MANAGEMENT_PATH + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode successful(HttpResponse<String> response) {
        var result = JSON.readTree(response.body());
        assertThat(response.statusCode()).as(result.path("code").asText()).isEqualTo(200);
        return result.path("data");
    }

    private static void seedScope(JdbcTemplate jdbc) throws java.sql.SQLException {
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), APP_B, TENANT_B);
        jdbc.update("""
                insert into sys_tenant_app (id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values (97023,?,?,'ACTIVE',clock_timestamp(),clock_timestamp(),clock_timestamp())
                on conflict (tenant_id,app_id) do nothing
                """, TENANT_B, APP_B);
    }

    private static SecurityContext manager(ApplicationContext app) {
        Long admin = app.getBean(JdbcTemplate.class).queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = app.getBean(IamAuthenticationService.class).createSecurityContext(admin, TENANT_A,
                app.getBean(AppContextResolver.class).requireAppContext(APP_A));
        var session = app.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(context,
                RefreshClientType.ADMIN_WEB, "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private static CredentialMaterial.Aes256GcmKey aes(byte[] key) {
        return new CredentialMaterial.Aes256GcmKey(Base64.getEncoder().encodeToString(key));
    }

    private static Long payment(PaymentApplicationService service, long appId, long tenantId) {
        String key = UUID.randomUUID().toString();
        return service.create(new CreatePaymentCommand(appId, tenantId, "CONTROLLED_VALIDATION", key,
                new BigDecimal("88.50"), "CNY", Instant.now().plus(Duration.ofMinutes(5)), key)).paymentId();
    }

    private static StartPaymentAttemptCommand start(long appId, long tenantId, Long payment) {
        return new StartPaymentAttemptCommand(appId, tenantId, payment, PaymentChannel.WECHAT_JSAPI, PROFILE,
                "Controlled order", "synthetic-openid");
    }

    private static String effect(JdbcTemplate jdbc, Long payment) {
        return jdbc.queryForObject("select outcome from payment_wechat_provider_effect where payment_id=? and operation='PREPAY'",
                String.class, payment);
    }

    private static Long uses(JdbcTemplate jdbc, Long binding) {
        return jdbc.queryForObject("""
                select count(*) from credential_use_log where binding_id=? and execution_scope='PLATFORM' and actor_type='SYSTEM'
                    and actor_id is null and admission_phase='DISPATCH_ADMITTED'
                """, Long.class, binding);
    }

    private static int callback(int port, PaymentNotificationRequest notification) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/payment/notifications/wechat"))
                .timeout(Duration.ofSeconds(10));
        notification.headers().forEach(request::header);
        return HttpClient.newHttpClient().send(request.POST(HttpRequest.BodyPublishers.ofString(notification.rawBody())).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
