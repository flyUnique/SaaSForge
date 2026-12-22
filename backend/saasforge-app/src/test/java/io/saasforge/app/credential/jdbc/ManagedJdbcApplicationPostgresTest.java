package io.saasforge.app.credential.jdbc;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourceAccessDeniedException;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.export.ExportJobPayload;
import io.saasforge.dataexchange.application.port.BoundDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.PreparationDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.query.ExchangeQueryPreviewService;
import io.saasforge.dataexchange.application.query.ExchangeQuerySchemaInferenceService;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.query.PublishedQueryExecutionRequest;
import io.saasforge.dataexchange.application.query.PublishedQueryExportRequest;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService;
import io.saasforge.dataexchange.application.release.ExchangeCandidateBindings;
import io.saasforge.dataexchange.application.release.ExchangeInstallationPreparationService;
import io.saasforge.dataexchange.application.release.ExchangePortableContent;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.application.port.DataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.JdbcManagedCredentialPort;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeExecutionFence;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.bootstrap.admin.enabled=true", "saasforge.bootstrap.admin.execution-id=managed-jdbc-fixture",
                "saasforge.verification.code-secret=synthetic-test-verification-code-secret"})
class ManagedJdbcApplicationPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final GenericContainer<?> MYSQL = new GenericContainer<>(
            "mysql@sha256:c592c15aaf4a1961e15d82eb31ea5987dda862d1c4b1e93424438c0e91dc1f8d")
            .withEnv("MYSQL_ROOT_PASSWORD", "fixture-root-only").withEnv("MYSQL_DATABASE", "reporting")
            .withEnv("MYSQL_USER", "reader").withEnv("MYSQL_PASSWORD", "fixture-reader-only")
            .withExposedPorts(3306).waitingFor(Wait.forLogMessage(".*ready for connections.*port: 3306.*\n", 1))
            .withStartupTimeout(Duration.ofMinutes(3));
    @Container static final GenericContainer<?> CLICKHOUSE = new GenericContainer<>("clickhouse/clickhouse-server:26.8.36.3")
            .withEnv("CLICKHOUSE_USER", "reader").withEnv("CLICKHOUSE_PASSWORD", "fixture-reader-only")
            .withEnv("CLICKHOUSE_DEFAULT_ACCESS_MANAGEMENT", "1").withExposedPorts(8123)
            .waitingFor(Wait.forHttp("/ping").forPort(8123)).withStartupTimeout(Duration.ofMinutes(2));

    @Autowired JdbcTemplate jdbc;
    @Autowired CredentialAdoptionReadiness readiness;
    @Autowired IamAuthenticationService authentication;
    @Autowired RefreshSessionService sessions;
    @Autowired AppContextResolver apps;
    @Autowired CredentialManagementService credentials;
    @Autowired DataSourceApplicationService sources;
    @Autowired ExchangeApprovalService approvals;
    @Autowired DataSourceConfigurationRevisionService revisions;
    @Autowired JdbcManagedCredentialPort managed;
    @Autowired BoundDataSourceConnectionFactory bound;
    @Autowired DataSourceConnectionFactory factory;

    @Autowired ExchangeQueryApplicationService queries;
    @Autowired ExchangeQueryPreviewService previews;
    @Autowired ExchangeQuerySchemaInferenceService inference;
    @Autowired PublishedExchangeQueryReadService published;
    @Autowired ExchangeTemplateApplicationService templates;
    @Autowired AsyncJobRepository jobs;
    @Autowired Clock clock;
    @Autowired DataSourceConfigurationRevisionRepository configurationRevisions;
    @Autowired PreparationDataSourceConnectionFactory preparation;
    @Autowired ExchangeInstallationPreparationService installationPreparation;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("saasforge.bootstrap.admin.username", () -> "admin");
        registry.add("saasforge.bootstrap.admin.password", () -> "Synthetic-Managed-JDBC-Admin-Only");
        registry.add("saasforge.credential.keyring.active-version", () -> FileParseDeliveryAdoptionFixture.KEYRING_VERSION);
        registry.add("saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION,
                () -> FileParseDeliveryAdoptionFixture.KEYRING_KEY);
    }

    @Test
    void realManagedNativeDriversAndPinnedGenerationSurviveOnlyUntilDurableRevocation() throws Exception {
        readiness.requireReady(JdbcCredentialSlots.BATCH, JdbcCredentialSlots.STAGE, false);
        var user = session();
        var pg = new Destination("POSTGRESQL", DATABASE.getHost(), DATABASE.getMappedPort(5432),
                DATABASE.getDatabaseName(), DATABASE.getUsername(), DATABASE.getPassword());
        var mysql = new Destination("MYSQL", MYSQL.getHost(), MYSQL.getMappedPort(3306), "reporting", "reader", "fixture-reader-only");
        var clickhouse = new Destination("CLICKHOUSE", CLICKHOUSE.getHost(), CLICKHOUSE.getMappedPort(8123), "default",
                "reader", "fixture-reader-only");
        var appScope = CredentialScope.app(user.appId());
        var tenantScope = new CredentialScope(user.appId(), user.tenantId());

        var appCredential = root(user, appScope, "jdbc-pg", pg);
        var tenantCredential = root(user, tenantScope, "jdbc-pg", pg);
        var source = sources.create(user, new DataSourceApplicationService.CreateDataSourceCommand("fixture-pg", MetadataScope.APP));
        assertThatThrownBy(() -> sources.createDraft(user, source.dataSourceId(), pg.command("DISABLE"), tenantCredential))
                .hasMessage("data source access denied");
        assertThat(jdbc.queryForObject("select count(*) from exchange_data_source_version where data_source_id=?",
                Integer.class, source.dataSourceId())).isZero();

        sources.grantPlatformDataSource(user, source.dataSourceId(), user.tenantId());
        var old = publish(user, source.dataSourceId(), pg, appCredential);
        Long replacement = root(user, appScope, "jdbc-pg-replacement", pg);
        var current = publish(user, source.dataSourceId(), pg, replacement);
        var origin = JdbcCredentialExecution.session(user, JdbcCredentialExecution.Operation.INFER);
        assertThatThrownBy(() -> bound.openBound(origin, current.versionId(), old.revisionId()))
                .hasMessage("data source access denied");
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 814L, user.tenantId());
        jdbc.update("""
                insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at)
                values(815,1,814,'ACTIVE',now(),now(),now())
                """);
        var other = session(814L);
        assertThatThrownBy(() -> bound.openBound(JdbcCredentialExecution.session(other, JdbcCredentialExecution.Operation.INFER),
                current.versionId(), current.revisionId())).hasMessage("data source access denied");
        jdbc.execute("create type jdbc_lazy_metadata_fixture as enum ('ready')");
        try (var lease = bound.openBound(origin, old.versionId(), old.revisionId())) {
            var connection = lease.connection();
            connection.setAutoCommit(false);
            int backendPid;
            try (var pid = connection.createStatement(); var result = pid.executeQuery("select pg_backend_pid()")) {
                assertThat(result.next()).isTrue();
                backendPid = result.getInt(1);
            }
            try (var declaration = connection.createStatement()) {
                declaration.execute("declare jdbc_deferred_fetch no scroll cursor for select pg_advisory_lock(92887)");
                declaration.execute("declare jdbc_admitted_fetch no scroll cursor for select 7");
            }
            try (var admitted = connection.prepareStatement("select 'jdbc_admitted_fetch'::refcursor");
                 var handle = admitted.executeQuery()) {
                assertThat(handle.next()).isTrue();
                try (var fetched = (java.sql.ResultSet) handle.getObject(1)) {
                    assertThat(fetched.next()).isTrue();
                    assertThat(fetched.getInt(1)).isEqualTo(7);
                    assertThat(fetched.getStatement().getConnection()).isSameAs(connection);
                }
            }
            try (var delayed = connection.prepareStatement("select pg_advisory_lock(92882)");
                 var live = connection.prepareStatement("""
                         select n, '00000000-0000-0000-0000-000000000007'::uuid, '{"ok":true}'::jsonb
                         from generate_series(1,2) as n
                         """);
                 var typed = connection.prepareStatement("select 'ready'::jdbc_lazy_metadata_fixture");
                 var deferred = connection.prepareStatement("select 'jdbc_deferred_fetch'::refcursor");
                 var batch = connection.createStatement()) {
                live.setFetchSize(1);
                batch.addBatch("select pg_advisory_lock(92883)");
                try (var results = live.executeQuery(); var typedResult = typed.executeQuery();
                     var deferredResult = deferred.executeQuery()) {
                    assertThat(deferredResult.next()).isTrue();
                    var cursorMetadata = deferredResult.getMetaData();
                    assertThat(cursorMetadata.getColumnTypeName(1)).isEqualTo("refcursor");
                    assertThat(cursorMetadata.getColumnType(1)).isEqualTo(java.sql.Types.REF_CURSOR);
                    var scalarMetadata = results.getMetaData();
                    assertThat(scalarMetadata.getColumnTypeName(1)).isEqualTo("int4");
                    assertThat(scalarMetadata.getColumnType(1)).isEqualTo(java.sql.Types.INTEGER);
                    assertThat(scalarMetadata.getColumnTypeName(2)).isEqualTo("uuid");
                    assertThat(scalarMetadata.getColumnType(2)).isEqualTo(java.sql.Types.OTHER);
                    assertThat(scalarMetadata.getColumnTypeName(3)).isEqualTo("jsonb");
                    assertThat(scalarMetadata.getColumnType(3)).isEqualTo(java.sql.Types.OTHER);
                    var lazyMetadata = typedResult.getMetaData();
                    var parameterMetadata = delayed.getParameterMetaData();
                    assertThatThrownBy(() -> lazyMetadata.unwrap(org.postgresql.PGResultSetMetaData.class))
                            .isInstanceOf(SQLException.class);
                    assertThat(typedResult.next()).isTrue();
                    assertThat(results.next()).isTrue();
                    assertThat(results.getInt(1)).isEqualTo(1);
                    assertThat(results.getObject(1, Integer.class)).isEqualTo(1);
                    assertThat(results.getStatement().getConnection()).isSameAs(connection);
                    assertThat(connection.getMetaData().getConnection()).isSameAs(connection);
                    assertThatThrownBy(() -> connection.unwrap(org.postgresql.PGConnection.class)).isInstanceOf(SQLException.class);
                    assertThatThrownBy(() -> delayed.unwrap(org.postgresql.PGStatement.class)).isInstanceOf(SQLException.class);

                    // Simulate another node committing revocation with no local lifecycle callback.
                    assertThat(jdbc.update("update credential set status='REVOKED' where id=? and app_id=? and owner_scope='APP'",
                            appCredential, user.appId())).isOne();
                    assertThatThrownBy(() -> connection.prepareStatement("select pg_advisory_lock(92881)"))
                            .isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(delayed::executeQuery).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(batch::executeBatch).isInstanceOf(RuntimeException.class);
                    var lastSql = jdbc.queryForObject("select query from pg_stat_activity where pid=?", String.class, backendPid);
                    var lateMetadataFailure = org.assertj.core.api.Assertions.catchThrowable(() -> lazyMetadata.getColumnTypeName(1));
                    assertThat(jdbc.queryForObject("select query from pg_stat_activity where pid=?", String.class, backendPid))
                            .as("late type metadata must not issue PostgreSQL catalog SQL").isEqualTo(lastSql);
                    assertThat(lateMetadataFailure).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(parameterMetadata::getParameterCount).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> typedResult.getObject(1)).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> typedResult.getAsciiStream(1))
                            .isInstanceOf(CredentialException.class).hasMessage("CREDENTIAL_INACTIVE");
                    var beforeFetch = jdbc.queryForObject("select query from pg_stat_activity where pid=?", String.class, backendPid);
                    var cursorFailure = org.assertj.core.api.Assertions.catchThrowable(() -> {
                        try (var fetched = (java.sql.ResultSet) deferredResult.getObject(1)) {
                            assertThat(fetched.next()).isTrue();
                        }
                    });
                    assertThat(advisoryLocks(92887)).as("refcursor FETCH must not execute after revocation").isZero();
                    assertThat(jdbc.queryForObject("select query from pg_stat_activity where pid=?", String.class, backendPid))
                            .as("refcursor conversion must not send a new SQL command").isEqualTo(beforeFetch);
                    assertThat(cursorFailure).isInstanceOf(CredentialException.class).hasMessage("CREDENTIAL_INACTIVE");
                    assertThatThrownBy(() -> deferredResult.getObject(1, java.sql.ResultSet.class))
                            .isInstanceOf(CredentialException.class).hasMessage("CREDENTIAL_INACTIVE");
                    assertThat(results.next()).isTrue();
                    var beforeScalars = jdbc.queryForObject("select query from pg_stat_activity where pid=?", String.class, backendPid);
                    assertThat(results.getObject(1)).isEqualTo(2);
                    assertThat(results.getObject(2)).isEqualTo(java.util.UUID.fromString("00000000-0000-0000-0000-000000000007"));
                    assertThat(results.getObject(3)).isInstanceOf(org.postgresql.util.PGobject.class)
                            .hasToString("{\"ok\": true}");
                    try (var scalarStream = results.getAsciiStream(1)) {
                        assertThat(scalarStream.read()).isEqualTo('2');
                    }
                    assertThat(jdbc.queryForObject("select query from pg_stat_activity where pid=?", String.class, backendPid))
                            .as("buffered scalar conversion must not send a new SQL command").isEqualTo(beforeScalars);
                    assertThat(jdbc.queryForObject("""
                            select count(*) from pg_locks where locktype='advisory' and objid in (92881,92882,92883)
                            """, Long.class)).isZero();
                }
            }
        }
        try (var lease = bound.openBound(origin, current.versionId(), current.revisionId())) {
            assertOne(lease.connection());
            credentials.changeStatus(user, appScope, replacement, 0, CredentialStatus.REVOKED);
            assertThatThrownBy(() -> lease.connection().createStatement()).isInstanceOf(RuntimeException.class);
        }

        for (var destination : java.util.List.of(mysql, clickhouse)) {
            var tenant = sources.create(user, new DataSourceApplicationService.CreateDataSourceCommand(
                    "fixture-" + destination.type().toLowerCase(java.util.Locale.ROOT), MetadataScope.TENANT));
            var version = publish(user, tenant.dataSourceId(), destination,
                    root(user, tenantScope, "jdbc-" + destination.type().toLowerCase(java.util.Locale.ROOT), destination));
            assertThat(sources.testConnection(user, version.versionId()).status()).isEqualTo("SUCCEEDED");
            var selected = sources.getVersion(user, version.versionId());
            try (var lease = factory.acquire(origin, selected)) {
                assertOne(lease.connection());
                if (destination.type().equals("MYSQL")) {
                    try (var statement = lease.connection().createStatement();
                         var ssl = statement.executeQuery("show status like 'Ssl_cipher'")) {
                        assertThat(ssl.next()).isTrue();
                        assertThat(ssl.getString(2)).isNotBlank();
                    }
                }
            }
        }
        assertThat(jdbc.queryForObject("""
                select count(*) from exchange_data_source_config_revision where secret_ciphertext is not null
                """, Long.class)).isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from credential_binding where consumer_type='EXCHANGE_JDBC' and target_kind='JDBC'
                    and fixed_material_version=1 and owner_scope=consumer_owner_scope
                """, Long.class)).isEqualTo(4);
        assertThat(managed).isInstanceOf(ManagedJdbcCredentials.class);
    }

    @Test
    void actualQuerySelectionAndRunningExportRetainTheExactRevision() throws Exception {
        var user = session();
        jdbc.execute("create table public.jdbc_credential_fixture(id bigint, tenant_id bigint, source_app_id bigint)");
        jdbc.execute("insert into public.jdbc_credential_fixture values (51,1,1),(52,2,1),(53,1,2),(54,1,1)");
        var destination = new Destination("POSTGRESQL", DATABASE.getHost(), DATABASE.getMappedPort(5432),
                DATABASE.getDatabaseName(), DATABASE.getUsername(), DATABASE.getPassword());
        Long credential = root(user, CredentialScope.app(user.appId()), "jdbc-query", destination);
        var parent = sources.create(user, new DataSourceApplicationService.CreateDataSourceCommand("fixture-query", MetadataScope.APP));
        sources.grantPlatformDataSource(user, parent.dataSourceId(), user.tenantId());
        var configuration = destination.command("DISABLE");
        var draft = sources.createDraft(user, parent.dataSourceId(), new DataSourceApplicationService.CreateDataSourceDraft(
                configuration.databaseType(), CredentialMode.MANAGED, null, null, configuration.connectionConfigJson(),
                "{\"schemas\":[\"public\"],\"tables\":[\"public.jdbc_credential_fixture\"],\"fetchSize\":1}",
                TenantIsolationMode.SQL_GUARD), credential);
        approvals.submit(user, ExchangeResourceType.DATA_SOURCE, draft.versionId());
        approvals.approve(user, ExchangeResourceType.DATA_SOURCE, draft.versionId());
        Long revision = revisions.capture(user, draft.versionId());
        String sql = """
                select f.id as id from public.jdbc_credential_fixture f where f.tenant_id=:__tenantId
                    and f.source_app_id=:__appId and :__allScope=true order by f.id
                """;
        assertThat(inference.infer(user, draft.versionId(), QueryDataScope.TENANT, sql))
                .extracting(column -> column.name()).containsExactly("id");
        var query = queries.create(user, new ExchangeQueryApplicationService.CreateQueryCommand("fixture-query", MetadataScope.APP));
        var version = queries.createDraft(user, query.queryId(), new ExchangeQueryApplicationService.CreateQueryDraft(sql,
                QueryDataScope.TENANT, draft.versionId(), "{\"type\":\"object\"}",
                "[{\"name\":\"id\",\"type\":\"integer\"}]", 100, 10,
                new ExchangeQueryApplicationService.SecurityScopeContractDefinition("bi:dataset", 1,
                        QueryScopeEnforcementMode.SQL_GUARD, Set.of(DataScopeType.ALL), List.of("public.jdbc_credential_fixture"),
                        Set.of(), "first-phase-v1", null), revision));
        assertThat(previews.preview(user, version.versionId(), Map.of()).rows()).hasSize(2);
        approvals.submit(user, ExchangeResourceType.QUERY, version.versionId());
        approvals.approve(user, ExchangeResourceType.QUERY, version.versionId());
        var stamp = published.resolveExecutionStamp(user, version.versionId());
        var read = published.execute(user, new PublishedQueryExecutionRequest(version.versionId(), Map.of(), 10, 10), stamp);
        assertThat(read.rows()).hasSize(2);
        assertThat(((Number) read.rows().getFirst().get("id")).longValue()).isEqualTo(51L);
        var selectedQuery = new JdbcCredentialExecution(user, JdbcCredentialExecution.Operation.QUERY, version.versionId(),
                version.contentDigest(), null, false, null, null, null, user.tenantId());
        try (var lease = bound.openBound(selectedQuery, draft.versionId(), revision)) {
            jdbc.update("update exchange_query set enabled=false where app_id=? and id=?", user.appId(), query.queryId());
            assertThatThrownBy(() -> lease.connection().prepareStatement("select 1")).isInstanceOf(RuntimeException.class);
        } finally {
            jdbc.update("update exchange_query set enabled=true where app_id=? and id=?", user.appId(), query.queryId());
        }

        var template = templates.create(user, new ExchangeTemplateApplicationService.CreateTemplateCommand(
                "fixture-export", ExchangeDirection.EXPORT, MetadataScope.APP));
        var exportVersion = templates.createDraft(user, template.templateId(), new ExchangeTemplateApplicationService.CreateTemplateDraft(
                ExchangeProcessingMode.DIRECT_WRITE, null, version.versionId(), null, null, null,
                "{\"headers\":[\"id\"]}", 10, 10));
        approvals.submit(user, ExchangeResourceType.TEMPLATE, exportVersion.versionId());
        approvals.approve(user, ExchangeResourceType.TEMPLATE, exportVersion.versionId());
        var payload = new ExportJobPayload(exportVersion.versionId(), exportVersion.contentDigest(), version.versionId(),
                version.contentDigest(), draft.versionId(), draft.contentDigest(), stamp.digest(), "CSV", Map.of());
        var now = clock.instant();
        var job = AsyncJob.create(user.tenantId(), user.appId(), MybatisPlusIdGenerator.nextId(),
                new AsyncJobRequester(user.actor().actorType(), user.actor().actorId()), DataExchangeExportApplicationService.JOB_TYPE,
                DataExchangeExportApplicationService.BIZ_TYPE_TEMPLATE_VERSION, exportVersion.versionId().toString(), payload.toPayload(),
                1, "fixture-export-jdbc", AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(5), user.traceId(), now);
        job.markRunning(now);
        var request = new PublishedQueryExportRequest(version.versionId(), Map.of(), 10, 10);
        assertThatThrownBy(() -> published.streamExport(user, request, stamp.digest(), job, ignored -> { }))
                .hasMessage("EXCHANGE_QUERY_EXECUTION_FAILED");
        jobs.insert(job);
        var rows = new ArrayList<Map<String, Object>>();
        try {
            published.streamExport(user, request, stamp.digest(), job, batch -> {
                if (rows.isEmpty()) {
                    assertThat(batch).hasSize(1);
                    jdbc.update("update exchange_query set state_version=state_version+1 where app_id=? and id=?",
                            user.appId(), query.queryId());
                }
                rows.addAll(batch);
            });
            assertThat(rows).hasSize(2);
        } finally {
            jdbc.update("update exchange_query set state_version=? where app_id=? and id=?",
                    stamp.queryStateVersion(), user.appId(), query.queryId());
        }
        assertThat(jdbc.queryForObject("""
                select count(*) from credential_use_log where execution_reference=?
                    and actor_type='SYSTEM' and actor_id is null and execution_tenant_id=1 and source_app_id=1
                """, Long.class, "exchange-export:job:" + job.jobId() + ":attempt:1")).isPositive();
        var export = new JdbcCredentialExecution(user, JdbcCredentialExecution.Operation.EXPORT, version.versionId(),
                version.contentDigest(), null, false, job, stamp.digest(), null, user.tenantId());
        try (var soft = new org.assertj.core.api.AutoCloseableSoftAssertions()) {
            try (var lease = bound.openBound(export, draft.versionId(), revision);
                 var pending = lease.connection().prepareStatement("select pg_advisory_lock(92884)")) {
                jdbc.update("update exchange_query set state_version=state_version+2 where app_id=? and id=?",
                        user.appId(), query.queryId());
                soft.assertThatThrownBy(pending::executeQuery).as("query root changed after borrow")
                        .isInstanceOf(ExchangeDataSourceAccessDeniedException.class);
                soft.assertThat(advisoryLocks(92884)).isZero();
            } finally {
                jdbc.update("update exchange_query set state_version=? where app_id=? and id=?",
                        stamp.queryStateVersion(), user.appId(), query.queryId());
            }
            try (var lease = bound.openBound(export, draft.versionId(), revision);
                 var pending = lease.connection().prepareStatement("select pg_advisory_lock(92885)")) {
                jdbc.update("update exchange_data_source set state_version=state_version+2 where app_id=? and id=?",
                        user.appId(), parent.dataSourceId());
                soft.assertThatThrownBy(pending::executeQuery).as("data-source root changed after borrow")
                        .isInstanceOf(ExchangeDataSourceAccessDeniedException.class);
                soft.assertThat(advisoryLocks(92885)).isZero();
            } finally {
                jdbc.update("update exchange_data_source set state_version=? where app_id=? and id=?",
                        stamp.dataSourceStateVersion(), user.appId(), parent.dataSourceId());
            }
            try (var lease = bound.openBound(export, draft.versionId(), revision);
                 var pending = lease.connection().prepareStatement("select pg_advisory_lock(92886)")) {
                sources.revokePlatformDataSource(user, parent.dataSourceId(), user.tenantId());
                sources.grantPlatformDataSource(user, parent.dataSourceId(), user.tenantId());
                assertThat(published.resolveExecutionStamp(user, version.versionId()).grantId()).isNotEqualTo(stamp.grantId());
                soft.assertThatThrownBy(pending::executeQuery).as("App grant was replaced after borrow")
                        .isInstanceOf(ExchangeDataSourceAccessDeniedException.class);
                soft.assertThat(advisoryLocks(92886)).isZero();
            }
        }

        var live = new AtomicBoolean(true);
        var execution = JdbcCredentialExecution.prepare(user, lock -> {
            if (!live.get()) throw new IllegalStateException("fixture installation changed");
        }, user.tenantId());
        var parentVersion = sources.getVersion(user, draft.versionId());
        var frozen = configurationRevisions.find(user.appId(), revision).orElseThrow();
        try (var lease = preparation.open(execution, parent, parentVersion, frozen)) {
            assertOne(lease.connection());
            live.set(false);
            assertThatThrownBy(() -> lease.connection().prepareStatement("select 1")).isInstanceOf(RuntimeException.class);
        }

        var tenantOwner = new NativeMetadataOwner(MetadataScope.TENANT, user.appId(), user.tenantId());
        var appOwner = new NativeMetadataOwner(MetadataScope.APP, user.appId(), null);
        var target = new ExchangeCandidateBindings.DataSourceTarget(appOwner, parent.dataSourceId(), draft.versionId(),
                draft.contentDigest(), revision, frozen.configurationIdentityDigest(), ExchangeContentDigest.sha256(
                        ExchangeJsonCanonicalizer.canonicalObject(frozen.connectionSnapshotJson(), "connectionSnapshot")), false, null);
        var installation = new NativeInstallationReference(MybatisPlusIdGenerator.nextId(), 1, "e".repeat(64));
        var content = new ExchangePortableContent.DataSource(new ExchangePortableContent.Parent("fixture-installed-tenant", true),
                1, ExchangeConfigSource.ONLINE, "POSTGRESQL", TenantIsolationMode.SQL_GUARD,
                "{\"schemas\":[\"public\"],\"tables\":[\"public.jdbc_credential_fixture\"]}");
        NativeExecutionFence current = lock -> { };
        var candidate = installationPreparation.prepareDataSource(user, tenantOwner, installation, "source", content, target, current);
        assertThat(candidate.status()).isEqualTo(ExchangeVersionStatus.SEALED);
        Long candidateRevision = candidate.bindings().dataSource().configurationRevisionId();
        assertThat(candidateRevision).isNotEqualTo(revision);
        assertThat(jdbc.queryForMap("""
                select metadata_scope,tenant_id,template_revision_id,credential_revision_id
                from exchange_jdbc_credential_revision where app_id=? and config_revision_id=?
                """, user.appId(), candidateRevision))
                .containsEntry("metadata_scope", "TENANT").containsEntry("tenant_id", user.tenantId())
                .containsEntry("template_revision_id", revision).containsEntry("credential_revision_id", revision);
        assertThat(jdbc.queryForObject("""
                select count(distinct binding_id) from exchange_jdbc_credential_revision
                where app_id=? and config_revision_id in (?,?)
                """, Long.class, user.appId(), revision, candidateRevision)).isOne();
        sources.revokePlatformDataSource(user, parent.dataSourceId(), user.tenantId());
        assertThatThrownBy(() -> installationPreparation.prepareDataSource(user, tenantOwner, installation, "source",
                content, target, current)).hasMessage("DATA_SOURCE_CONFIG_SOURCE_NOT_VISIBLE");
    }

    private Long root(SecurityContext user, CredentialScope scope, String code, Destination destination) {
        return credentials.create(user, new CreateCredentialCommand(scope, code, code,
                new CredentialMaterial.UsernamePassword(destination.username(), destination.password()), null)).id();
    }

    private Fixed publish(SecurityContext user, Long sourceId, Destination destination, Long credentialId) {
        var draft = sources.createDraft(user, sourceId,
                destination.command(destination.type().equals("MYSQL") ? "REQUIRE" : "DISABLE"), credentialId);
        assertThat(sources.testConnection(user, draft.versionId()).status()).isEqualTo("SUCCEEDED");
        approvals.submit(user, ExchangeResourceType.DATA_SOURCE, draft.versionId());
        approvals.approve(user, ExchangeResourceType.DATA_SOURCE, draft.versionId());
        return new Fixed(draft.versionId(), revisions.capture(user, draft.versionId()));
    }

    private SecurityContext session() {
        return session(1L);
    }

    private SecurityContext session(Long appId) {
        Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
        var context = authentication.createSecurityContext(admin, 1L, apps.requireAppContext(appId));
        var session = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB,
                "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
        return context.withSessionId(session.sessionId());
    }

    private long advisoryLocks(int id) {
        return jdbc.queryForObject("select count(*) from pg_locks where locktype='advisory' and objid=?", Long.class, id);
    }

    private static void assertOne(Connection connection) throws SQLException {
        try (var statement = connection.createStatement(); var result = statement.executeQuery("select 1")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getInt(1)).isEqualTo(1);
        }
    }

    private record Fixed(Long versionId, Long revisionId) { }

    private record Destination(String type, String host, int port, String database, String username, String password) {
        DataSourceApplicationService.CreateDataSourceDraft command(String ssl) {
            String configuration = new tools.jackson.databind.json.JsonMapper().writeValueAsString(
                    Map.of("host", host, "port", port, "database", database, "sslMode", ssl));
            return new DataSourceApplicationService.CreateDataSourceDraft(type, CredentialMode.MANAGED, null, null,
                    configuration, "{}", type.equals("POSTGRESQL") ? TenantIsolationMode.DATABASE_POLICY : TenantIsolationMode.SQL_GUARD);
        }
    }
}
