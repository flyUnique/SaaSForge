package io.saasforge.dataexchange.adapter.datasource.jdbc;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.adapter.crypto.AesGcmExchangeSecretCipher;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers(disabledWithoutDocker = true)
class BoundPostgresConnectionTest {

    private static final Instant NOW = Instant.parse("2026-09-22T05:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private DataExchangeProperties properties;
    private AesGcmExchangeSecretCipher cipher;
    private JdbcDataSourceConnectionFactory factory;
    private DataSourceConfigurationRevisionService revisionService;
    private ExchangeDataSourceVersion version;

    @BeforeEach
    void setUp() {
        properties = new DataExchangeProperties();
        DataExchangeProperties.Source source = new DataExchangeProperties.Source();
        source.setHost(POSTGRES.getHost());
        source.setPort(POSTGRES.getFirstMappedPort());
        source.setDatabase(POSTGRES.getDatabaseName());
        source.setSslMode("DISABLE");
        source.setUsername(POSTGRES.getUsername());
        source.setPassword(POSTGRES.getPassword().toCharArray());
        properties.getSources().put("reporting-main", source);
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) 23);
        cipher = new AesGcmExchangeSecretCipher(Map.of("key-1", key), "key-1", new SecureRandom());
        Arrays.fill(key, (byte) 0);

        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        version = publishedVersion();
        ExchangeDataSource dataSource = ExchangeDataSource.create(101L, 11L, "reporting", MetadataScope.TENANT, 7L, NOW.minusSeconds(10)).publish(version.versionId(), NOW.minusSeconds(5));
        when(dataSources.findVersion(11L, 7L, version.versionId())).thenReturn(Optional.of(version));
        when(dataSources.findForAcquisition(11L, 101L)).thenReturn(Optional.of(dataSource));
        when(dataSources.findVersionForAcquisition(11L, 101L, version.versionId(), version.contentDigest()))
                .thenReturn(Optional.of(version));
        InMemoryRevisionRepository revisions = new InMemoryRevisionRepository();
        JdbcConnectionPropertiesResolver resolver = new JdbcConnectionPropertiesResolver(
                new tools.jackson.databind.json.JsonMapper(), properties, cipher
        );
        revisionService = new DataSourceConfigurationRevisionService(
                dataSources, revisions, resolver, Clock.fixed(NOW, ZoneOffset.UTC)
        , org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class));
        factory = new JdbcDataSourceConnectionFactory(dataSources, revisions, resolver, properties);
    }

    @AfterEach
    void tearDown() {
        factory.close();
        cipher.close();
        properties.close();
    }

    @Test
    void unchangedConfigRefDoesNotFollowChangedDatabase() {
        Long revision = revisionService.capture(context(), version.versionId());
        properties.getSources().get("reporting-main").setDatabase("another_database");

        try (var lease = factory.openBound(context(), version.versionId(), revision)) {
            assertThat(lease.connection().getCatalog()).isEqualTo(POSTGRES.getDatabaseName());
        } catch (java.sql.SQLException exception) {
            throw new AssertionError(exception);
        }
    }

    private static ExchangeDataSourceVersion publishedVersion() {
        ExchangeDataSourceVersion draft = ExchangeDataSourceVersion.draft(
                201L, 101L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL", CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.reporting-main", "{}", "{}",
                TenantIsolationMode.DATABASE_POLICY, 31L, NOW.minusSeconds(4)
        );
        return draft.submit(32L, NOW.minusSeconds(3)).approve(33L, NOW.minusSeconds(2));
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "INTERNAL", "Tenant 7", 1L),
                new AppContext(11L, "app-11", "App 11", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of("platform-admin"), Set.of(ExchangePermissionCodes.DATA_SOURCE_UPDATE),
                List.of(), "trace-bound"
        );
    }

    private static final class InMemoryRevisionRepository implements DataSourceConfigurationRevisionRepository {
        private final Map<String, DataSourceConfigurationRevision> values = new ConcurrentHashMap<>();

        @Override
        public Optional<DataSourceConfigurationRevision> findLatestOwned(
                io.saasforge.metadata.installation.NativeMetadataOwner owner, Long versionId) {
            return values.values().stream().filter(value -> value.appId().equals(owner.appId())
                    && java.util.Objects.equals(value.tenantId(), owner.tenantId()) && value.dataSourceVersionId().equals(versionId))
                    .max(java.util.Comparator.comparing(DataSourceConfigurationRevision::createdAt).thenComparing(DataSourceConfigurationRevision::id));
        }

        @Override
        public void save(DataSourceConfigurationRevision revision) {
            values.put(key(revision.appId(), revision.id()), revision);
        }

        @Override
        public Optional<DataSourceConfigurationRevision> find(Long appId, Long revisionId) {
            return Optional.ofNullable(values.get(key(appId, revisionId)));
        }

        @Override
        public Optional<DataSourceConfigurationRevision> lock(Long appId,Long operationTenantId,Long revisionId) {
            return find(appId,revisionId);
        }

        @Override
        public Optional<DataSourceConfigurationRevision> lockOwned(
                io.saasforge.metadata.installation.NativeMetadataOwner owner, Long revisionId) {
            return find(owner.appId(), revisionId).filter(value -> java.util.Objects.equals(value.tenantId(), owner.tenantId()));
        }

        @Override
        public boolean revoke(Long appId, Long revisionId, Instant revokedAt) {
            String key = key(appId, revisionId);
            return values.computeIfPresent(key, (ignored, revision) -> revision.revoke(revokedAt)) != null;
        }

        private static String key(Long appId, Long id) {
            return appId + ":" + id;
        }
    }
}
