package io.saasforge.app.credential.upgrade;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import io.saasforge.app.credential.jdbc.JdbcCredentialSlots;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.dataexchange.adapter.crypto.AesGcmExchangeSecretCipher;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcConnectionPropertiesResolver;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.SecretPlaintext;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.command;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
class JdbcCredentialAdoptionPostgresTest {
    private static final String POSTGRES_IMAGE = System.getProperty("jdbc.projection.postgres.image", "postgres:16-alpine");
    private static final String API = "/api/v1/data-exchange";
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(POSTGRES_IMAGE);
    private static final JsonMapper JSON = new JsonMapper();
    private static final Instant NOW = Instant.parse("2026-11-10T00:00:00Z");
    private static final String KEY = "fixture-v1";
    private static final String NAMED = "saasforge.data-exchange.sources.reporting";
    private static final String CURRENT = "saasforge.data-exchange.sources.current";

    @TempDir Path directory;

    @Test
    void importsEarlierEligibleFrozenRevisionsAndNamedSourceScopesWithoutRewritingTheirHistory() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var old = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
        int pending = old.info().pending().length;
        assertThat(old.migrate().migrationsExecuted).isEqualTo(pending);
        PlatformSchemaFixture.seedScope(source, 11, 21);
        PlatformSchemaFixture.seedScope(source, 12, 21);
        var jdbc = new JdbcTemplate(source);
        var history = jdbc.queryForList("select to_jsonb(h)::text from flyway_schema_history h order by installed_rank", String.class);
        var env = seedLegacySources(jdbc, directory);
        var versions = jdbc.queryForList("select to_jsonb(v)::text from exchange_data_source_version v order by id", String.class);
        var revisions = jdbc.queryForList("""
                select (to_jsonb(r)-'legacy_import_reference')::text from exchange_data_source_config_revision r order by id
                """, String.class);
        var adapter = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                .filter(factory -> factory.batchCode().equals(JdbcCredentialSlots.BATCH)).findFirst().orElseThrow().create(env::get);
        assertThat(adapter.inventory(jdbc)).hasSize(7);
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,job_type,biz_type,biz_id,trigger_mode,status,
                    payload,max_attempts,next_run_at,created_at,updated_at,requested_by_type,requested_by_id,execution_scope)
                values (921,21,11,'data_exchange_export','data_exchange_template_version','923','THREAD','PENDING',
                    jsonb_build_object('dataSourceVersionId','402','dataSourceDigest',cast(? as text),
                        'queryVersionId','922','queryDigest',repeat('a',64),'templateVersionId','923',
                        'templateDigest',repeat('b',64),'executionStampDigest',repeat('c',64)),
                    1,now(),now(),now(),'SYS_USER',71,'APP')
                """, jdbc.queryForObject("select content_digest from exchange_data_source_version where id=402", String.class));
        assertThatThrownBy(() -> adapter.inventory(jdbc)).hasMessage("JDBC_LEGACY_EXECUTION_REFERENCE_MISSING");
        jdbc.update("update async_job set status='CANCELLED' where job_id=921");
        assertThat(adapter.inventory(jdbc)).hasSize(7);
        var adoption = command(source, adapter);
        var preflight = adoption.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null);
        assertThat(preflight.code()).isEqualTo("MANIFEST_MISMATCH");
        var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
        assertThat(manifest.authorizations()).hasSize(7);
        assertThat(manifest.authorizations()).extracting(item -> item.source().resourceId())
                .containsExactlyInAnyOrder(402L, 403L, 502L, 701L, 702L, 703L, 802L);
        assertThat(manifest.authorizations()).allSatisfy(item -> {
            assertThat(item.targetScope()).isEqualTo(item.binding().consumerScope());
            assertThat(item.binding().pinVersion()).isTrue();
            assertThat(item.binding().policy().target().kind().name()).isEqualTo("JDBC");
        });
        assertThat(JSON.writeValueAsString(preflight)).doesNotContain("fixture-frozen-secret", "fixture-named-secret",
                "legacy-frozen-reader", "legacy-named-reader", "fixture-direct-secret", "legacy-direct-reader");
        var legacyKey = env.remove("FIXTURE_JDBC_KEY");
        assertThat(adoption.run(Phase.PREFLIGHT, manifest, null, null).code()).isEqualTo("MATERIAL_MISSING");
        env.put("FIXTURE_JDBC_KEY", legacyKey);

        var staged = FileParseDeliveryAdoptionFixture.restage(adoption, manifest, proof());
        assertThat(staged.state()).isEqualTo("STAGED");
        var readiness = new CredentialAdoptionReadiness(source);
        assertThat(readiness.status(JdbcCredentialSlots.BATCH, JdbcCredentialSlots.STAGE, false))
                .isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
        Long attempt = Long.valueOf(staged.attemptId());
        assertThat(adoption.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
        assertThat(adoption.run(Phase.IMPORT, manifest, proof(), attempt).reentry()).isTrue();
        env.put("FIXTURE_JDBC_PASSWORD", "fixture-drifted-secret");
        assertThat(adoption.run(Phase.VERIFY, manifest, proof(), attempt).state()).isNull();
        env.put("FIXTURE_JDBC_PASSWORD", "fixture-named-secret");
        assertThat(adoption.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
        assertThat(adoption.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
        env.clear();
        assertThat(adoption.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
        readiness.requireReady(JdbcCredentialSlots.BATCH, JdbcCredentialSlots.STAGE, false);
        new JdbcCredentialSlots(jdbc).requireCompleteAdoption();

        assertThat(jdbc.queryForList("select to_jsonb(v)::text from exchange_data_source_version v order by id", String.class))
                .isEqualTo(versions);
        assertThat(jdbc.queryForList("""
                select (to_jsonb(r)-'legacy_import_reference')::text from exchange_data_source_config_revision r
                    where r.id in (701,702,703) order by id
                """, String.class)).isEqualTo(revisions);
        assertThat(jdbc.queryForList("""
                select to_jsonb(h)::text from flyway_schema_history h where version<>? order by installed_rank
                """, String.class, JdbcCredentialSlots.STAGE)).isEqualTo(history);
        assertThat(jdbc.queryForObject("""
                select count(*) from exchange_jdbc_credential_revision s join credential_binding b on b.id=s.binding_id
                where s.app_id=b.app_id and s.metadata_scope=b.owner_scope and s.tenant_id is not distinct from b.tenant_id
                    and b.fixed_material_version=1 and b.consumer_policy_revision=s.config_revision_id
                """, Long.class)).isEqualTo(7L);
        assertThat(jdbc.queryForObject("""
                select count(*) from exchange_data_source_config_revision
                where legacy_import_reference is not null and created_by is null and secret_ciphertext is null
                """, Long.class)).isEqualTo(4L);
        assertThat(jdbc.queryForObject("""
                select count(*) from pg_constraint where contype='f' and connamespace=current_schema()::regnamespace
                """, Long.class)).isZero();
        assertThat(jdbc.update("""
                update exchange_data_source_version set status=?,decided_at=? where id=? and status='PENDING_REVIEW'
                """, "REJECTED", Timestamp.from(NOW.plusSeconds(3)), 502L))
                .isOne();
        assertThat(old.migrate().migrationsExecuted).isZero();
        // The original exact default and frozen slots remain usable even without the old deployment variables.
        assertThat(new JdbcCredentialAdoptionFactory.Rejected().create(env::get).inventory(jdbc)).isEmpty();
        assertThat(readiness.status(JdbcCredentialSlots.REJECTED_BATCH, JdbcCredentialSlots.REJECTED_STAGE, false))
                .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);
        assertThat(adoption.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
    }

    @Test
    void earlierEmptyReceiptCannotEnableRejectedLegacySlotsAndBothMaterialModesProbeAfterAdoption() throws Exception {
        try (var database = new PostgreSQLContainer(POSTGRES_IMAGE)) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            var old = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
            FileParseDeliveryAdoptionFixture.migrateEmpty(old);
            var jdbc = new JdbcTemplate(source);
            var readiness = new CredentialAdoptionReadiness(source);
            assertThat(readiness.status(JdbcCredentialSlots.BATCH, JdbcCredentialSlots.STAGE, false))
                    .isEqualTo(CredentialAdoptionReadiness.Status.VERIFIED_EMPTY);

            var named = new JdbcCredentialAdoptionFactory.NamedSource("POSTGRESQL", database.getHost(), database.getMappedPort(5432),
                    database.getDatabaseName(), "DISABLE", "FIXTURE_JDBC_USER", "FIXTURE_JDBC_PASSWORD");
            var deployment = directory.resolve("rejected-jdbc.json");
            Files.writeString(deployment, JSON.writeValueAsString(new JdbcCredentialAdoptionFactory.Deployment(
                    Map.of("reporting", named), Map.of(KEY, "FIXTURE_JDBC_KEY"), null)));
            byte[] key = new byte[32];
            var env = Map.of("SAASFORGE_EXCHANGE_JDBC_LEGACY_INVENTORY", deployment.toString(),
                    "FIXTURE_JDBC_USER", database.getUsername(), "FIXTURE_JDBC_PASSWORD", database.getPassword(),
                    "FIXTURE_JDBC_KEY", Base64.getEncoder().encodeToString(key));
            var app = MetadataOwner.app(1L);
            var tenant = MetadataOwner.tenant(1L, 1L);
            var namedVersion = ExchangeDataSourceVersion.draft(942L, 941L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                    CredentialMode.CONFIG_REF, NAMED, "{}", "{}", TenantIsolationMode.DATABASE_POLICY, 71L, NOW)
                    .submit(72L, NOW.plusSeconds(1)).reject(73L, NOW.plusSeconds(2));
            try (var cipher = new AesGcmExchangeSecretCipher(Map.of(KEY, key), KEY, new SecureRandom());
                 var plain = new SecretPlaintext(database.getUsername(), database.getPassword().toCharArray(), Map.of());
                 var properties = new DataExchangeProperties()) {
                var encrypted = cipher.encrypt(plain, new SecretContext(951L, 952L, tenant));
                var encryptedVersion = ExchangeDataSourceVersion.draft(952L, 951L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                        CredentialMode.ENCRYPTED_DB, null,
                        new EncryptedCredentialEnvelope(encrypted.ciphertext(), encrypted.iv(), encrypted.keyVersion()),
                        named.connection(), "{}", TenantIsolationMode.DATABASE_POLICY, 71L, NOW)
                        .submit(72L, NOW.plusSeconds(1)).reject(73L, NOW.plusSeconds(2));
                insertSource(jdbc, app, 941L, null);
                insertSource(jdbc, tenant, 951L, null);
                insertVersion(jdbc, namedVersion);
                insertVersion(jdbc, encryptedVersion);
                var legacy = new DataExchangeProperties.Source();
                legacy.setHost(database.getHost()); legacy.setPort(database.getMappedPort(5432));
                legacy.setDatabase(database.getDatabaseName()); legacy.setSslMode("DISABLE");
                legacy.setUsername(database.getUsername()); legacy.setPassword(database.getPassword().toCharArray());
                properties.getSources().put("reporting", legacy);
                var resolver = new JdbcConnectionPropertiesResolver(JSON, properties, cipher);
                insertFrozen(jdbc, resolver, app, namedVersion, 943L);
                insertFrozen(jdbc, resolver, tenant, encryptedVersion, 953L);
            }

            insertSource(jdbc, tenant, 961L, null);
            insertVersion(jdbc, legacy(962L, 961L, 1, "saasforge.data-exchange.sources.unavailable"));
            jdbc.update("""
                    update exchange_data_source_version set status='ARCHIVED', archive_reason='SECURITY_REVOKED',
                        pinned_execution_allowed=false where id=962
                    """);
            var retired = jdbc.queryForObject("select to_jsonb(v)::text from exchange_data_source_version v where id=962",
                    String.class);

            var slots = new JdbcCredentialSlots(jdbc);
            assertThatThrownBy(slots::requireCompleteAdoption).hasMessage("EXCHANGE_JDBC_ADOPTION_INCOMPLETE");
            var earlierReceipt = jdbc.queryForObject("""
                    select to_jsonb(b)::text from credential_adoption_batch b where batch_code='EXCHANGE_JDBC'
                    """, String.class);
            var adapter = ServiceLoader.load(CredentialAdoptionSource.Factory.class).stream().map(ServiceLoader.Provider::get)
                    .filter(factory -> factory.batchCode().equals(JdbcCredentialSlots.REJECTED_BATCH)).findFirst().orElseThrow().create(env::get);
            var adoption = command(source, adapter);
            var preflight = adoption.run(Phase.PREFLIGHT, new Manifest(List.of()), null, null);
            assertThat(preflight.inventory()).extracting(item -> item.authorization().source().resourceId())
                    .containsExactlyInAnyOrder(942L, 943L, 952L, 953L);
            var manifest = new Manifest(preflight.inventory().stream().map(CredentialAdoptionSource.InventoryItem::authorization).toList());
            var staged = FileParseDeliveryAdoptionFixture.restage(adoption, manifest, proof());
            assertThat(staged.state()).as("stage code: %s", staged.code()).isEqualTo("STAGED");
            assertThat(readiness.status(adapter.batchCode(), adapter.stageVersion(), false))
                    .isEqualTo(CredentialAdoptionReadiness.Status.UNVERIFIED);
            long attempt = Long.parseLong(staged.attemptId());
            assertThat(adoption.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
            assertThat(adoption.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
            assertThat(adoption.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
            assertThat(adoption.run(Phase.CUTOVER, manifest, proof(), attempt).reentry()).isTrue();
            readiness.requireReady(adapter.batchCode(), adapter.stageVersion(), false);
            slots.requireCompleteAdoption();
            assertThat(jdbc.queryForObject("select to_jsonb(b)::text from credential_adoption_batch b where batch_code='EXCHANGE_JDBC'",
                    String.class)).isEqualTo(earlierReceipt);
            assertThat(jdbc.queryForObject("select count(*) from exchange_jdbc_credential_revision", Long.class)).isEqualTo(4);
            assertThat(jdbc.queryForObject("select to_jsonb(v)::text from exchange_data_source_version v where id=962", String.class))
                    .isEqualTo(retired);
            assertThat(jdbc.queryForObject("""
                    select count(*) from exchange_data_source_config_revision
                    where id in (943,953) and secret_ciphertext is not null
                    """, Long.class)).isEqualTo(2);

            try (var context = new SpringApplicationBuilder(SaaSForgeApplication.class).web(WebApplicationType.SERVLET).run(
                    "--server.port=0", "--saasforge.scheduled-task.xxl-job.enabled=false", "--saasforge.sandbox.enabled=false",
                    "--spring.datasource.url=" + database.getJdbcUrl(), "--spring.datasource.username=" + database.getUsername(),
                    "--spring.datasource.password=" + database.getPassword(), "--saasforge.redis.enabled=false",
                    "--saasforge.messaging.enabled=false", "--saasforge.bootstrap.admin.enabled=true",
                    "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Local-Rejected-Jdbc-Fixture",
                    "--saasforge.bootstrap.admin.execution-id=jdbc-rejected-fixture",
                    "--saasforge.verification.code-secret=fixture-verification-only-jdbc-key",
                    "--saasforge.credential.keyring.active-version=" + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                    "--saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION
                            + "=" + FileParseDeliveryAdoptionFixture.KEYRING_KEY)) {
                var web = (WebApplicationContext) context;
                var caller = session(web, 1L, 1L);
                var service = context.getBean(DataSourceApplicationService.class);
                for (Long version : List.of(942L, 952L)) {
                    assertThat(service.getVersion(caller, version).status()).isEqualTo(ExchangeVersionStatus.REJECTED);
                    assertThat(service.testConnection(caller, version).status()).isEqualTo("SUCCEEDED");
                }
                var mvc = MockMvcBuilders.webAppContextSetup(web).build();
                var bearer = bearer(web, caller);
                assertAll(
                        () -> assertAdoptedResponseProjection(mvc, jdbc, bearer),
                        () -> assertManagedResponseProjection(mvc, jdbc, web, caller, bearer, named.connection()),
                        () -> assertCrossScopeProjection(mvc, jdbc, web));
            }
        }
    }

    private static void assertAdoptedResponseProjection(MockMvc mvc, JdbcTemplate jdbc, String bearer) throws Exception {
        long usageBefore = jdbc.queryForObject("select count(*) from credential_use_log", Long.class);
        configured(readVersion(mvc, bearer, "942"), true);
        configured(readVersion(mvc, bearer, "952").andExpect(jsonPath("$.data.credentialMode").value("ENCRYPTED_DB"))
                .andExpect(jsonPath("$.data.connectionConfig.host").isNotEmpty()), true);
        configured(readVersion(mvc, bearer, "962"), false);

        assertThat(jdbc.update("""
                update exchange_jdbc_credential_revision set tenant_id=21
                where data_source_version_id=952 and default_for_version
                """)).isOne();
        try {
            configured(readVersion(mvc, bearer, "952"), false);
        } finally {
            jdbc.update("update exchange_jdbc_credential_revision set tenant_id=1 where data_source_version_id=952 and default_for_version");
        }
        assertThat(jdbc.queryForObject("select count(*) from credential_use_log", Long.class)).isEqualTo(usageBefore);
    }

    private static void assertManagedResponseProjection(MockMvc mvc, JdbcTemplate jdbc, WebApplicationContext web,
            SecurityContext caller, String bearer, String connection) throws Exception {
        var credentials = web.getBean(CredentialManagementService.class);
        var scope = new CredentialScope(caller.appId(), caller.tenantId());
        Long credential = credentials.create(caller, new CreateCredentialCommand(scope, "response-jdbc-fixture",
                "Response JDBC fixture", new CredentialMaterial.UsernamePassword("projection-fixture-user",
                "projection-fixture-password"), null)).id();
        var source = responseData(mvc.perform(post(API + "/data-sources").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"dataSourceCode":"response-jdbc-fixture","metadataScope":"TENANT"}
                        """))).path("id").asText();
        String create = API + "/data-sources/" + source + "/versions";
        var current = configured(mvc.perform(post(create).header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"databaseType":"POSTGRESQL","credentialMode":"CONFIG_REF",
                         "configRef":"saasforge.data-exchange.sources.current","tenantIsolationMode":"DATABASE_POLICY"}
                        """)), true).path("versionId").asText();
        configured(readVersion(mvc, bearer, current), true);
        configured(mutateVersion(mvc, bearer, current, "submit"), true);
        configured(mutateVersion(mvc, bearer, current, "approve"), true);
        String managed = createManagedVersion(mvc, bearer, create, credential, connection);
        configured(readVersion(mvc, bearer, managed), true);
        configured(mutateVersion(mvc, bearer, managed, "submit"), true);
        mvc.perform(get(API + "/data-sources/" + source).header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentPublishedVersionId").value(current))
                .andExpect(jsonPath("$.data.pendingReviewVersionId").value(managed));
        configured(mutateVersion(mvc, bearer, managed, "approve"), true);

        assertThat(jdbc.update("update credential set expires_at=now()-interval '1 second' where id=?", credential)).isOne();
        try {
            configured(readVersion(mvc, bearer, managed), false);
        } finally {
            jdbc.update("update credential set expires_at=null where id=?", credential);
        }
        configured(mvc.perform(post(API + "/data-source-versions/" + managed + "/retire").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"reason":"fixture retirement"}
                        """)), true);
        configured(mutateVersion(mvc, bearer, managed, "security-revoke"), false);
        configured(readVersion(mvc, bearer, managed), false);
        String draft = createManagedVersion(mvc, bearer, create, credential, connection);
        assertThat(jdbc.update("""
                update exchange_jdbc_credential_revision set default_for_version=false where data_source_version_id=?
                """, Long.valueOf(draft))).isOne();
        configured(readVersion(mvc, bearer, draft), false);
        assertThat(jdbc.update("""
                update exchange_jdbc_credential_revision set default_for_version=true where data_source_version_id=?
                """, Long.valueOf(draft))).isOne();
        configured(readVersion(mvc, bearer, draft), true);
        configured(mutateVersion(mvc, bearer, draft, "submit"), true);
        String reviewer = reviewerBearer(jdbc, web);
        readVersion(mvc, reviewer, draft).andExpect(status().isForbidden());
        configured(mvc.perform(post(API + "/data-source-versions/" + draft + "/reject").header("Authorization", reviewer)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"reason":"fixture rejection"}
                        """)), true);
        credentials.changeStatus(caller, scope, credential, 0, CredentialStatus.REVOKED);
        configured(readVersion(mvc, bearer, draft), false);
        configured(readVersion(mvc, bearer, current), true);
    }

    private static String createManagedVersion(MockMvc mvc, String bearer, String path, Long credential,
            String connection) throws Exception {
        return configured(mvc.perform(post(path).header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"databaseType":"POSTGRESQL","credentialMode":"MANAGED","credentialId":"%s",
                         "connectionConfig":%s,"tenantIsolationMode":"DATABASE_POLICY"}
                        """.formatted(credential, connection))), true).path("versionId").asText();
    }

    private static void assertCrossScopeProjection(MockMvc mvc, JdbcTemplate jdbc, WebApplicationContext web) throws Exception {
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 11L, 21L);
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(811,1,11,'ACTIVE',now(),now(),now()),(812,21,1,'ACTIVE',now(),now(),now())
                """);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values(813,1,21,'ACTIVE',now(),now())
                """);
        jdbc.update("""
                insert into sys_app_client(id,app_id,client_code,client_name,client_type,status,allowed_origins,config_payload,created_at,updated_at,version)
                values(814,11,'jdbc-projection-app-11','JDBC projection fixture','ADMIN_WEB','ACTIVE','[]','{}',now(),now(),0)
                """);
        grantJdbcPermission(jdbc, 1L, 21L, 815L, "read");
        for (var other : List.of(session(web, 11L, 1L), session(web, 1L, 21L))) {
            readVersion(mvc, bearer(web, other), "952").andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.data.credentialsConfigured").doesNotExist());
        }
    }

    private static String reviewerBearer(JdbcTemplate jdbc, WebApplicationContext web) {
        long reviewer = 820L;
        jdbc.update("""
                insert into sys_user(id,user_type,username,password_hash,display_name,status,created_at,updated_at,
                    created_by_type,created_execution_reference,updated_by_type,updated_execution_reference,version_no)
                values(?,'INTERNAL','jdbc_projection_reviewer','unusable-test-hash','JDBC projection reviewer',
                    'ACTIVE',now(),now(),'SYSTEM','test:jdbc-response-projection','SYSTEM','test:jdbc-response-projection',0)
                """, reviewer);
        jdbc.update("""
                insert into sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at)
                values(821,?,1,'ACTIVE',now(),now())
                """, reviewer);
        grantJdbcPermission(jdbc, reviewer, 1L, 822L, "approve");
        return bearer(web, session(web, reviewer, 1L, 1L));
    }

    private static void grantJdbcPermission(JdbcTemplate jdbc, Long userId, Long tenantId, Long roleId, String action) {
        jdbc.update("""
                insert into sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at)
                values(?,?,?,'JDBC source fixture','INTERNAL','ACTIVE',now(),now())
                """, roleId, tenantId, "JDBC_SOURCE_" + action.toUpperCase(java.util.Locale.ROOT));
        jdbc.update("insert into sys_user_role(id,tenant_id,user_id,role_id,created_at) values(?,?,?,?,now())",
                roleId + 1, tenantId, userId, roleId);
        assertThat(jdbc.update("""
                insert into sys_role_permission(id,tenant_id,role_id,permission_id,created_at)
                select ?,?,?,id,now() from sys_permission where permission_code=? and metadata_scope='GLOBAL'
                """, roleId + 2, tenantId, roleId, "data-exchange:data-source:" + action)).isOne();
        jdbc.update("""
                insert into sys_data_scope(id,tenant_id,resource_code,scope_type,created_at,updated_at)
                values(?,?,'data-exchange:data-source','ALL',now(),now())
                on conflict do nothing
                """, roleId + 3, tenantId);
        jdbc.update("""
                insert into sys_role_data_scope(id,tenant_id,role_id,data_scope_id,created_at)
                select ?,?,?,id,now() from sys_data_scope where tenant_id=? and resource_code='data-exchange:data-source'
                    and scope_type='ALL'
                """, roleId + 4, tenantId, roleId, tenantId);
    }

    private static SecurityContext session(WebApplicationContext web, Long appId, Long tenantId) {
        return session(web, 1L, appId, tenantId);
    }

    private static SecurityContext session(WebApplicationContext web, Long userId, Long appId, Long tenantId) {
        var apps = web.getBean(AppContextResolver.class);
        var user = web.getBean(IamAuthenticationService.class).createSecurityContext(userId, tenantId, apps.requireAppContext(appId));
        var session = web.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(user,
                RefreshClientType.ADMIN_WEB, appId == 1L ? "platform-admin-web" : "jdbc-projection-app-11",
                SessionAuthenticationOrigin.nativeAuthentication()));
        return user.withSessionId(session.sessionId());
    }

    private static String bearer(WebApplicationContext web, SecurityContext caller) {
        return "Bearer " + web.getBean(AuthTokenService.class).issueToken(caller).accessToken();
    }

    private static ResultActions readVersion(MockMvc mvc, String bearer, String versionId) throws Exception {
        return mvc.perform(get(API + "/data-source-versions/" + versionId).header("Authorization", bearer));
    }

    private static ResultActions mutateVersion(MockMvc mvc, String bearer, String versionId, String action) throws Exception {
        return mvc.perform(post(API + "/data-source-versions/" + versionId + "/" + action).header("Authorization", bearer));
    }

    private static JsonNode configured(ResultActions result, boolean expected) throws Exception {
        JsonNode data = responseData(result);
        assertThat(data.path("credentialsConfigured").isBoolean()).isTrue();
        assertThat(data.path("credentialsConfigured").asBoolean()).as("JDBC version %s", data.path("versionId")).isEqualTo(expected);
        for (String field : List.of("credentialId", "bindingId", "credentialEnvelope", "credentialPlaintext",
                "username", "password", "secretCiphertext", "secretIv", "secretKeyVersion")) {
            assertThat(data.has(field)).as("sensitive field %s", field).isFalse();
        }
        assertThat(data.toString()).doesNotContain("projection-fixture-user", "projection-fixture-password");
        return data;
    }

    private static JsonNode responseData(ResultActions result) throws Exception {
        return JSON.readTree(result.andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }

    static Map<String, String> seedLegacySources(JdbcTemplate jdbc, Path directory) throws Exception {
        var key = new byte[32];
        var app = MetadataOwner.app(11L);
        var tenant = MetadataOwner.tenant(12L, 21L);
        var first = legacy(402L, 401L, 1, NAMED).archive(71L, NOW.plusSeconds(3));
        var second = legacy(403L, 401L, 2, NAMED);
        var other = ExchangeDataSourceVersion.draft(502L, 501L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, NAMED, "{}", "{}", TenantIsolationMode.DATABASE_POLICY, 71L, NOW)
                .submit(72L, NOW.plusSeconds(1));
        var current = legacy(602L, 601L, 1, CURRENT);
        insertSource(jdbc, app, 401L, second.versionId());
        insertSource(jdbc, tenant, 501L, null);
        insertSource(jdbc, tenant, 601L, current.versionId());
        for (var version : List.of(first, second, other, current)) insertVersion(jdbc, version);
        try (var cipher = new AesGcmExchangeSecretCipher(Map.of(KEY, key), KEY, new SecureRandom());
             var properties = new DataExchangeProperties()) {
            var frozen = new DataExchangeProperties.Source();
            frozen.setHost("frozen.reporting.test"); frozen.setPort(5433); frozen.setDatabase("reporting-frozen");
            frozen.setSslMode("REQUIRE"); frozen.setUsername("legacy-frozen-reader");
            frozen.setPassword("fixture-frozen-secret".toCharArray());
            properties.getSources().put("reporting", frozen);
            var resolver = new JdbcConnectionPropertiesResolver(JSON, properties, cipher);
            insertFrozen(jdbc, resolver, app, first, 701L);
            insertFrozen(jdbc, resolver, app, second, 702L);
            insertFrozen(jdbc, resolver, tenant, other, 703L);
        }
        try (var cipher = new AesGcmExchangeSecretCipher(Map.of(KEY, key), KEY, new SecureRandom());
             var plain = new SecretPlaintext("legacy-direct-reader", "fixture-direct-secret".toCharArray(), Map.of())) {
            var encrypted = cipher.encrypt(plain, new SecretContext(801L, 802L, tenant));
            var version = ExchangeDataSourceVersion.draft(802L, 801L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                    CredentialMode.ENCRYPTED_DB, null,
                    new EncryptedCredentialEnvelope(encrypted.ciphertext(), encrypted.iv(), encrypted.keyVersion()),
                    """
                    {"host":"direct.reporting.test","port":5434,"database":"reporting","sslMode":"VERIFY_FULL"}
                    """, "{}", TenantIsolationMode.DATABASE_POLICY, 71L, NOW)
                    .submit(72L, NOW.plusSeconds(1)).approve(73L, NOW.plusSeconds(2));
            insertSource(jdbc, tenant, 801L, version.versionId());
            insertVersion(jdbc, version);
        }
        var deployment = directory.resolve("legacy-sources.json");
        Files.writeString(deployment, """
                {"sources":{"reporting":{"databaseType":"POSTGRESQL","host":"named.reporting.test","port":5432,
                 "database":"reporting","sslMode":"VERIFY_FULL","usernameVariable":"FIXTURE_JDBC_USER","passwordVariable":"FIXTURE_JDBC_PASSWORD"}},
                 "keyVariables":{"fixture-v1":"FIXTURE_JDBC_KEY"}}
                """);
        Map<String, String> env = new HashMap<>();
        env.put("SAASFORGE_EXCHANGE_JDBC_LEGACY_INVENTORY", deployment.toString());
        env.put("FIXTURE_JDBC_USER", "legacy-named-reader");
        env.put("FIXTURE_JDBC_PASSWORD", "fixture-named-secret");
        env.put("FIXTURE_JDBC_KEY", Base64.getEncoder().encodeToString(key));
        return env;
    }

    private static ExchangeDataSourceVersion legacy(Long versionId, Long sourceId, int version, String configRef) {
        return ExchangeDataSourceVersion.draft(versionId, sourceId, version, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, configRef, "{}", "{}", TenantIsolationMode.DATABASE_POLICY, 71L, NOW)
                .submit(72L, NOW.plusSeconds(1)).approve(73L, NOW.plusSeconds(2));
    }

    static void insertSource(JdbcTemplate jdbc, MetadataOwner owner, Long id, Long current) {
        jdbc.update("""
                insert into exchange_data_source(id,app_id,metadata_scope,tenant_id,data_source_code,
                    current_published_version_id,created_at,updated_at)
                values (?,?,?,?,?,?,?,?)
                """, id, owner.appId(), owner.scope().name(), owner.tenantId(), "source-" + id, current,
                Timestamp.from(NOW), Timestamp.from(NOW));
    }

    static void insertVersion(JdbcTemplate jdbc, ExchangeDataSourceVersion version) {
        var audit = version.audit();
        jdbc.update("""
                insert into exchange_data_source_version(id,data_source_id,version_no,source,database_type,credential_mode,
                    config_ref,connection_config,resource_policy,tenant_isolation_mode,content_digest,status,created_by,
                    last_edited_by,submitted_by,approved_by,created_at,submitted_at,decided_at,archive_reason,
                    secret_ciphertext,secret_iv,secret_key_version)
                values (?,?,?,'ONLINE','POSTGRESQL',?,?,cast(? as jsonb),cast(? as jsonb),'DATABASE_POLICY',?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, version.versionId(), version.dataSourceId(), version.versionNo(), version.credentialMode().name(),
                version.configRef(), version.connectionConfigJson(), version.resourcePolicyJson(), version.contentDigest(),
                version.status().name(), audit.createdBy(), audit.lastEditedBy(), audit.submittedBy(), audit.approvedBy(),
                Timestamp.from(audit.createdAt()), audit.submittedAt() == null ? null : Timestamp.from(audit.submittedAt()),
                audit.decidedAt() == null ? null : Timestamp.from(audit.decidedAt()),
                version.archiveReason() == null ? null : version.archiveReason().name(),
                version.credentialEnvelope() == null ? null : version.credentialEnvelope().ciphertext(),
                version.credentialEnvelope() == null ? null : version.credentialEnvelope().iv(),
                version.credentialEnvelope() == null ? null : version.credentialEnvelope().keyVersion());
    }

    private static void insertFrozen(JdbcTemplate jdbc, JdbcConnectionPropertiesResolver resolver, MetadataOwner owner,
            ExchangeDataSourceVersion version, Long id) {
        var captured = resolver.capture(version, new SecretContext(version.dataSourceId(), version.versionId(), owner));
        jdbc.update("""
                insert into exchange_data_source_config_revision(id,app_id,data_source_id,data_source_version_id,
                    data_source_version_digest,metadata_scope,tenant_id,current_reference,connection_snapshot,configuration_identity_digest,
                    secret_ciphertext,secret_iv,secret_key_version,created_by,created_at)
                values (?,?,?,?,?,?,?,false,cast(? as jsonb),?,?,?,?,71,?)
                """, id, owner.appId(), version.dataSourceId(), version.versionId(), version.contentDigest(), owner.scope().name(),
                owner.tenantId(), captured.connectionSnapshotJson(), captured.configurationIdentityDigest(),
                captured.secret().ciphertext(), captured.secret().iv(), captured.secret().keyVersion(), Timestamp.from(NOW));
    }
}
