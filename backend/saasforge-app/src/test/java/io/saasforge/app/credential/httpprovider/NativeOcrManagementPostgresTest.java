package io.saasforge.app.credential.httpprovider;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.app.credential.upgrade.NativeOcrProviderAdoptionFixture;
import io.saasforge.credential.core.model.CredentialMaterial.CloudAccessKey;
import io.saasforge.credential.core.model.CredentialMaterial.CloudVendor;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.ocr.application.OcrApplicationService;
import io.saasforge.ocr.application.OcrUrlInput;
import io.saasforge.ocr.application.SubmitOcrRecognitionCommand;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.testsupport.PlatformSchemaFixture;
import okhttp3.OkHttpClient;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NativeOcrManagementPostgresTest {
    private static final String MANAGEMENT_PATH = "/api/v1/platform-ocr-native-providers";
    private static final JsonMapper JSON = new JsonMapper();
    private static final long APP_A = 1L;
    private static final long TENANT_A = 1L;

    private static final long APP_B = 94601L;
    private static final long TENANT_B = 94602L;

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void administratorActivatesFourVendorsAndOnlyGrantedAppCanDispatch(String image) throws Exception {
        try (var db = new PostgreSQLContainer(image); var peer = new NativeOcrManagementTlsPeer()) {
            db.start();
            var source = new DriverManagerDataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword());
            NativeOcrProviderAdoptionFixture.migrateForOperator(Flyway.configure().dataSource(source).locations("classpath:db/migration").load());
            PlatformSchemaFixture.seedScope(source, APP_B, TENANT_B);
            String providerId;
            try (var app = start(db, peer, null)) {
                var jdbc = app.getBean(JdbcTemplate.class);
                jdbc.update("""
                        insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                        values (94604,?,?,'ACTIVE',clock_timestamp(),clock_timestamp(),clock_timestamp()),
                            (94605,?,?,'ACTIVE',clock_timestamp(),clock_timestamp(),clock_timestamp())
                        on conflict (tenant_id,app_id) do nothing
                        """, TENANT_A, APP_A, TENANT_B, APP_B);
                var admin = manager(app);
                int port = ((WebServerApplicationContext) app).getWebServer().getPort();
                String token = app.getBean(AuthTokenService.class).issueToken(admin).accessToken();
                var catalog = successful(adminRequest(port, token, "GET", "", null));
                assertThat(catalog.path("selectionRequiresRestart").booleanValue()).isTrue();
                assertThat(catalog.path("providers").isEmpty()).isTrue();
                assertThat(adminRequest(port, null, "GET", "", null).statusCode()).isEqualTo(401);
                String viewer = app.getBean(AuthTokenService.class).issueToken(viewer(app, jdbc)).accessToken();
                assertThat(adminRequest(port, viewer, "GET", "", null).statusCode()).isEqualTo(403);
                assertThat(adminRequest(port, token, "POST", "", Map.of("vendor", "TENCENT", "origin", "https://127.0.0.1",
                        "region", "ap-hongkong")).statusCode()).isEqualTo(400);
                assertThat(adminRequest(port, token, "POST", "", Map.of("vendor", "TENCENT", "origin",
                        "https://ocr.tencentcloudapi.com/leak?key=synthetic", "region", "ap-hongkong")).statusCode()).isEqualTo(400);
                var vault = app.getBean(CredentialManagementService.class);
                var global = CredentialScope.global();
                var wrong = vault.create(admin, new CreateCredentialCommand(global, "fixture-wrong-ocr", "Wrong vendor",
                        new CloudAccessKey(CloudVendor.ALIYUN, "fixture-wrong-access", "fixture-wrong-secret", null, null), null));
                String tencent = null;
                for (var vendor : CloudVendor.values()) {
                    String vendorCode = vendor.name();
                    var data = switch (vendor) {
                        case ALIYUN -> Map.of("vendor", vendorCode, "origin", "https://ocr-api.cn-hangzhou.aliyuncs.com", "region", "cn-hangzhou");
                        case TENCENT -> Map.of("vendor", vendorCode, "origin", "https://" + NativeOcrManagementTlsPeer.HOST, "region", "ap-hongkong");
                        case VOLCENGINE -> Map.of("vendor", vendorCode, "origin", "https://visual.volcengineapi.com", "region", "cn-north-1");
                        case HUAWEI -> Map.of("vendor", vendorCode, "origin", "https://ocr.cn-north-4.myhuaweicloud.com", "region", "cn-north-4",
                                "projectId", "project-1", "textOperation", "BANK_RECEIPT", "singleOrientationMode", true, "eraseSeal", false);
                    };
                    var created = successful(adminRequest(port, token, "POST", "", data));
                    String id = created.path("providerId").asText();
                    String path = "/" + id + "/1";
                    assertThat(created.path("state").asText()).isEqualTo("STAGED");
                    assertThat(created.path("source").asText()).isEqualTo("OPERATOR");
                    assertThat(created.path("appIds").isEmpty()).isTrue();
                    if (vendor == CloudVendor.HUAWEI) {
                        assertThat(created.path("textOperation").asText()).isEqualTo("BANK_RECEIPT");
                        assertThat(created.path("singleOrientationMode").booleanValue()).isTrue();
                        assertThat(created.path("eraseSeal").booleanValue()).isFalse();
                    }
                    var root = vault.create(admin, new CreateCredentialCommand(global, "fixture-ocr-" + vendorCode.toLowerCase(),
                            "Controlled OCR " + vendorCode,
                            new CloudAccessKey(vendor, NativeOcrManagementTlsPeer.KEY, NativeOcrManagementTlsPeer.SECRET,
                                    NativeOcrManagementTlsPeer.TOKEN, Instant.now().plusSeconds(600)), null));
                    if (vendor == CloudVendor.TENCENT) {
                        tencent = id;
                        assertThat(adminRequest(port, token, "PUT", path + "/binding", Map.of("credentialId", wrong.id().toString(),
                                "materialVersion", "1", "expectedVersion", "0")).statusCode()).isEqualTo(400);
                        assertThat(adminRequest(port, token, "PUT", path + "/binding", Map.of("credentialId", root.id().toString(),
                                "materialVersion", "2", "expectedVersion", "0")).statusCode()).isEqualTo(409);
                    }
                    var bound = successful(adminRequest(port, token, "PUT", path + "/binding", Map.of("credentialId", root.id().toString(),
                            "materialVersion", "1", "expectedVersion", "0")));
                    assertThat(bound.path("binding").path("credentialId").asText()).isEqualTo(root.id().toString());
                    assertThat(adminRequest(port, token, "POST", path + "/activate", Map.of("expectedVersion", "1")).statusCode()).isEqualTo(409);
                    successful(adminRequest(port, token, "POST", path + "/app-grants", Map.of("appId", "1", "expectedVersion", "1")));
                    assertThat(adminRequest(port, token, "POST", path + "/activate", Map.of("expectedVersion", "1")).statusCode()).isEqualTo(409);
                    var active = successful(adminRequest(port, token, "POST", path + "/activate", Map.of("expectedVersion", "2")));
                    assertThat(active.path("state").asText()).isEqualTo("ACTIVE");
                    assertThat(active.path("appIds").get(0).asText()).isEqualTo("1");
                    assertThat(active.toString()).doesNotContain(NativeOcrManagementTlsPeer.KEY, NativeOcrManagementTlsPeer.SECRET,
                            NativeOcrManagementTlsPeer.TOKEN);
                }
                assertThat(jdbc.queryForObject("select count(*) from ocr_native_provider_management_action where actor_id=?", Long.class,
                        admin.actor().actorId())).isEqualTo(16);
                assertThat(tencent).isNotBlank();
                providerId = tencent;
            }
            try (var app = start(db, peer, providerId)) {
                var jdbc = app.getBean(JdbcTemplate.class);
                var admin = manager(app);
                int port = ((WebServerApplicationContext) app).getWebServer().getPort();
                String token = app.getBean(AuthTokenService.class).issueToken(admin).accessToken();
                var ocr = app.getBean(OcrApplicationService.class);
                var accepted = ocr.submit(recognize(admin));
                await(() -> "RETURNED".equals(jdbc.query("""
                        select outcome from ocr_native_provider_dispatch where job_id=?
                        """, (row, index) -> row.getString(1), accepted.jobId()).stream().findFirst().orElse(null)));
                assertThat(peer.verified()).isEqualTo(1);
                assertThat(jdbc.queryForMap("""
                        select source_app_id,tenant_id,provider_id,provider_revision from ocr_native_provider_effect_pin where job_id=?
                        """, accepted.jobId())).containsEntry("source_app_id", APP_A).containsEntry("tenant_id", TENANT_A)
                        .containsEntry("provider_id", Long.valueOf(providerId)).containsEntry("provider_revision", 1L);
                var appB = SecurityContext.systemExecution(
                        app.getBean(io.saasforge.iam.application.IamTenantService.class).requireActiveTenantContext(TENANT_B),
                        app.getBean(AppContextResolver.class).requireAppContext(APP_B), "ocr-management-app-b", "ocr-management-app-b");
                assertThatThrownBy(() -> ocr.submit(recognize(appB))).isInstanceOfSatisfying(ProviderException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("OCR_NATIVE_CREDENTIAL_DENIED"));
                String path = "/" + providerId + "/1";
                var revoked = successful(adminRequest(port, token, "POST", path + "/app-grants/1/revoke", Map.of("expectedVersion", "3")));
                assertThat(revoked.path("appIds").isEmpty()).isTrue();
                assertThatThrownBy(() -> ocr.submit(recognize(admin))).isInstanceOfSatisfying(ProviderException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("OCR_NATIVE_CREDENTIAL_DENIED"));
                assertThat(peer.verified()).isEqualTo(1);
                assertThat(jdbc.queryForObject("select count(*) from ocr_native_provider_effect_pin where job_id=?", Long.class,
                        accepted.jobId())).isEqualTo(1);
                assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
            }
        }
    }

    private static SubmitOcrRecognitionCommand recognize(SecurityContext context) {
        return SubmitOcrRecognitionCommand.fromUrl(context,
                new OcrUrlInput(URI.create("https://source.example.test/image.png"), "image.png", "image/png", 100, 100),
                OcrRecognitionType.GENERAL_TEXT, UUID.randomUUID().toString(), "tencent");
    }

    private static ConfigurableApplicationContext start(PostgreSQLContainer db, NativeOcrManagementTlsPeer peer, String provider) {
        var options = new ArrayList<>(List.of("--server.port=0", "--server.address=127.0.0.1",
                "--spring.datasource.url=" + db.getJdbcUrl(), "--spring.datasource.username=" + db.getUsername(),
                "--spring.datasource.password=" + db.getPassword(), "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                "--saasforge.ai.enabled=false", "--saasforge.sandbox.enabled=false", "--saasforge.scheduled-task.bootstrap-enabled=false",
                "--spring.main.keep-alive=false", "--saasforge.bootstrap.admin.enabled=true",
                "--saasforge.bootstrap.admin.execution-id=ocr-management-fixture", "--saasforge.bootstrap.admin.username=admin",
                "--saasforge.bootstrap.admin.password=Controlled-" + UUID.randomUUID(),
                "--saasforge.credential.keyring.active-version=test",
                "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "--saasforge.verification.code-secret=synthetic-test-verification-code-secret", "--saasforge.ocr.enabled=" + (provider != null)));
        if (provider != null) options.addAll(List.of("--saasforge.ocr.provider=tencent", "--saasforge.ocr.tencent.managed-enabled=true",
                "--saasforge.ocr.tencent.provider-id=" + provider, "--saasforge.ocr.tencent.provider-revision=1",
                "--saasforge.ocr.tencent.endpoint=" + NativeOcrManagementTlsPeer.HOST, "--saasforge.ocr.tencent.region=ap-hongkong"));
        return new SpringApplicationBuilder(SaaSForgeApplication.class)
                .initializers(context -> ((GenericApplicationContext) context).registerBean("nativeOcrSdkHttpClient", OkHttpClient.class, peer::transport))
                .run(options.toArray(String[]::new));
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(50);
        assertThat(condition.getAsBoolean()).isTrue();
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
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode successful(HttpResponse<String> response) {
        var result = JSON.readTree(response.body());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return result.path("data");
    }

    private static SecurityContext viewer(ApplicationContext app, JdbcTemplate jdbc) {
        jdbc.update("""
                insert into sys_user(id,user_type,username,display_name,status,created_at,updated_at,
                    created_by_type,created_execution_reference,updated_by_type,updated_execution_reference,version_no)
                values (94606,'INTERNAL','ocr-viewer','OCR viewer','ACTIVE',current_timestamp,current_timestamp,
                    'SYSTEM','test:ocr-management','SYSTEM','test:ocr-management',0)
                """);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values (94607,94606,1,'ACTIVE',clock_timestamp(),clock_timestamp())
                """);
        return session(app, 94606L);
    }

    private static SecurityContext manager(ApplicationContext app) {
        Long admin = app.getBean(JdbcTemplate.class).queryForObject("select id from sys_user where username='admin'", Long.class);
        return session(app, admin);
    }

    private static SecurityContext session(ApplicationContext app, Long userId) {
        var context = app.getBean(IamAuthenticationService.class).createSecurityContext(userId, TENANT_A,
                app.getBean(AppContextResolver.class).requireAppContext(APP_A));
        var session = app.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(context,
                RefreshClientType.ADMIN_WEB, "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

}
