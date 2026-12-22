package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.definition.ReportDefinitionPageQuery;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportDefinitionMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionDependencyMapper;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportValidationResult;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionAudit;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.ReportPlanLayer;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class MybatisReportDefinitionRepositoryPostgresTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private static SqlSessionFactory sqlSessionFactory;
    private SqlSession session;
    private MybatisReportDefinitionRepository repository;
    private MybatisReportVersionRepository versions;
    private MybatisReportVersionDependencyRepository dependencies;

    @BeforeAll
    static void createSchema() throws Exception {
        try (Connection connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    create table report_definition (
                        id bigint primary key, app_id bigint not null, code varchar(128) not null, name varchar(200) not null,
                        description varchar(1000), enabled boolean not null, current_draft_version_id bigint,
                        current_published_version_id bigint, created_by bigint not null, updated_by bigint not null,
                        created_at timestamptz not null, updated_at timestamptz not null, archived_at timestamptz,
                        version_no bigint not null)
                    """);
            statement.execute("""
                    create table report_version (
                        id bigint primary key, app_id bigint not null, report_definition_id bigint not null, revision_no integer not null,
                        status varchar(32) not null, schema_version integer not null, definition_json jsonb not null,
                        compiled_plan_json jsonb, definition_content_digest varchar(64), compiled_plan_digest varchar(64),
                        renderer_key varchar(128), renderer_contract_version varchar(128), validation_json jsonb,
                        installed_digest varchar(64), sealed_by bigint, sealed_at timestamptz,
                        created_by bigint not null, updated_by bigint not null, published_by bigint, archived_by bigint,
                        created_at timestamptz not null, updated_at timestamptz not null, published_at timestamptz,
                        archived_at timestamptz, version_no bigint not null)
                    """);
            statement.execute("""
                    create table report_version_dependency (
                        id bigint primary key, app_id bigint not null, report_version_id bigint not null,
                        dependency_type varchar(32) not null, dependency_resource_id bigint, dependency_version_id bigint,
                        dependency_key varchar(128), dependency_contract_version varchar(128), dependency_digest varchar(64) not null,
                        created_at timestamptz not null)
                    """);
        }
        Configuration configuration = new Configuration();
        configuration.addMapper(ReportDefinitionMapper.class);
        configuration.addMapper(ReportVersionMapper.class);
        configuration.addMapper(ReportVersionDependencyMapper.class);
        sqlSessionFactory = new SqlSessionFactoryBuilder().build(configuration);
        PooledDataSource dataSource = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(), POSTGRES.getPassword());
        configuration.setEnvironment(new org.apache.ibatis.mapping.Environment("test",
                new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(), dataSource));
    }

    @BeforeEach
    void openRepository() {
        try (Connection connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("truncate table report_version_dependency, report_version, report_definition");
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
        session = sqlSessionFactory.openSession(true);
        repository = new MybatisReportDefinitionRepository(session.getMapper(ReportDefinitionMapper.class),
                new ReportDefinitionPersistenceMapper(new ReportCanonicalJson()));
        versions = new MybatisReportVersionRepository(session.getMapper(ReportVersionMapper.class),
                new ReportDefinitionPersistenceMapper(new ReportCanonicalJson()));
        dependencies = new MybatisReportVersionDependencyRepository(session.getMapper(ReportVersionDependencyMapper.class),
                session.getMapper(ReportVersionMapper.class), new ReportDefinitionPersistenceMapper(new ReportCanonicalJson()));
    }

    @AfterEach
    void closeRepository() {
        if (session != null) session.close();
    }

    @Test
    void repositoryNeverReturnsMetadataFromAnotherApp() {
        repository.insert(definition(100L, 1L, "sales", 0));

        assertThat(repository.findById(2L, 100L)).isEmpty();
        assertThat(repository.findByCode(2L, "sales")).isEmpty();
    }

    @Test
    void staleMetadataUpdateReportsAnOptimisticLockConflict() {
        repository.insert(definition(100L, 3L, "sales", 0));

        assertThatThrownBy(() -> repository.updateMetadata(definition(100L, 3L, "sales", 1), 2L))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.OPTIMISTIC_LOCK);
    }

    @Test
    void definitionPagesAreStableEscapeKeywordsAndKeepAppScopeOnUpdates() throws Exception {
        Instant first = Instant.parse("2026-08-22T00:00:00Z");
        Instant newest = Instant.parse("2026-08-22T00:01:00Z");
        insertRawDefinition(100L, 1L, "sales%_\\", first);
        insertRawDefinition(101L, 1L, "sales-plain", first);
        insertRawDefinition(102L, 1L, "sales-newest", newest);

        assertThat(repository.page(new ReportDefinitionPageQuery(1L, null, null, 0, 10)).items())
                .extracting(ReportDefinition::id).containsExactly(102L, 101L, 100L);
        assertThat(repository.page(new ReportDefinitionPageQuery(1L, "%_\\", null, 0, 10)).items())
                .extracting(ReportDefinition::id).containsExactly(100L);
        assertThat(repository.page(new ReportDefinitionPageQuery(2L, null, null, 0, 10)).items()).isEmpty();

        assertThatThrownBy(() -> repository.updateMetadata(definition(100L, 2L, "other", 0), 0L))
                .isInstanceOf(ReportingRuntimeException.class).extracting("errorCode")
                .isEqualTo(ReportingErrorCode.NOT_FOUND);
        assertThat(repository.findById(1L, 100L)).map(ReportDefinition::code).contains("sales%_\\");
    }

    @Test
    void versionPagesAreStableAndPublishedRowsCannotBeUpdatedAsDrafts() {
        versions.insert(draftVersion(201L, 1L, 10L, 1));
        versions.insert(draftVersion(202L, 1L, 10L, 2));
        versions.insert(draftVersion(203L, 1L, 10L, 2));

        assertThat(versions.pageByDefinition(1L, 10L, 0, 10).items()).extracting(ReportVersion::id)
                .containsExactly(203L, 202L, 201L);
        assertThat(versions.pageByDefinition(2L, 10L, 0, 10).items()).isEmpty();

        versions.insert(publishedVersion(300L, 1L));
        assertThatThrownBy(() -> versions.updateDraft(draftVersion(300L, 1L, 10L, 1), 0L))
                .isInstanceOf(ReportingRuntimeException.class).extracting("errorCode")
                .isEqualTo(ReportingErrorCode.STATE_CONFLICT);
    }

    @Test
    void ordinaryVersionReadsExcludeSealedInstallationRows() throws Exception {
        versions.insert(draftVersion(201L, 1L, 10L, 1));
        insertVersion(204L, 1L, "SEALED", 0L);
        try (Connection connection = java.sql.DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("update report_version set revision_no = 99 where id = 204");
        }

        assertThat(versions.findById(1L, 204L)).isEmpty();
        assertThat(versions.findByRevision(1L, 10L, 99)).isEmpty();
        assertThat(versions.pageByDefinition(1L, 10L, 0, 10).items())
                .extracting(ReportVersion::id)
                .containsExactly(201L);
    }

    @Test
    void dependencyInsertionUsesPersistedPublishedStatusAndOptimisticVersion() throws Exception {
        insertVersion(100L, 1L, "DRAFT", 4L);
        assertDependencyRejected(publishedVersion(100L, 1L), 4L, ReportingErrorCode.STATE_CONFLICT);

        try (Connection connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("update report_version set status = 'ARCHIVED' where id = 100");
        }
        assertDependencyRejected(publishedVersion(100L, 1L), 4L, ReportingErrorCode.STATE_CONFLICT);

        try (Connection connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("update report_version set status = 'PUBLISHED', version_no = 5 where id = 100");
        }
        assertDependencyRejected(publishedVersion(100L, 1L), 4L, ReportingErrorCode.OPTIMISTIC_LOCK);
        assertThat(dependencies.findByVersion(1L, 100L)).isEmpty();
    }

    @Test
    void dependencyInsertionCannotCrossAppUsingAConstructedPublishedVersion() throws Exception {
        insertVersion(100L, 2L, "PUBLISHED", 4L);

        assertDependencyRejected(publishedVersion(100L, 1L), 4L, ReportingErrorCode.NOT_FOUND);
        assertThat(dependencies.findByVersion(2L, 100L)).isEmpty();
    }

    private static ReportDefinition definition(Long id, Long appId, String code, long versionNo) {
        Instant now = Instant.parse("2026-08-22T00:00:00Z");
        return new ReportDefinition(id, appId, code, "Sales", null, true, null, null,
                9L, 9L, versionNo, now, now, null);
    }

    private void insertRawDefinition(Long id, Long appId, String code, Instant updatedAt) throws Exception {
        try (Connection connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.prepareStatement("""
                     insert into report_definition (id, app_id, code, name, enabled, created_by, updated_by, created_at, updated_at, version_no)
                     values (?, ?, ?, 'Sales', true, 9, 9, ?, ?, 0)
                     """)) {
            statement.setLong(1, id); statement.setLong(2, appId); statement.setString(3, code);
            statement.setTimestamp(4, java.sql.Timestamp.from(updatedAt));
            statement.setTimestamp(5, java.sql.Timestamp.from(updatedAt));
            statement.executeUpdate();
        }
    }

    private void insertVersion(Long id, Long appId, String status, long versionNo) throws Exception {
        try (Connection connection = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.prepareStatement("""
                     insert into report_version (id, app_id, report_definition_id, revision_no, status, schema_version, definition_json,
                         definition_content_digest, created_by, updated_by, created_at, updated_at, version_no)
                     values (?, ?, 10, 1, ?, 1, cast(? as jsonb), ?, 9, 9, now(), now(), ?)
                     """)) {
            statement.setLong(1, id); statement.setLong(2, appId); statement.setString(3, status);
            statement.setString(4, new ReportCanonicalJson().write(payload())); statement.setString(5, "a".repeat(64));
            statement.setLong(6, versionNo); statement.executeUpdate();
        }
    }

    private void assertDependencyRejected(ReportVersion version, long expectedVersionNo, ReportingErrorCode errorCode) {
        assertThatThrownBy(() -> dependencies.insertPublishedDependencies(version, expectedVersionNo,
                List.of(new ReportDependency(ReportDependencyType.REPORT_RENDERER, "workbook", null, "1", "b".repeat(64))),
                Instant.parse("2026-08-22T00:00:00Z")))
                .isInstanceOf(ReportingRuntimeException.class).extracting("errorCode").isEqualTo(errorCode);
    }

    private static ReportVersion publishedVersion(Long id, Long appId) {
        Instant now = Instant.parse("2026-08-22T00:00:00Z");
        ReportDefinitionPayload payload = payload();
        CompiledReportPlan plan = new CompiledReportPlan("report-compiler-v1", 1, new ReportCanonicalJson().tree(payload), Map.of(),
                List.of(new ReportPlanLayer(List.of())), List.of(), "a".repeat(64), "b".repeat(64));
        return new ReportVersion(id, appId, 10L, 1, ReportVersionStatus.PUBLISHED, payload, "a".repeat(64),
                new ReportValidationResult("a".repeat(64), plan, "b".repeat(64), List.of(), List.of(), now),
                new ReportVersionAudit(9L, now, 9L, now, 9L, now, null, null));
    }

    private static ReportVersion draftVersion(Long id, Long appId, Long definitionId, int revisionNo) {
        return ReportVersion.draft(id, appId, definitionId, revisionNo, payload(), "a".repeat(64), 9L,
                Instant.parse("2026-08-22T00:00:00Z"));
    }

    private static ReportDefinitionPayload payload() {
        return new ReportDefinitionPayload(1, "Sales", List.of(), List.of(), new ReportWorkbook(List.of()), List.of(),
                new ReportPresentation(ReportViewType.WORKBOOK, null), ZoneId.of("UTC"), Locale.ROOT);
    }
}
