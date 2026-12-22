package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.adapter.datasource.CurrentApplicationPostgresConnectionProperties;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.adapter.crypto.AesGcmExchangeSecretCipher;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.EncryptedSecret;
import io.saasforge.dataexchange.application.port.ExchangeSecretCipher;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.SecretPlaintext;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcConnectionPropertiesResolverTest {

    private static final Instant NOW = Instant.parse("2026-07-15T06:00:00Z");
    private static final String KEY_VERSION = "key-2026-07";

    @Test
    void resolvesOnlyNamedConfigReferenceAndClampsResourceLimits() throws Exception {
        DataExchangeProperties properties = properties();
        DataExchangeProperties.Source source = new DataExchangeProperties.Source();
        source.setHost("localhost");
        source.setPort(5432);
        source.setDatabase("reporting");
        source.setSslMode("VERIFY_FULL");
        source.setUsername("config-user");
        source.setPassword("config-password".toCharArray());
        properties.getSources().put("reporting-hk", source);
        JdbcConnectionPropertiesResolver resolver = new JdbcConnectionPropertiesResolver(
                new tools.jackson.databind.json.JsonMapper(),
                properties,
                rejectingCipher()
        );

        try (ResolvedJdbcConnectionProperties resolved = resolver.resolve(
                publishedConfigVersion(
                        "saasforge.data-exchange.sources.reporting-hk",
                        "{}",
                        "{\"maxPoolSize\":99,\"connectionTimeout\":99999,"
                                + "\"statementTimeout\":99999,\"lockTimeout\":99999,\"fetchSize\":99999}"
                ),
                new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.tenant(11L, 301L))
        )) {
            assertTrue("jdbc:postgresql://localhost:5432/reporting?sslmode=verify-full"
                    .equals(resolved.jdbcUrl()));
            assertTrue("config-user".equals(resolved.username()));
            assertEquals(4, resolved.limits().maxPoolSize());
            assertEquals(2_000, resolved.limits().connectionTimeoutMillis());
            assertEquals(3_000, resolved.limits().statementTimeoutMillis());
            assertEquals(1_000, resolved.limits().lockTimeoutMillis());
            assertEquals(500, resolved.limits().fetchSize());
            assertFalse(resolved.toString().contains("config-password"));
            assertFalse(resolved.toString().contains(resolved.jdbcUrl()));

            char[] firstPassword = resolved.passwordCopy();
            char[] secondPassword = resolved.passwordCopy();
            firstPassword[0] = 'X';
            assertFalse(firstPassword[0] == secondPassword[0]);
            Arrays.fill(firstPassword, '\0');
            Arrays.fill(secondPassword, '\0');
        }

        properties.close();
        assertThrows(IllegalStateException.class, source::passwordCopy);
        assertTrue(allZero(passwordField(source)));
    }

    @Test
    void resolvesCurrentConfigReferenceFromApplicationDataSource() {
        DataExchangeProperties properties = properties();
        CurrentApplicationPostgresConnectionProperties current = new CurrentApplicationPostgresConnectionProperties(
                "jdbc:postgresql://app-db.internal:15432/saasforge?sslmode=disable",
                "app-user",
                "app-password".toCharArray()
        );
        JdbcConnectionPropertiesResolver resolver = new JdbcConnectionPropertiesResolver(
                new tools.jackson.databind.json.JsonMapper(),
                properties,
                rejectingCipher(),
                current
        );

        try (ResolvedJdbcConnectionProperties resolved = resolver.resolve(
                publishedConfigVersion(
                        "saasforge.data-exchange.sources.current",
                        "{}",
                        "{\"maxPoolSize\":99,\"connectionTimeout\":99999,"
                                + "\"statementTimeout\":99999,\"lockTimeout\":99999,\"fetchSize\":99999}"
                ),
                new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.tenant(11L, 301L))
        )) {
            assertEquals("jdbc:postgresql://app-db.internal:15432/saasforge?sslmode=disable", resolved.jdbcUrl());
            assertEquals("app-user", resolved.username());
            assertEquals(4, resolved.limits().maxPoolSize());
            assertEquals(2_000, resolved.limits().connectionTimeoutMillis());
            char[] password = resolved.passwordCopy();
            try {
                assertTrue(Arrays.equals("app-password".toCharArray(), password));
            } finally {
                Arrays.fill(password, '\0');
            }
        }

        current.close();
    }

    @Test
    void currentAlwaysUsesTheApplicationDataSourceEvenWithAnOldOverride() {
        DataExchangeProperties properties = properties();
        DataExchangeProperties.Source source = new DataExchangeProperties.Source();
        source.setHost("configured-current.internal");
        source.setPort(6543);
        source.setDatabase("configured");
        source.setSslMode("VERIFY_FULL");
        source.setUsername("configured-user");
        source.setPassword("configured-password".toCharArray());
        properties.getSources().put("current", source);
        CurrentApplicationPostgresConnectionProperties current = new CurrentApplicationPostgresConnectionProperties(
                "jdbc:postgresql://app-db.internal:15432/saasforge?sslmode=disable",
                "app-user",
                "app-password".toCharArray()
        );
        JdbcConnectionPropertiesResolver resolver = new JdbcConnectionPropertiesResolver(
                new tools.jackson.databind.json.JsonMapper(),
                properties,
                rejectingCipher(),
                current,
                false
        );

        var version = publishedConfigVersion("saasforge.data-exchange.sources.current", "{}", "{}");
        var context = new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.tenant(11L, 301L));
        try (ResolvedJdbcConnectionProperties resolved = resolver.resolve(version, context)) {
            assertEquals("jdbc:postgresql://app-db.internal:15432/saasforge?sslmode=disable", resolved.jdbcUrl());
            assertEquals("app-user", resolved.username());
        }
        var withoutMainDataSource = new JdbcConnectionPropertiesResolver(new tools.jackson.databind.json.JsonMapper(),
                properties, rejectingCipher(), null, false);
        assertThrows(ExchangeDataSourceConfigurationException.class, () -> withoutMainDataSource.resolve(version, context));
        current.close();
    }

    @Test
    void currentSnapshotStoresAReferenceAndUsesRotatedBootstrapCredentials() {
        var version = publishedConfigVersion("saasforge.data-exchange.sources.current", "{}", "{}");
        var context = new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.tenant(11L, 301L));
        var json = new tools.jackson.databind.json.JsonMapper();
        String url = "jdbc:postgresql://localhost:5432/saasforge";
        try (var original = new CurrentApplicationPostgresConnectionProperties(url, "service-user", "first".toCharArray());
             var rotated = new CurrentApplicationPostgresConnectionProperties(url, "service-user", "rotated".toCharArray());
             var other = new CurrentApplicationPostgresConnectionProperties(url + "_other", "service-user", "rotated".toCharArray())) {
            var resolver = new JdbcConnectionPropertiesResolver(json, properties(), rejectingCipher(), original, false);
            var captured = resolver.capture(version, context);
            assertTrue(captured.currentReference());
            assertNull(captured.secret());
            assertEquals(version.configRef(), json.readTree(captured.connectionSnapshotJson()).path("configRef").asText());
            assertFalse(captured.connectionSnapshotJson().contains(url));

            var revision = new DataSourceConfigurationRevision(1L, 11L, 101L, 201L, version.contentDigest(),
                    MetadataScope.TENANT, 301L, true, captured.connectionSnapshotJson(),
                    captured.configurationIdentityDigest(), null, 9L, NOW, null);
            var restarted = new JdbcConnectionPropertiesResolver(json, properties(), rejectingCipher(), rotated, false);
            try (var resolved = restarted.resolveBound(version, context, revision)) {
                assertEquals(url, resolved.jdbcUrl());
                assertTrue(Arrays.equals("rotated".toCharArray(), resolved.passwordCopy()));
            }
            var moved = new JdbcConnectionPropertiesResolver(json, properties(), rejectingCipher(), other, false);
            assertThrows(io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionException.class,
                    () -> moved.verifySnapshot(version, context, revision));
        }
    }

    @Test
    void historicalCurrentSnapshotKeepsItsOriginalDigestWithoutASecret() {
        var version = publishedConfigVersion("saasforge.data-exchange.sources.current", "{}", "{}");
        var owner = io.saasforge.metadata.MetadataOwner.tenant(11L, 301L);
        var context = new SecretContext(101L, 201L, owner);
        String url = "jdbc:postgresql://localhost:5432/saasforge";
        String snapshot = io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer.canonicalObject("""
                {"jdbcUrl":"jdbc:postgresql://localhost:5432/saasforge", "maxPoolSize":10,
                 "connectionTimeoutMillis":30000, "statementTimeoutMillis":30000, "lockTimeoutMillis":5000,
                 "fetchSize":1000}
                """, "connectionSnapshot");
        String digest = io.saasforge.dataexchange.domain.common.ExchangeContentDigest.sha256(snapshot, "service-user");
        var revision = new DataSourceConfigurationRevision(1L, 11L, 101L, 201L, version.contentDigest(),
                owner.scope(), owner.tenantId(), true, snapshot, digest, null, 9L, NOW, null);
        try (var current = new CurrentApplicationPostgresConnectionProperties(url, "service-user", "rotated".toCharArray())) {
            var resolver = new JdbcConnectionPropertiesResolver(new tools.jackson.databind.json.JsonMapper(),
                    new DataExchangeProperties(), rejectingCipher(), current, false);
            try (var resolved = resolver.resolveBound(version, context, revision)) {
                assertTrue(Arrays.equals("rotated".toCharArray(), resolved.passwordCopy()));
            }
        }
    }

    @Test
    void decryptsDatabaseEnvelopeAndPercentEncodesDatabasePath() {
        DataExchangeProperties properties = properties();
        byte[] key = key();
        SecretContext context = new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.tenant(11L, 301L));
        try (AesGcmExchangeSecretCipher cipher = new AesGcmExchangeSecretCipher(
                Map.of(KEY_VERSION, key),
                KEY_VERSION,
                new SecureRandom()
        ); SecretPlaintext plaintext = new SecretPlaintext(
                "encrypted-user",
                "encrypted-password".toCharArray(),
                Map.of()
        )) {
            EncryptedSecret encrypted = cipher.encrypt(plaintext, context);
            ExchangeDataSourceVersion version = publishedEncryptedVersion(
                    encrypted,
                    "{\"host\":\"db.internal\",\"port\":5432,"
                            + "\"database\":\"tenant db/one?sslmode=disable\",\"sslMode\":\"REQUIRE\"}",
                    "{\"maxPoolSize\":2,\"connectionTimeout\":1000,"
                            + "\"statementTimeout\":2000,\"lockTimeout\":500,\"fetchSize\":100}"
            );
            JdbcConnectionPropertiesResolver resolver = new JdbcConnectionPropertiesResolver(
                    new tools.jackson.databind.json.JsonMapper(),
                    properties,
                    cipher
            );

            try (ResolvedJdbcConnectionProperties resolved = resolver.resolve(version, context)) {
                assertTrue(
                        "jdbc:postgresql://db.internal:5432/tenant%20db%2Fone%3Fsslmode%3Ddisable?sslmode=require"
                                .equals(resolved.jdbcUrl())
                );
                assertTrue("encrypted-user".equals(resolved.username()));
                char[] password = resolved.passwordCopy();
                try {
                    assertTrue(Arrays.equals("encrypted-password".toCharArray(), password));
                } finally {
                    Arrays.fill(password, '\0');
                }
            }
        }
        Arrays.fill(key, (byte) 0);
    }

    @Test
    void rejectsUntrustedReferencesIncompleteConnectionAndArbitrarySecretProperties() {
        DataExchangeProperties properties = properties();
        JdbcConnectionPropertiesResolver resolver = new JdbcConnectionPropertiesResolver(
                new tools.jackson.databind.json.JsonMapper(),
                properties,
                rejectingCipher()
        );

        assertThrows(ExchangeDataSourceConfigurationException.class, () -> resolver.resolve(
                publishedConfigVersion("jdbc:postgresql://attacker/db", "{}", "{}"),
                new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.tenant(11L, 301L))
        ));
        assertThrows(ExchangeDataSourceConfigurationException.class, () -> resolver.resolve(
                publishedConfigVersion("saasforge.data-exchange.sources.missing", "{}", "{}"),
                new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.tenant(11L, 301L))
        ));

        byte[] key = key();
        SecretContext context = new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.tenant(11L, 301L));
        try (AesGcmExchangeSecretCipher cipher = new AesGcmExchangeSecretCipher(
                Map.of(KEY_VERSION, key),
                KEY_VERSION,
                new SecureRandom()
        ); SecretPlaintext plaintext = new SecretPlaintext(
                "encrypted-user",
                "encrypted-password".toCharArray(),
                Map.of("socketFactory", "attacker.Factory")
        )) {
            EncryptedSecret encrypted = cipher.encrypt(plaintext, context);
            JdbcConnectionPropertiesResolver encryptedResolver = new JdbcConnectionPropertiesResolver(
                    new tools.jackson.databind.json.JsonMapper(),
                    properties,
                    cipher
            );
            assertThrows(ExchangeDataSourceConfigurationException.class, () -> encryptedResolver.resolve(
                    publishedEncryptedVersion(
                            encrypted,
                            "{\"host\":\"localhost\",\"database\":\"reporting\",\"sslMode\":\"DISABLE\"}",
                            "{}"
                    ),
                    context
            ));
            assertThrows(ExchangeDataSourceConfigurationException.class, () -> encryptedResolver.resolve(
                    publishedEncryptedVersion(
                            encrypted,
                            "{\"host\":\"bad/host?x=y\",\"port\":5432,"
                                    + "\"database\":\"reporting\",\"sslMode\":\"DISABLE\"}",
                            "{}"
                    ),
                    context
            ));
        }
        Arrays.fill(key, (byte) 0);
    }

    @Test
    void rejectsInvalidSystemBoundsBeforeResolvingCredentials() {
        DataExchangeProperties properties = properties();
        properties.getLimits().setConnectionTimeoutMillis(249);

        assertThrows(IllegalArgumentException.class, () -> new JdbcConnectionPropertiesResolver(
                new tools.jackson.databind.json.JsonMapper(),
                properties,
                rejectingCipher()
        ));
    }

    @Test
    void resolvesMysqlAndClickHouseEncryptedConnections() {
        SecretContext context = new SecretContext(101L, 201L,
                io.saasforge.metadata.MetadataOwner.tenant(11L, 301L));
        try (AesGcmExchangeSecretCipher cipher = new AesGcmExchangeSecretCipher(
                Map.of(KEY_VERSION, key()), KEY_VERSION, new SecureRandom());
             SecretPlaintext plaintext = new SecretPlaintext("reader", "test-secret".toCharArray(), Map.of())) {
            EncryptedSecret encrypted = cipher.encrypt(plaintext, context);
            JdbcConnectionPropertiesResolver resolver = new JdbcConnectionPropertiesResolver(
                    new tools.jackson.databind.json.JsonMapper(), properties(), cipher);
            for (String type : new String[]{"MYSQL", "CLICKHOUSE"}) {
                ExchangeDataSourceVersion version = ExchangeDataSourceVersion.draft(
                        201L, 101L, 1, ExchangeConfigSource.ONLINE, type, CredentialMode.ENCRYPTED_DB,
                        null, new EncryptedCredentialEnvelope(encrypted.ciphertext(), encrypted.iv(), encrypted.keyVersion()),
                        "{\"host\":\"localhost\",\"port\":3306,\"database\":\"reporting\",\"sslMode\":\"DISABLE\"}",
                        "{}", TenantIsolationMode.SQL_GUARD, 701L, NOW);
                try (ResolvedJdbcConnectionProperties resolved = resolver.resolve(version, context)) {
                    assertTrue(resolved.jdbcUrl().startsWith(type.equals("MYSQL")
                            ? "jdbc:mysql://localhost:3306/reporting?" : "jdbc:clickhouse:http://localhost:3306/reporting?"));
                    assertEquals("reader", resolved.username());
                }
            }
        }
    }

    private DataExchangeProperties properties() {
        DataExchangeProperties properties = new DataExchangeProperties();
        properties.getLimits().setMaxPoolSize(4);
        properties.getLimits().setConnectionTimeoutMillis(2_000);
        properties.getLimits().setStatementTimeoutMillis(3_000);
        properties.getLimits().setLockTimeoutMillis(1_000);
        properties.getLimits().setFetchSize(500);
        return properties;
    }

    private ExchangeSecretCipher rejectingCipher() {
        return new ExchangeSecretCipher() {
            @Override
            public EncryptedSecret encrypt(SecretPlaintext plaintext, SecretContext context) {
                throw new AssertionError("cipher must not be used for CONFIG_REF");
            }

            @Override
            public SecretPlaintext decrypt(EncryptedSecret encryptedSecret, SecretContext context) {
                throw new AssertionError("cipher must not be used for CONFIG_REF");
            }

            @Override
            public void close() {
            }
        };
    }

    private ExchangeDataSourceVersion publishedConfigVersion(
            String configRef,
            String connectionConfig,
            String resourcePolicy
    ) {
        return publish(ExchangeDataSourceVersion.draft(
                201L,
                101L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                configRef,
                connectionConfig,
                resourcePolicy,
                TenantIsolationMode.DATABASE_POLICY,
                701L,
                NOW
        ));
    }

    private ExchangeDataSourceVersion publishedEncryptedVersion(
            EncryptedSecret encrypted,
            String connectionConfig,
            String resourcePolicy
    ) {
        return publish(ExchangeDataSourceVersion.draft(
                201L,
                101L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.ENCRYPTED_DB,
                null,
                new EncryptedCredentialEnvelope(
                        encrypted.ciphertext(),
                        encrypted.iv(),
                        encrypted.keyVersion()
                ),
                connectionConfig,
                resourcePolicy,
                TenantIsolationMode.DATABASE_POLICY,
                701L,
                NOW
        ));
    }

    private ExchangeDataSourceVersion publish(ExchangeDataSourceVersion draft) {
        return draft.submit(702L, NOW.plusSeconds(1)).approve(703L, NOW.plusSeconds(2));
    }

    private byte[] key() {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) 29);
        return key;
    }

    private char[] passwordField(DataExchangeProperties.Source source) throws Exception {
        Field field = DataExchangeProperties.Source.class.getDeclaredField("password");
        field.setAccessible(true);
        return (char[]) field.get(source);
    }

    private boolean allZero(char[] value) {
        for (char element : value) {
            if (element != '\0') {
                return false;
            }
        }
        return true;
    }
}
