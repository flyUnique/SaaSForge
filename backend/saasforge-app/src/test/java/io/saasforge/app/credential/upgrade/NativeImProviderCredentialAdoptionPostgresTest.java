package io.saasforge.app.credential.upgrade;

import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.security.crypto.EncryptedCredential;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class NativeImProviderCredentialAdoptionPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    private static final String EXECUTION = "credential-adoption:native-im-fixture";
    private static final String LEGACY_VERSION = "legacy-test";
    private static final String ACTIVE_VERSION = "active-test";
    private static final String CHANNEL_FACTS = """
            select tenant_id,source_app_id,channel_id,provider_code,transport_mode,account_id,settings,allowed_groups,
                   secret_generation,created_by,updated_by,created_at,updated_at
            from im_provider_channel order by channel_id
            """;

    @Test
    void migratesExactAppTenantSlotsAtomicallyAndLeavesChannelFactsIntact() throws Exception {
        verifyMigration(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
    }

    static void verifyMigration(DriverManagerDataSource database) throws Exception {
        var jdbc = new JdbcTemplate(database);
        Flyway.configure().dataSource(database).locations("classpath:db/migration")
                .target("20261129094547").load().migrate();
        PlatformSchemaFixture.seedScope(database, 2L, 2L);
        var first = new CredentialScope(1L, 1L);
        var second = new CredentialScope(2L, 2L);
        byte[] oldKey = new byte[32];
        byte[] newKey = new byte[32];
        Arrays.fill(newKey, (byte) 1);
        var oldCipher = new KeyringCredentialCipher(Map.of(LEGACY_VERSION, oldKey), LEGACY_VERSION);
        var newCipher = new KeyringCredentialCipher(Map.of(ACTIVE_VERSION, newKey), ACTIVE_VERSION);
        var firstEnvelope = oldCipher.encrypt(first, 880L, 4, "IM_PROVIDER_CONFIG", CredentialPurpose.LONG_TERM,
                JSON.writeValueAsBytes(Map.of("botToken", "old-channel-one", "webhookSecret", "old-channel-hook")));
        var secondEnvelope = oldCipher.encrypt(second, 881L, 4, "IM_PROVIDER_CONFIG", CredentialPurpose.LONG_TERM,
                JSON.writeValueAsBytes(Map.of("botToken", "old-channel-two")));
        legacy(jdbc, first, 880L, "WEBHOOK", firstEnvelope);
        // The second envelope is valid ciphertext with different AAD. It must also roll back the first channel's adoption.
        legacy(jdbc, second, 881L, "POLLING", firstEnvelope);
        var channelFacts = jdbc.queryForList(CHANNEL_FACTS);
        Flyway.configure().dataSource(database).locations("classpath:db/migration").load().migrate();
        assertThat(jdbc.queryForObject("""
                select count(*) from pg_constraint where contype='f'
                    and connamespace=current_schema()::regnamespace
                """, Integer.class)).isZero();

        assertThatThrownBy(() -> jdbc.update("update im_provider_channel set secret_nonce=null where channel_id=880"))
                .isInstanceOf(DataIntegrityViolationException.class);
        var environment = Map.of("SAASFORGE_CREDENTIAL_UPGRADE_JDBC_URL", database.getUrl(),
                "SAASFORGE_CREDENTIAL_UPGRADE_USERNAME", database.getUsername(),
                "SAASFORGE_CREDENTIAL_UPGRADE_PASSWORD", database.getPassword(),
                "SAASFORGE_CREDENTIAL_UPGRADE_NEW_KEYS", JSON.writeValueAsString(Map.of(
                        LEGACY_VERSION, Base64.getEncoder().encodeToString(oldKey),
                        ACTIVE_VERSION, Base64.getEncoder().encodeToString(newKey))),
                "SAASFORGE_CREDENTIAL_UPGRADE_NEW_ACTIVE_VERSION", ACTIVE_VERSION);

        jdbc.update("""
                insert into im_provider_runtime (tenant_id,source_app_id,channel_id,lease_token,lease_until)
                values (2,2,881,'active-receiver',now()+interval '5 minutes')
                """);
        var active = run(environment);
        assertThat(active.exit()).isEqualTo(2);
        assertThat(active.output()).contains("SOURCE_NOT_QUIESCENT");
        assertThat(legacyCount(jdbc)).isEqualTo(2);
        assertThat(bindingCount(jdbc)).isZero();
        jdbc.update("""
                update im_provider_runtime set lease_token=null,lease_until=now()
                where tenant_id=2 and source_app_id=2 and channel_id=881
                """);

        var rejected = run(environment);
        assertThat(rejected.exit()).isEqualTo(2);
        assertThat(rejected.output()).contains("IM_PROVIDER_LEGACY_MATERIAL_INVALID").doesNotContain("old-channel");
        assertThat(legacyCount(jdbc)).isEqualTo(2);
        assertThat(bindingCount(jdbc)).isZero();
        jdbc.update("""
                update im_provider_channel set secret_ciphertext=?,secret_nonce=?,secret_key_version=?
                where tenant_id=2 and source_app_id=2 and channel_id=881
                """, secondEnvelope.ciphertext(), secondEnvelope.nonce(), secondEnvelope.keyVersion());

        var adopted = run(environment);
        assertThat(adopted.exit()).isZero();
        assertThat(adopted.output()).contains("\"affected\":2").doesNotContain("old-channel");
        assertThat(legacyCount(jdbc)).isZero();
        assertThat(bindingCount(jdbc)).isEqualTo(3);
        assertThat(jdbc.queryForList(CHANNEL_FACTS)).isEqualTo(channelFacts);
        assertThat(materials(jdbc, newCipher, first)).containsExactlyInAnyOrder("old-channel-one", "old-channel-hook");
        assertThat(materials(jdbc, newCipher, second)).containsExactly("old-channel-two");
        assertThat(jdbc.queryForObject("""
                select count(*) from credential_action where action_type='IMPORT' and actor_type='SYSTEM'
                    and actor_id is null and execution_reference=?
                """, Integer.class, EXECUTION)).isEqualTo(3);

        assertThatThrownBy(() -> jdbc.update("""
                insert into credential_binding
                select (jsonb_populate_record(null::credential_binding, to_jsonb(b) ||
                    jsonb_build_object('id', 987654, 'target_origin', 'https://example.invalid:443',
                        'target_identity', 'https://example.invalid:443'))).*
                from credential_binding b where b.consumer_type='IM_PROVIDER_CHANNEL'
                    and b.consumer_id=881 and b.status='ACTIVE'
                """)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_credential_active_im_provider_slot");
        jdbc.update("""
                update im_provider_channel set secret_ciphertext=?,secret_nonce=?,secret_key_version=?
                where tenant_id=2 and source_app_id=2 and channel_id=881
                """, secondEnvelope.ciphertext(), secondEnvelope.nonce(), secondEnvelope.keyVersion());
        var conflicting = run(environment);
        assertThat(conflicting.exit()).isEqualTo(2);
        assertThat(conflicting.output()).contains("IM_PROVIDER_LEGACY_BINDING_CONFLICT");
        assertThat(legacyCount(jdbc)).isEqualTo(1);
        assertThat(bindingCount(jdbc)).isEqualTo(3);
        jdbc.update("""
                update im_provider_channel set secret_ciphertext=null,secret_nonce=null,secret_key_version=null
                where tenant_id=2 and source_app_id=2 and channel_id=881
                """);

        var retried = run(environment);
        assertThat(retried.exit()).isZero();
        assertThat(retried.output()).contains("\"affected\":0", "\"reentry\":true");
        assertThat(bindingCount(jdbc)).isEqualTo(3);

        String originalSendUrl = "https://robot-region.yunzhijia.com/gateway/robot/send?token=private-fixture-query";
        var robotEnvelope = oldCipher.encrypt(first, 882L, 4, "IM_PROVIDER_CONFIG", CredentialPurpose.LONG_TERM,
                JSON.writeValueAsBytes(Map.of("send_url", originalSendUrl, "app_secret", "old-robot-secret")));
        legacy(jdbc, first, 882L, "yunzhijia", "WEBHOOK", Map.of("chat_id", "group-1"), robotEnvelope);

        var robotAdopted = run(environment);
        assertThat(robotAdopted.exit()).isZero();
        assertThat(robotAdopted.output()).contains("\"affected\":1").doesNotContain("private-fixture-query");
        assertThat(legacyCount(jdbc)).isZero();
        assertThat(JSON.readTree(jdbc.queryForObject("""
                select settings::text from im_provider_channel where tenant_id=1 and source_app_id=1 and channel_id=882
                """, String.class))).isEqualTo(JSON.valueToTree(Map.of(
                        "chat_id", "group-1", "send_origin", "https://robot-region.yunzhijia.com:443")));
        assertThat(jdbc.queryForObject("""
                select target_identity from credential_binding where consumer_owner_scope='TENANT'
                    and consumer_app_id=1 and consumer_tenant_id=1 and consumer_id=882
                    and consumer_type='IM_PROVIDER_CHANNEL' and use_purpose='IM_SEND_URL' and status='ACTIVE'
                """, String.class)).isEqualTo("https://robot-region.yunzhijia.com:443");
        assertThat(materials(jdbc, newCipher, first)).containsExactlyInAnyOrder(
                "old-channel-one", "old-channel-hook", originalSendUrl, "old-robot-secret");
    }

    private static int legacyCount(JdbcTemplate jdbc) {
        return jdbc.queryForObject("select count(*) from im_provider_channel where secret_ciphertext is not null", Integer.class);
    }

    private static int bindingCount(JdbcTemplate jdbc) {
        return jdbc.queryForObject("select count(*) from credential_binding where consumer_type='IM_PROVIDER_CHANNEL'", Integer.class);
    }

    private static List<String> materials(JdbcTemplate jdbc, KeyringCredentialCipher cipher, CredentialScope scope) {
        return jdbc.query("""
                select b.credential_id, s.material_version, s.ciphertext, s.nonce, s.key_version
                from credential_binding b join credential_secret s on s.credential_id=b.credential_id
                join credential r on r.id=b.credential_id
                where b.consumer_type='IM_PROVIDER_CHANNEL' and b.consumer_owner_scope='TENANT'
                  and b.consumer_app_id=? and b.consumer_tenant_id=?
                  and b.app_id=b.consumer_app_id and b.tenant_id=b.consumer_tenant_id
                  and b.authentication_scheme='API_KEY' and b.status='ACTIVE'
                  and b.bound_by_type='SYSTEM' and b.bound_by_id is null and b.bound_execution_reference=?
                  and r.created_by_type='SYSTEM' and r.created_by_id is null and r.created_execution_reference=?
                """, (row, index) -> {
            var envelope = new EncryptedCredential(row.getString(3), row.getString(4), row.getString(5));
            byte[] plaintext = cipher.decrypt(scope, row.getLong(1), row.getLong(2), "API_KEY", CredentialPurpose.LONG_TERM, envelope);
            try {
                return ((CredentialMaterial.ApiKey) new CredentialMaterialCodec(JSON).decode(CredentialKind.API_KEY, plaintext)).key();
            } finally {
                Arrays.fill(plaintext, (byte) 0);
            }
        }, scope.appId(), scope.tenantId(), EXECUTION, EXECUTION);
    }

    private static void legacy(JdbcTemplate jdbc, CredentialScope scope, long channelId, String mode, EncryptedCredential envelope) {
        legacy(jdbc, scope, channelId, "telegram", mode, Map.of("botUsername", "fixture"), envelope);
    }

    private static void legacy(JdbcTemplate jdbc, CredentialScope scope, long channelId, String provider,
            String mode, Map<String, String> settings, EncryptedCredential envelope) {
        jdbc.update("""
                insert into im_channel(id,tenant_id,source_app_id,public_key,type,status,definition_id,alias,
                    receiver_dedupe,created_by,updated_by,created_at,updated_at,version)
                values (?,?,?,?,'PROVIDER','ACTIVE',530,'main',false,701,702,now(),now(),4)
                """, channelId, scope.tenantId(), scope.appId(), "opaque-" + channelId);
        jdbc.update("""
                insert into im_provider_channel (tenant_id,source_app_id,channel_id,provider_code,transport_mode,account_id,
                    settings,allowed_groups,upstream_key,secret_ciphertext,secret_nonce,secret_key_version,secret_generation,
                    created_by,updated_by,created_at,updated_at)
                values (?,?,?,?,?,'same-account',?::jsonb,'["group-1"]',?,?,?,?,4,701,702,now(),now())
                """, scope.tenantId(), scope.appId(), channelId, provider, mode, JSON.writeValueAsString(settings),
                "WEBHOOK".equals(mode) ? null : "upstream-" + channelId, envelope.ciphertext(), envelope.nonce(), envelope.keyVersion());
    }

    private static Invocation run(Map<String, String> environment) {
        var bytes = new ByteArrayOutputStream();
        int code;
        try (var output = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            code = CredentialConsumerAdoptionMain.run(new String[]{"im-provider", "--execution-reference", EXECUTION,
                    "--maintenance-expires-at", Instant.now().plusSeconds(300).toString()}, environment::get, output);
        }
        return new Invocation(code, bytes.toString(StandardCharsets.UTF_8));
    }

    private record Invocation(int exit, String output) { }
}
