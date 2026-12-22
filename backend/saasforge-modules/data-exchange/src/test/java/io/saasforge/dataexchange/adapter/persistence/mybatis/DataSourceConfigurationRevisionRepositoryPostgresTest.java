package io.saasforge.dataexchange.adapter.persistence.mybatis;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.adapter.crypto.AesGcmExchangeSecretCipher;
import io.saasforge.dataexchange.adapter.datasource.CurrentApplicationPostgresConnectionProperties;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcConnectionPropertiesResolver;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourceAccessDeniedException;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionException;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.EncryptedSecret;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers(disabledWithoutDocker = true)
class DataSourceConfigurationRevisionRepositoryPostgresTest {

    private static final Instant CREATED_AT = Instant.parse("2026-09-22T05:00:00Z");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static SqlSessionFactory sessionFactory;
    private MybatisDataSourceConfigurationRevisionRepository repository;

    @BeforeAll
    static void createSchema() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    create table exchange_data_source (id bigint primary key, app_id bigint not null,
                        metadata_scope varchar(16) not null, tenant_id bigint, data_source_code varchar(200) not null, enabled boolean not null);
                    create table exchange_data_source_version (id bigint primary key, data_source_id bigint not null,
                        status varchar(32) not null, pinned_execution_allowed boolean not null,
                        content_digest varchar(64) not null default repeat('a',64));
                    create table exchange_data_source_tenant_grant (data_source_id bigint not null, tenant_id bigint not null)
                    """);
            statement.execute("""
                    create table exchange_data_source_config_revision (
                        id bigint primary key, app_id bigint not null, data_source_id bigint not null,
                        data_source_version_id bigint not null, data_source_version_digest varchar(64) not null,
                        metadata_scope varchar(16) not null, tenant_id bigint, current_reference boolean not null,
                        connection_snapshot jsonb not null, configuration_identity_digest varchar(64) not null,
                        secret_ciphertext text, secret_iv varchar(64),
                        secret_key_version varchar(64), created_by bigint not null,
                        created_at timestamptz not null, revoked_at timestamptz, legacy_import_reference varchar(200),
                        unique (app_id, id))
                    """);
        }
        PooledDataSource dataSource = new PooledDataSource(
                "org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()
        );
        Configuration configuration = new Configuration(new Environment(
                "test", new org.mybatis.spring.transaction.SpringManagedTransactionFactory(), dataSource
        ));
        configuration.addMapper(DataSourceConfigurationRevisionMapper.class);
        sessionFactory = new SqlSessionFactoryBuilder().build(configuration);
    }

    @BeforeEach
    void setUp() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("truncate table exchange_data_source_config_revision, exchange_data_source, exchange_data_source_version, exchange_data_source_tenant_grant");
        }
        SqlSessionTemplate template = new SqlSessionTemplate(sessionFactory);
        repository = new MybatisDataSourceConfigurationRevisionRepository(
                template.getMapper(DataSourceConfigurationRevisionMapper.class), true
        );
    }

    @Test
    void locksExactNativeConfigurationAndGrantBeforeFinalization() throws Exception {
        try (Connection connection=connection(); Statement statement=connection.createStatement()) {
            statement.execute("insert into exchange_data_source values(104,11,'APP',null,'granted',true)");
            statement.execute("insert into exchange_data_source_version values(204,104,'PUBLISHED',true)");
            statement.execute("insert into exchange_data_source_tenant_grant values(104,7)");
        }
        var revision=new DataSourceConfigurationRevision(304L,11L,104L,204L,"a".repeat(64),MetadataScope.APP,
                null,false,"{}","b".repeat(64),new EncryptedSecret("cipher","iv","key"),31L,CREATED_AT,null);
        repository.save(revision);
        assertThatThrownBy(() -> repository.lock(11L,7L,304L)).hasMessage("DATA_SOURCE_CONFIG_LOCK_REQUIRES_TRANSACTION");
        var transaction=new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(sessionFactory.getConfiguration().getEnvironment().getDataSource()));
        transaction.executeWithoutResult(status -> {
            assertThat(repository.lock(12L,7L,304L)).isEmpty();
            assertThat(repository.lock(11L,8L,304L)).isEmpty();
            assertThat(repository.lock(11L,7L,304L).map(DataSourceConfigurationRevision::id)).contains(304L);
            for (var sql: java.util.List.of(
                    "update exchange_data_source_config_revision set revoked_at=now() where id=304",
                    "update exchange_data_source set enabled=false where id=104",
                    "update exchange_data_source_version set status='RETIRED' where id=204",
                    "delete from exchange_data_source_tenant_grant where data_source_id=104 and tenant_id=7")) {
                try (Connection competing=connection(); Statement statement=competing.createStatement()) {
                    statement.execute("set lock_timeout='100ms'");
                    assertThatThrownBy(() -> statement.executeUpdate(sql)).isInstanceOf(java.sql.SQLException.class)
                            .satisfies(error -> assertThat(((java.sql.SQLException)error).getSQLState()).isEqualTo("55P03"));
                } catch (Exception error) { throw new IllegalStateException(error); }
            }
        });
        assertThat(repository.revoke(11L,304L,CREATED_AT.plusSeconds(1))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fixedRevisionDoesNotLockSourceParentWhileWaitingForPublicationVersion(boolean ownerLock) throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("insert into exchange_data_source values(104,11,'APP',null,'granted',true)");
            statement.execute("insert into exchange_data_source_version values(204,104,'PUBLISHED',true)");
            statement.execute("insert into exchange_data_source_tenant_grant values(104,7)");
        }
        repository.save(new DataSourceConfigurationRevision(304L, 11L, 104L, 204L, "a".repeat(64), MetadataScope.APP,
                null, false, "{}", "b".repeat(64), new EncryptedSecret("cipher", "iv", "key"), 31L, CREATED_AT, null));
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(sessionFactory.getConfiguration().getEnvironment().getDataSource()));
        try (var threads = Executors.newVirtualThreadPerTaskExecutor();
                var publisher = connection(); var observer = connection()) {
            publisher.setAutoCommit(false);
            try (var publication = publisher.createStatement(); var observation = observer.createStatement()) {
                publication.executeQuery("select id from exchange_data_source_version where id=204 for update").close();
                var publishedConnection = publication.executeQuery("select pg_backend_pid()");
                assertThat(publishedConnection.next()).isTrue();
                int publisherPid = publishedConnection.getInt(1);
                publishedConnection.close();
                var fixed = threads.submit(() -> transaction.execute(ignored -> ownerLock
                        ? repository.lockOwned(new NativeMetadataOwner(MetadataScope.APP, 11L, null), 304L)
                        : repository.lock(11L, 7L, 304L)));
                try {
                    assertThat(waitForBlockedRevision(observation, publisherPid)).isTrue();
                    // This is the next row a publication touches while holding the version.
                    assertThatCode(() -> publication.executeQuery(
                            "select id from exchange_data_source where id=104 for update nowait").close())
                            .as("publication can lock the parent while a fixed claim waits on its version")
                            .doesNotThrowAnyException();
                } finally {
                    publisher.rollback();
                }
                assertThat(fixed.get(5, TimeUnit.SECONDS)).map(DataSourceConfigurationRevision::id).contains(304L);
            }
        }
    }

    private static boolean waitForBlockedRevision(Statement observation, int publisherPid) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        do {
            try (var result = observation.executeQuery(
                    "select exists(select 1 from pg_stat_activity where " + publisherPid + " = any(pg_blocking_pids(pid)))")) {
                if (result.next() && result.getBoolean(1)) return true;
            }
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        return false;
    }

    @Test
    void candidateQuerySeparatesAppsTenantsGrantsAndRevocationWithoutReadingSecrets() throws Exception {
        try (Connection connection = connection(); Statement statement = connection.createStatement()) {
            statement.execute("""
                    insert into exchange_data_source values (101,11,'TENANT',7,'owned',true),
                        (102,11,'TENANT',8,'another-tenant',true),(103,12,'TENANT',7,'another-app',true),
                        (104,11,'APP',null,'granted',true),(105,11,'APP',null,'not-granted',true);
                    insert into exchange_data_source_version values (201,101,'PUBLISHED',true),(202,102,'PUBLISHED',true),
                        (203,103,'PUBLISHED',true),(204,104,'PUBLISHED',true),(205,105,'PUBLISHED',true);
                    insert into exchange_data_source_tenant_grant values (104,7)
                    """);
        }
        for (int index = 1; index <= 5; index++) {
            repository.save(new DataSourceConfigurationRevision(300L + index, index == 3 ? 12L : 11L,
                    100L + index, 200L + index, "a".repeat(64), index >= 4 ? MetadataScope.APP : MetadataScope.TENANT,
                    index >= 4 ? null : index == 2 ? 8L : 7L, false, "{}", "b".repeat(64),
                    new EncryptedSecret("cipher", "iv", "key"), 31L, CREATED_AT, null));
        }
        var mapper = new SqlSessionTemplate(sessionFactory).getMapper(DataSourceConfigurationRevisionMapper.class);
        var candidates = new MybatisDataSourceBindingCandidateRepository(mapper);
        assertThat(candidates.page(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP,11L,null),7L,0,20,""))
                .extracting(io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository.Candidate::configRevisionId)
                .containsExactly(304L);
        assertThat(candidates.page(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT,11L,8L),7L,0,20,""))
                .extracting(io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository.Candidate::configRevisionId)
                .containsExactly(302L);
        assertThat(candidates.page(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT,11L,7L),7L, 0, 20, ""))
                .extracting(io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository.Candidate::configRevisionId)
                .containsExactly(304L, 301L);
        repository.revoke(11L, 304L, CREATED_AT.plusSeconds(1));
        assertThat(candidates.page(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT,11L,7L),7L, 0, 20, "")).hasSize(1);
        assertThat(candidates.page(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT,12L,7L),7L, 0, 20, "")).hasSize(1);
    }

    @Test
    void persistsEncryptedSnapshotAndScopesReadsAndRevocationByApp() {
        DataSourceConfigurationRevision revision = new DataSourceConfigurationRevision(
                301L, 11L, 101L, 201L, "a".repeat(64),
                MetadataScope.TENANT, 7L, false,
                "{\"jdbcUrl\":\"jdbc:postgresql://db/reporting\"}", "b".repeat(64),
                new EncryptedSecret("ciphertext", "initial-vector", "key-1"),
                31L, CREATED_AT, null
        );

        repository.save(revision);

        assertThat(repository.find(11L, 301L)).hasValueSatisfying(stored -> {
            assertThat(stored.id()).isEqualTo(revision.id());
            assertThat(stored.appId()).isEqualTo(revision.appId());
            assertThat(stored.dataSourceVersionDigest()).isEqualTo(revision.dataSourceVersionDigest());
            assertThat(stored.currentReference()).isFalse();
            assertThat(stored.connectionSnapshotJson()).contains("jdbc:postgresql://db/reporting");
            assertThat(stored.secret().ciphertext()).isEqualTo("ciphertext");
            assertThat(stored.secret().iv()).isEqualTo("initial-vector");
            assertThat(stored.secret().keyVersion()).isEqualTo("key-1");
        });
        assertThat(repository.find(12L, 301L)).isEmpty();
        assertThat(repository.revoke(12L, 301L, CREATED_AT.plusSeconds(1))).isFalse();
        assertThat(repository.revoke(11L, 301L, CREATED_AT.plusSeconds(1))).isTrue();
        assertThat(repository.find(11L, 301L).orElseThrow().revokedAt())
                .isEqualTo(CREATED_AT.plusSeconds(1));
    }

    @ParameterizedTest
    @CsvSource({"current,false", "reporting-main,false", "current,true", "reporting-main,true"})
    void canonicalSnapshotSurvivesJsonbRoundTripAndOldDigestIsRejected(String sourceName, boolean legacy) throws Exception {
        String appJdbcUrl = "jdbc:postgresql://db.internal:5432/reporting?sslmode=disable";
        var json = new tools.jackson.databind.json.JsonMapper();
        try (DataExchangeProperties properties = new DataExchangeProperties();
             var current = new CurrentApplicationPostgresConnectionProperties(
                     appJdbcUrl, "report-user", "test-only-password".toCharArray());
             AesGcmExchangeSecretCipher cipher = new AesGcmExchangeSecretCipher(
                     Map.of("test-key", new byte[32]), "test-key", new SecureRandom())) {
            DataExchangeProperties.Source source = new DataExchangeProperties.Source();
            source.setHost("db.internal");
            source.setPort(5432);
            source.setDatabase("reporting");
            source.setSslMode("DISABLE");
            source.setUsername("report-user");
            source.setPassword("test-only-password".toCharArray());
            properties.getSources().put("reporting-main", source);
            var resolver = new JdbcConnectionPropertiesResolver(json, properties, cipher, current);
            var version = ExchangeDataSourceVersion.draft(
                    201L, 101L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL", CredentialMode.CONFIG_REF,
                    "saasforge.data-exchange.sources." + sourceName, "{}", "{}",
                    TenantIsolationMode.DATABASE_POLICY, 31L, CREATED_AT
            ).submit(32L, CREATED_AT).approve(33L, CREATED_AT);
            var context = new SecretContext(101L, 201L, io.saasforge.metadata.MetadataOwner.app(11L));
            var captured = resolver.capture(version, context);
            // A field-order digest does not satisfy the canonical snapshot digest contract.
            String legacySnapshot = "{\"jdbcUrl\":\"jdbc:postgresql://db.internal:5432/reporting?sslmode=disable\","
                    + "\"maxPoolSize\":10,\"connectionTimeoutMillis\":30000,\"statementTimeoutMillis\":30000,"
                    + "\"lockTimeoutMillis\":5000,\"fetchSize\":1000}";
            String snapshot = legacy ? legacySnapshot : captured.connectionSnapshotJson();
            String digest = legacy ? ExchangeContentDigest.sha256(legacySnapshot, "report-user")
                    : captured.configurationIdentityDigest();
            repository.save(new DataSourceConfigurationRevision(
                    301L, 11L, 101L, 201L, version.contentDigest(), MetadataScope.APP, null,
                    captured.currentReference(), snapshot, digest, captured.secret(), 31L, CREATED_AT, null
            ));
            var stored = repository.find(11L, 301L).orElseThrow();
            assertThat(stored.connectionSnapshotJson()).isNotEqualTo(snapshot);
            assertThat(repository.find(12L, 301L)).isEmpty();
            if (legacy) {
                if (stored.currentReference()) {
                    assertThatThrownBy(() -> resolver.verifySnapshot(version, context, stored))
                            .isInstanceOf(DataSourceConfigurationRevisionException.class);
                }
                assertThatThrownBy(() -> resolver.resolveBound(version, context, stored))
                        .isInstanceOf(DataSourceConfigurationRevisionException.class);
                return;
            }
            assertThatCode(() -> resolver.verifySnapshot(version, context, stored)).doesNotThrowAnyException();
            try (var resolved = resolver.resolveBound(version, context, stored)) {
                assertThat(resolved.jdbcUrl()).isEqualTo("jdbc:postgresql://db.internal:5432/reporting?sslmode=disable");
                assertThat(resolved.username()).isEqualTo("report-user");
                assertThat(resolved.limits().fetchSize()).isEqualTo(1000);
            }
            assertThat(repository.find(11L, 301L).orElseThrow().configurationIdentityDigest()).isEqualTo(digest);

            if (captured.currentReference()) {
                assertThat(stored.secret()).isNull();
                try (var changed = new CurrentApplicationPostgresConnectionProperties(
                        appJdbcUrl, "report-user", "changed-test-password".toCharArray())) {
                    var restarted = new JdbcConnectionPropertiesResolver(json, properties, cipher, changed);
                    try (var rotated = restarted.resolveBound(version, context, stored)) {
                        assertThat(rotated.passwordCopy()).isEqualTo("changed-test-password".toCharArray());
                    }
                }
            }
            for (String changedFetchSize : new String[] {"999", "1000.5"}) {
                try (Connection connection = connection(); var statement = connection.prepareStatement("""
                        update exchange_data_source_config_revision
                        set connection_snapshot = jsonb_set(connection_snapshot, '{fetchSize}', cast(? as jsonb))
                        where app_id = 11 and id = 301
                        """)) {
                    statement.setString(1, changedFetchSize);
                    statement.executeUpdate();
                }
                var modified = repository.find(11L, 301L).orElseThrow();
                assertThatThrownBy(() -> resolver.resolveBound(version, context, modified))
                        .isInstanceOf(DataSourceConfigurationRevisionException.class)
                        .hasMessage(captured.currentReference()
                                ? "DATA_SOURCE_CONFIG_REVISION_DRIFT" : "DATA_SOURCE_CONFIG_REVISION_INVALID");
            }
        }
    }

    @Test
    void revocationCommittedAfterBorrowBlocksFirstNewSqlAndPreviouslyPreparedExecution() throws Exception {
        try (DataExchangeProperties properties = new DataExchangeProperties();
             AesGcmExchangeSecretCipher cipher = new AesGcmExchangeSecretCipher(
                     Map.of("test-key", new byte[32]), "test-key", new SecureRandom())) {
            var configured = new DataExchangeProperties.Source();
            configured.setHost(POSTGRES.getHost());
            configured.setPort(POSTGRES.getMappedPort(5432));
            configured.setDatabase(POSTGRES.getDatabaseName());
            configured.setSslMode("DISABLE");
            configured.setUsername(POSTGRES.getUsername());
            configured.setPassword(POSTGRES.getPassword().toCharArray());
            properties.getSources().put("reporting", configured);
            var resolver = new JdbcConnectionPropertiesResolver(new tools.jackson.databind.json.JsonMapper(), properties, cipher);
            var version = ExchangeDataSourceVersion.draft(
                    201L, 101L, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL", CredentialMode.CONFIG_REF,
                    "saasforge.data-exchange.sources.reporting", "{}", "{}",
                    TenantIsolationMode.DATABASE_POLICY, 31L, CREATED_AT
            ).submit(32L, CREATED_AT).approve(33L, CREATED_AT);
            var source = new ExchangeDataSource(101L, 11L, "reporting", MetadataScope.TENANT, 7L,
                    version.versionId(), true, CREATED_AT, CREATED_AT);
            var secretContext = new SecretContext(101L, 201L, source.owner());
            var captured = resolver.capture(version, secretContext);
            repository.save(new DataSourceConfigurationRevision(301L, 11L, 101L, 201L, version.contentDigest(),
                    MetadataScope.TENANT, 7L, false, captured.connectionSnapshotJson(),
                    captured.configurationIdentityDigest(), captured.secret(), 31L, CREATED_AT, null));
            var sources = mock(ExchangeDataSourceRepository.class);
            when(sources.findVersion(11L, 7L, 201L)).thenReturn(Optional.of(version));
            when(sources.findForAcquisition(11L, 101L)).thenReturn(Optional.of(source));
            when(sources.findVersionForAcquisition(11L, 101L, 201L, version.contentDigest())).thenReturn(Optional.of(version));

            var context = new SecurityContext(new TenantContext(7L, "tenant", "INTERNAL", "Tenant", 1L),
                    new AppContext(11L, "test-app", "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "Test", "INTERNAL"),
                    Set.of(), Set.of(), List.of(), null, Set.of(), Set.of(), "11111111111111111111111111111111");
            try (var factory = new JdbcDataSourceConnectionFactory(sources, repository, resolver, properties);
                 var lease = factory.openBound(context, 201L, 301L)) {
                var borrowed = lease.connection();
                borrowed.setAutoCommit(false);
                long oid;
                try (var fixture = connection(); var statement = fixture.createStatement();
                     var created = statement.executeQuery("select lo_from_bytea(0, decode('4142','hex'))")) {
                    assertThat(created.next()).isTrue();
                    oid = created.getLong(1);
                }
                try (var admitted = borrowed.prepareStatement("select generate_series(1,2)");
                     var admittedResult = admitted.executeQuery();
                     var delayed = borrowed.prepareStatement("select pg_advisory_lock(29902)");
                     var plain = borrowed.createStatement();
                     var locatorQuery = borrowed.prepareStatement("select array[1,2], cast(? as oid)")) {
                    locatorQuery.setLong(1, oid);
                    try (var locators = locatorQuery.executeQuery()) {
                        assertThat(locators.next()).isTrue();
                        var array = locators.getArray(1);
                        var blob = locators.getBlob(2);
                        try (var stream = blob.getBinaryStream()) {
                            stream.mark(2);
                            assertThat(stream.read()).isEqualTo(65);
                            stream.reset();
                            assertThat(stream.read()).isEqualTo(65);
                            assertThat((Integer[]) array.getArray()).containsExactly(1, 2);
                            assertThat(admittedResult.next()).isTrue();
                            assertThat(admittedResult.getInt(1)).isEqualTo(1);
                            assertThat(repository.revoke(11L, 301L, CREATED_AT.plusSeconds(1))).isTrue();
                            assertThatThrownBy(array::getResultSet).isInstanceOf(ExchangeDataSourceAccessDeniedException.class);
                            assertThatThrownBy(() -> blob.getBytes(1, 1)).isInstanceOf(ExchangeDataSourceAccessDeniedException.class);
                            assertThatThrownBy(stream::read).isInstanceOf(ExchangeDataSourceAccessDeniedException.class);
                            assertThatThrownBy(stream::reset).isInstanceOf(ExchangeDataSourceAccessDeniedException.class);
                        } finally {
                            array.free();
                            blob.free();
                        }
                    }

                    assertThatThrownBy(() -> borrowed.prepareStatement("select pg_advisory_lock(29901)"))
                            .isInstanceOf(ExchangeDataSourceAccessDeniedException.class);
                    assertThatThrownBy(delayed::executeQuery).isInstanceOf(ExchangeDataSourceAccessDeniedException.class);
                    assertThatThrownBy(() -> plain.executeQuery("select pg_advisory_lock(29903)"))
                            .isInstanceOf(ExchangeDataSourceAccessDeniedException.class);
                    assertThat(admittedResult.next()).isTrue();
                    assertThat(admittedResult.getInt(1)).isEqualTo(2);
                    try (var observer = connection(); var statement = observer.createStatement();
                         var locks = statement.executeQuery("select count(*) from pg_locks where locktype='advisory' and objid in (29901,29902,29903)")) {
                        assertThat(locks.next()).isTrue();
                        assertThat(locks.getInt(1)).isZero();
                    }
                }
            }
        }
    }

    private static Connection connection() throws Exception {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()
        );
    }
}
