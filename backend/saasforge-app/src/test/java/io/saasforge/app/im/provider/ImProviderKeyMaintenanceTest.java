package io.saasforge.app.im.provider;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.app.im.security.JdbcImScopeAuthority;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.im.core.ImScope;
import io.saasforge.security.crypto.EncryptedCredential;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class ImProviderKeyMaintenanceTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final ImScope SCOPE = new ImScope(111L, 222L);
    private static final ImScope OTHER_APP = new ImScope(111L, 333L);
    private static final ImScope OTHER_TENANT = new ImScope(444L, 222L);
    private static final Map<String, byte[]> KEYS = Map.of("old", HexFormat.of().parseHex("11".repeat(32)),
            "active", HexFormat.of().parseHex("22".repeat(32)));
    private static final Timestamp STORED_AT = Timestamp.from(Instant.parse("2026-11-29T10:00:00Z"));
    private static final KeyringCredentialCipher OLD = new KeyringCredentialCipher(KEYS, "old");
    private static final KeyringCredentialCipher ACTIVE = new KeyringCredentialCipher(KEYS, "active");
    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void schema() {
        dataSource = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc.update("insert into sys_app (id, app_code, app_name, app_type, status, created_at, updated_at) "
                        + "values (?, ?, ?, 'BUSINESS', 'ACTIVE', now(), now()), (?, ?, ?, 'BUSINESS', 'ACTIVE', now(), now())",
                SCOPE.sourceAppId(), "app-" + SCOPE.sourceAppId(), "App " + SCOPE.sourceAppId(),
                OTHER_APP.sourceAppId(), "app-" + OTHER_APP.sourceAppId(), "App " + OTHER_APP.sourceAppId());
        jdbc.update("insert into sys_tenant (id, tenant_code, tenant_name, tenant_type, status, isolation_mode, created_at, updated_at) "
                        + "values (?, ?, ?, 'ORGANIZATION', 'ACTIVE', 'SHARED_SCHEMA', now(), now()), "
                        + "(?, ?, ?, 'ORGANIZATION', 'ACTIVE', 'SHARED_SCHEMA', now(), now())",
                SCOPE.tenantId(), "tenant-" + SCOPE.tenantId(), "Tenant " + SCOPE.tenantId(),
                OTHER_TENANT.tenantId(), "tenant-" + OTHER_TENANT.tenantId(), "Tenant " + OTHER_TENANT.tenantId());
        jdbc.update("insert into sys_tenant_app (id, tenant_id, app_id, status, enabled_at, disabled_at, created_at, updated_at) "
                        + "values (?, ?, ?, 'ACTIVE', now(), null, now(), now()), (?, ?, ?, 'DISABLED', now(), now(), now(), now())",
                911L, SCOPE.tenantId(), SCOPE.sourceAppId(), 912L, OTHER_TENANT.tenantId(), OTHER_APP.sourceAppId());
    }

    @BeforeEach
    void clearTables() {
        jdbc.execute("truncate table im_provider_reply_address");
    }

    @Test
    void discoversPersistedReplyAddressesForActiveIamScopesAndPreservesRoutingFacts() {
        for (ImScope scope : Set.of(SCOPE, OTHER_APP, OTHER_TENANT)) {
            insertAddress(scope, 901L);
        }
        maintenance().rewrapReplyAddresses();

        for (ImScope untouched : Set.of(OTHER_APP, OTHER_TENANT)) {
            assertThat(address(untouched, 901L)).containsEntry("address_key_version", "old");
        }
        var address = address(SCOPE, 901L);
        assertThat(address).containsEntry("address_key_version", "active").containsEntry("channel_id", 801L)
                .containsEntry("group_id", "group-fixture").containsEntry("received_at", STORED_AT);
        var material = new EncryptedCredential((String) address.get("address_ciphertext"),
                (String) address.get("address_nonce"), (String) address.get("address_key_version"));
        assertThat(new String(ACTIVE.decrypt(credentialScope(SCOPE), 901L, 1, ImProviderStore.ADDRESS,
                CredentialPurpose.LONG_TERM, material), UTF_8)).isEqualTo("reply fixture");

        maintenance().rewrapReplyAddresses();
        assertThat(address(SCOPE, 901L)).isEqualTo(address);
    }

    @Test
    void skipsContendedRowsAndProcessesLaterRowsOnTheNextPass() throws Exception {
        insertAddress(SCOPE, 901L);
        insertAddress(SCOPE, 902L);
        try (var connection = dataSource.getConnection(); var query = connection.prepareStatement("""
                select input_message_id from im_provider_reply_address
                  where tenant_id=? and source_app_id=? and input_message_id=901 for update
                """)) {
            connection.setAutoCommit(false);
            query.setLong(1, SCOPE.tenantId());
            query.setLong(2, SCOPE.sourceAppId());
            query.executeQuery().close();
            maintenance().rewrapReplyAddresses();
            assertThat(address(SCOPE, 901L)).containsEntry("address_key_version", "old");
            assertThat(address(SCOPE, 902L)).containsEntry("address_key_version", "active");
            connection.rollback();
        }
        maintenance().rewrapReplyAddresses();
        assertThat(address(SCOPE, 901L)).containsEntry("address_key_version", "active");
    }

    @Test
    void boundsWorkToOneBatchPerPass() {
        for (long id = 901; id < 941; id++) {
            insertAddress(SCOPE, id);
        }
        maintenance().rewrapReplyAddresses();
        assertThat(jdbc.queryForObject("select count(*) from im_provider_reply_address where address_key_version='old'", Long.class))
                .isBetween(1L, 39L);
        maintenance().rewrapReplyAddresses();
        assertThat(jdbc.queryForObject("select count(*) from im_provider_reply_address where address_key_version='old'", Long.class))
                .isZero();
    }

    private static ImProviderKeyMaintenance maintenance() {
        return new ImProviderKeyMaintenance(jdbc, ACTIVE, new ImApplicationPolicy(new JdbcImScopeAuthority(jdbc)::isActive),
                new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    }

    private static void insertAddress(ImScope scope, long id) {
        var secret = OLD.encrypt(credentialScope(scope), id, 1, ImProviderStore.ADDRESS,
                CredentialPurpose.LONG_TERM, "reply fixture".getBytes(UTF_8));
        jdbc.update("""
                insert into im_provider_reply_address (tenant_id,source_app_id,input_message_id,channel_id,group_id,
                    address_ciphertext,address_nonce,address_key_version,received_at)
                values (?,?,?,801,'group-fixture',?,?,?,?)
                """, scope.tenantId(), scope.sourceAppId(), id, secret.ciphertext(), secret.nonce(), secret.keyVersion(), STORED_AT);
    }

    private static CredentialScope credentialScope(ImScope scope) {
        return new CredentialScope(scope.sourceAppId(), scope.tenantId());
    }

    private static Map<String, Object> address(ImScope scope, long id) {
        return jdbc.queryForMap("select * from im_provider_reply_address where tenant_id=? and source_app_id=? and input_message_id=?",
                scope.tenantId(), scope.sourceAppId(), id);
    }

}
