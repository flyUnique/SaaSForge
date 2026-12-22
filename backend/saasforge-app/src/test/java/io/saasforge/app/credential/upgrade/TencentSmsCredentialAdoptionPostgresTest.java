package io.saasforge.app.credential.upgrade;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.tencentsms.JdbcTencentSmsOwner;
import io.saasforge.app.credential.tencentsms.ManagedTencentSmsCredentials;
import io.saasforge.app.credential.tencentsms.TencentSmsCredentialCutover;
import io.saasforge.app.credential.tencentsms.TencentSmsRegistration;
import io.saasforge.credential.core.model.CredentialTarget;
import io.saasforge.notification.adapter.channel.sms.SmsSender;
import io.saasforge.notification.port.TencentCloudSmsCredentialPort.Denied;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TencentSmsCredentialAdoptionPostgresTest {
    private static final String INPUT = "SAASFORGE_TENCENT_SMS_LEGACY_EFFECTIVE_INPUT";
    private static final String ID_ENV = "TENCENT_SMS_CONTROLLED_OLD_ACCESS_ID";
    private static final String KEY_ENV = "TENCENT_SMS_CONTROLLED_OLD_ACCESS_KEY";
    private static final String ACCESS_ID = "synthetic-old-native-tencent-access-id";
    private static final String ACCESS_KEY = "synthetic-old-native-tencent-access-key";
    private static final String ENABLED = """
            {
              "deploymentRevision": "controlled-sms-deployment-v9",
              "propertySources": [
                {
                  "name": "spring.application.json",
                  "settings": {
                    "saasforge.notification.sms.tencent.enabled": "true",
                    "saasforge.notification.sms.tencent.provider-code": "effective-tencent",
                    "saasforge.notification.sms.tencent.sign": "Effective Sign"
                  },
                  "material": {}
                },
                {
                  "name": "apollo:application:controlled-release-v3",
                  "settings": {
                    "saasforge.notification.sms.tencent.enabled": "false",
                    "saasforge.notification.sms.tencent.provider-code": "shadowed-tencent",
                    "saasforge.notification.sms.tencent.sdk-app-id": "1400123456",
                    "saasforge.notification.sms.tencent.sign": "Shadowed Sign",
                    "saasforge.notification.sms.tencent.sender-id": "FixtureSender"
                  },
                  "material": {
                    "saasforge.notification.sms.tencent.secret-id": {"environmentVariable": "TENCENT_SMS_CONTROLLED_OLD_ACCESS_ID"},
                    "saasforge.notification.sms.tencent.secret-key": {"environmentVariable": "TENCENT_SMS_CONTROLLED_OLD_ACCESS_KEY"}
                  }
                }
              ]
            }
            """;

    @TempDir Path temp;

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void predecessorAdoptionPreservesOriginalDeliveryFactsAndRegistersOnlyTheEffectiveTarget(String image) throws Exception {
        var factory = factory();
        try (var pg = new PostgreSQLContainer(image)) {
            pg.start();
            var source = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(source);
            var predecessor = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            FileParseDeliveryAdoptionFixture.migrateEmpty(predecessor);
            assertThat(jdbc.queryForObject("""
                    select count(*) from flyway_schema_history where success and version=?
                    """, Integer.class, CredentialAdoptionReadiness.BASELINE_SEED_VERSION)).isEqualTo(1);
            PlatformSchemaFixture.seedScope(source, 11L, 1L);
            PlatformSchemaFixture.seedScope(source, 22L, 1L);
            seedPredecessor(jdbc);
            var input = Files.writeString(temp.resolve("effective-deployment.json"), ENABLED);
            var environment = new HashMap<>(Map.of(INPUT, input.toString(), ID_ENV, ACCESS_ID, KEY_ENV, ACCESS_KEY));
            var adapter = factory.create(environment::get);
            var manifest = new Manifest(adapter.inventory(jdbc).stream()
                    .map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            assertThat(manifest.authorizations()).singleElement().satisfies(grant -> {
                assertThat(grant.binding().scheme()).isEqualTo(TencentSmsRegistration.SCHEME);
                assertThat(grant.binding().policy().target()).isEqualTo(CredentialTarget.nativeProvider(
                        TencentSmsRegistration.SCHEME, "TENCENT_SMS", "2021-01-11",
                        List.of(URI.create("https://sms.tencentcloudapi.com"))));
                assertThat(grant.toString()).doesNotContain(ACCESS_ID, ACCESS_KEY, "Shadowed Sign");
            });

            String unavailableHigherPrioritySource = ENABLED.replace(
                    "\"material\": {}", """
                    "material": {
                      "saasforge.notification.sms.tencent.secret-key": {"environmentVariable": "UNAVAILABLE_FIXTURE_SECRET"}
                    }""");
            Files.writeString(input, unavailableHigherPrioritySource);
            var shadowed = new Manifest(adapter.inventory(jdbc).stream()
                    .map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            var command = FileParseDeliveryAdoptionFixture.command(source, adapter);
            assertThat(command.run(Phase.PREFLIGHT, shadowed, null, null).code()).isEqualTo("MATERIAL_MISSING");
            Files.writeString(input, ENABLED);
            var preflight = command.run(Phase.PREFLIGHT, manifest, null, null);
            assertThat(preflight.ready()).isTrue();
            assertThat(FileParseDeliveryAdoptionFixture.restage(command, manifest, proof()).code()).isEqualTo("SOURCE_NOT_QUIESCENT");
            jdbc.update("update message_delivery set status='UNKNOWN' where id=8852");
            jdbc.update("update async_job set status='WAITING_RETRY' where job_id=8856");
            assertThat(FileParseDeliveryAdoptionFixture.restage(command, manifest, proof()).code()).isEqualTo("SOURCE_NOT_QUIESCENT");
            jdbc.update("update async_job set status='FAILED' where job_id=8856");
            var original = jdbc.queryForList("select * from message_delivery order by id");
            var originalJob = jdbc.queryForMap("select * from async_job where job_id=8856");
            var stage = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
            assertThat(stage.state()).isEqualTo("STAGED");
            Long attempt = Long.valueOf(stage.attemptId());
            var importProof = new CredentialConsumerAdoptionCommand.MaintenanceProof(
                    "credential-adoption:" + "x".repeat(170), Instant.now().plusSeconds(120));
            assertThat(command.run(Phase.IMPORT, manifest, importProof, attempt).state()).isEqualTo("IMPORTED");
            assertThat(jdbc.queryForObject("select execution_reference from notification_tencent_sms_registration", String.class))
                    .isEqualTo(importProof.executionReference());

            environment.put(KEY_ENV, "synthetic-drifted-old-tencent-key");
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).code()).isEqualTo("MATERIAL_CHANGED");
            environment.put(KEY_ENV, ACCESS_KEY);
            assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
            environment.remove(KEY_ENV);
            environment.remove(ID_ENV);
            environment.remove(INPUT);
            assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();

            var readiness = new CredentialAdoptionReadiness(source);
            assertThat(readiness.status(TencentSmsRegistration.TYPE, TencentSmsCredentialCutover.STAGE, false))
                    .isEqualTo(CredentialAdoptionReadiness.Status.CUTOVER);
            var store = new JdbcTencentSmsOwner(jdbc);
            assertThat(store.activeAttempt()).contains(attempt);
            var imported = store.findActive().orElseThrow();
            for (long appId : List.of(11L, 22L)) {
                assertThat(store.findSelected(appId)).contains(imported);
                assertThat(store.authorized(imported, appId, false)).isTrue();
            }
            assertThat(store.findSelected(1L)).isEmpty();
            assertThat(jdbc.queryForObject("""
                    select count(*) from notification_tencent_sms_action where actor_type='SYSTEM'
                        and actor_id is null and execution_reference=?
                    """, Long.class, "credential-adoption:attempt:" + attempt)).isEqualTo(4L);
            assertThat(store.findActive()).get().satisfies(registration -> {
                assertThat(registration.target().providerCode()).isEqualTo("effective-tencent");
                assertThat(registration.target().sdkAppId()).isEqualTo("1400123456");
                assertThat(registration.target().region()).isEqualTo("ap-guangzhou");
                assertThat(registration.target().origin()).isEqualTo(URI.create("https://sms.tencentcloudapi.com:443"));
                assertThat(registration.target().sign()).isEqualTo("Effective Sign");
                assertThat(registration.target().senderId()).isEqualTo("FixtureSender");
                assertThat(registration.templateIds()).containsExactlyInAnyOrder("1234", "2345");
            });
            assertThat(jdbc.queryForMap("""
                    select c.owner_scope,c.app_id,c.tenant_id,c.material_kind as kind,v.cloud_vendor,b.authentication_scheme,b.fixed_material_version
                    from credential_binding b join credential c on c.id=b.credential_id
                    join credential_version v on v.credential_id=c.id and v.material_version=c.current_version
                        and v.owner_scope=c.owner_scope
                    where b.consumer_type='NOTIFICATION_TENCENT_SMS' and b.status='ACTIVE'
                    """)).containsEntry("owner_scope", "GLOBAL").containsEntry("app_id", null).containsEntry("tenant_id", null)
                    .containsEntry("kind", "CLOUD_ACCESS_KEY").containsEntry("cloud_vendor", "TENCENT")
                    .containsEntry("authentication_scheme", "TENCENT_ACCESS_KEY").containsEntry("fixed_material_version", null);
            assertThat(jdbc.queryForList("select * from message_delivery order by id")).isEqualTo(original);
            assertThat(jdbc.queryForMap("select * from async_job where job_id=8856")).isEqualTo(originalJob);
            assertThat(jdbc.queryForObject("select count(*) from notification_tencent_sms_effect", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
            if (image.contains(":16")) assertManagedAppStartsAfterCutover(pg);
        }
    }

    private static void assertManagedAppStartsAfterCutover(PostgreSQLContainer pg) throws Exception {
        try (var context = new SpringApplicationBuilder(SaaSForgeApplication.class).web(WebApplicationType.SERVLET).run(
                "--server.port=0",
                "--spring.datasource.url=" + pg.getJdbcUrl(),
                "--spring.datasource.username=" + pg.getUsername(), "--spring.datasource.password=" + pg.getPassword(),
                "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                "--saasforge.scheduled-task.bootstrap-enabled=false", "--saasforge.scheduled-task.registry-reconciler.enabled=false",
                "--saasforge.notification.sms.tencent.enabled=true",
                "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=fixture:native-sms-adoption",
                "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-Adoption-Admin-Only",
                "--saasforge.verification.code-secret=synthetic-native-sms-adoption",
                "--saasforge.credential.keyring.active-version=" + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                "--saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION + "="
                        + FileParseDeliveryAdoptionFixture.KEYRING_KEY)) {
            var credentials = context.getBean(ManagedTencentSmsCredentials.class);
            assertThat(credentials.managed()).isTrue();
            assertThatThrownBy(credentials::requireLegacyRoute).isInstanceOf(Denied.class);
            assertThat(credentials.readyPolicy()).isPresent();
            assertThat(credentials.readyPolicy(11L)).isPresent();
            assertThat(credentials.readyPolicy(22L)).isPresent();
            assertThat(credentials.readyPolicy(1L)).isEmpty();
            var sender = context.getBean("tencentCloudSmsSender", SmsSender.class);
            assertThat(sender.requiresTrustedExecution()).isTrue();
            assertThat(sender.providerCode()).isEqualTo("effective-tencent");
            Long admin = context.getBean(JdbcTemplate.class).queryForObject("select id from sys_user where username='admin'", Long.class);
            var app = context.getBean(AppContextResolver.class).requireAppContext(1L);
            var actor = context.getBean(IamAuthenticationService.class).createSecurityContext(admin, 1L, app);
            var session = context.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(actor, RefreshClientType.ADMIN_WEB,
                    "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
            String token = context.getBean(AuthTokenService.class).issueToken(actor.withSessionId(session.sessionId())).accessToken();
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            var registration = credentials.registration();
            var http = HttpClient.newHttpClient();
            var response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                            + "/api/v1/notifications/sms-providers/tencent-cloud-credentials/" + registration.id() + "/revisions"))
                    .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString("""
                            {"providerCode":"effective-tencent","expectedVersion":"1","region":"ap-guangzhou",
                             "sdkAppId":"1400123456","sign":"Effective Sign","senderId":"FixtureSender","templateIds":["1234","2345","5678"]}
                            """)).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            var provider = new JsonMapper().readTree(response.body()).path("data");
            assertThat(provider.path("versionNo").asString()).isEqualTo("2");
            assertThat(provider.path("revisions").size()).isEqualTo(2);
            var store = context.getBean(JdbcTencentSmsOwner.class);
            assertThat(store.findSelected(11L)).contains(registration);
            assertThat(store.findSelected(22L)).contains(registration);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void freshDisabledDeploymentVerifiesEmptyWithoutRequiringMaterial(String image) throws Exception {
        var factory = factory();
        try (var pg = new PostgreSQLContainer(image)) {
            pg.start();
            var source = new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
            var jdbc = new JdbcTemplate(source);
            Flyway.configure().dataSource(source).load().migrate();
            var disabled = Files.writeString(temp.resolve("disabled-deployment.json"), ENABLED.replace("\"true\"", "\"false\""));
            var adapter = factory.create(Map.of(INPUT, disabled.toString())::get);
            var command = FileParseDeliveryAdoptionFixture.command(source, adapter);
            var report = command.run(Phase.STAGE, new Manifest(List.of()), proof(), null);
            assertThat(report.state()).isEqualTo("VERIFIED_EMPTY");
            assertThat(new JdbcTencentSmsOwner(jdbc).findActive()).isEmpty();
            assertThat(jdbc.queryForObject("select count(*) from notification_tencent_sms_registration", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'", Long.class)).isZero();
        }
    }

    private static CredentialAdoptionSource.Factory factory() {
        return ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                .filter(candidate -> candidate.batchCode().equals(TencentSmsRegistration.TYPE)).findFirst()
                .orElseThrow(() -> new AssertionError("The Tencent SMS adoption source must be registered"));
    }

    private static void seedPredecessor(JdbcTemplate jdbc) {
        jdbc.update("""
                insert into message_template(id,app_id,template_code,template_name,channels,message_type,version,status,
                    body_template,provider_template_id,config_payload,published_at,published_by,created_at,updated_at,created_by,updated_by)
                values(8850,11,'legacy-native','Legacy native','["SMS"]','OPERATIONS',1,'PUBLISHED','fixture','1234',
                        '{"providerRoute":"TENCENT_CLOUD","providerParameterKeys":[]}',now(),1,now(),now(),1,1),
                      (8855,22,'legacy-default','Legacy default','["SMS"]','OPERATIONS',1,'PUBLISHED','fixture','2345',
                        '{"providerParameterKeys":[]}',now(),1,now(),now(),1,1),
                      (8854,11,'legacy-wrapped','Legacy wrapped','["SMS"]','OPERATIONS',1,'PUBLISHED','fixture','4567',
                        '{"providerRoute":"ALIYUN_GLOBAL","providerParameterKeys":[]}',now(),1,now(),now(),1,1)
                """);
        jdbc.update("""
                insert into message_request(id,tenant_id,source_app_id,request_source,message_type,biz_type,biz_id,idempotency_key,
                    status,created_by_type,execution_reference,created_at,updated_at)
                values(8851,1,11,'SYSTEM','OPERATIONS','fixture','1','native-adoption-fixture','CREATED','SYSTEM','sms-fixture',now(),now())
                """);
        jdbc.update("""
                insert into message_delivery(id,tenant_id,request_id,channel,template_id,template_code,template_version,
                    recipient_type,recipient_id,body_snapshot,status,provider_code,provider_status,created_at,updated_at,
                    wrapped_sms_effect_version,wrapped_sms_effect_reference,wrapped_sms_effect_at,wrapped_sms_provider_id,
                    wrapped_sms_policy_revision,wrapped_sms_policy_digest)
                values(8852,1,8851,'SMS',8850,'legacy-native',1,'PHONE_NUMBER','fixture','inflight','SENDING',null,null,now(),now(),
                        null,null,null,null,null,null),
                    (8853,1,8851,'SMS',8854,'legacy-wrapped',1,'PHONE_NUMBER','fixture','sent','SENT','aliyun-global-sms','200',now(),now(),
                        1,'wrapped:fixture',now(),1,1,repeat('a',64))
                """);
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,trigger_mode,status,
                    payload,attempts,max_attempts,next_run_at,created_at,updated_at,requested_by_type,requested_by_id)
                values(8856,1,11,'APP','notification.send-delivery','message_delivery','8852','THREAD','RUNNING',
                        '{"deliveryId":"8852"}',1,2,now(),now(),now(),'SYSTEM',null)
                """);
    }
}
