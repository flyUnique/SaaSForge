package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import io.saasforge.metadatarelease.core.model.PublicationStatus;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class ReleasePublicationSummaryPostgresTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    private static JdbcTemplate jdbc;
    private static MybatisReleaseInstallationRepository repository;

    @BeforeAll
    static void schema() {
        var source = new PGSimpleDataSource();
        source.setURL(POSTGRES.getJdbcUrl());
        source.setUser(POSTGRES.getUsername());
        source.setPassword(POSTGRES.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("create table metadata_release_installation (operation_tenant_id bigint, app_id bigint, id bigint, bundle_id bigint, state text, primary key(app_id,id))");
        jdbc.execute("create table metadata_release_bundle (app_id bigint, id bigint, payload_json jsonb, primary key(app_id,id))");
        jdbc.execute("create table metadata_version_route_policy (id bigint,metadata_scope text,app_id bigint,owner_tenant_id bigint,environment_code text,resource_type text,resource_key text,current_revision bigint,active_revision bigint,paused boolean)");
        jdbc.execute("create table metadata_version_route_revision(policy_id bigint,revision bigint,action text,versions_json jsonb)");
        jdbc.execute("create table metadata_release_application (app_id bigint, id bigint, installation_id bigint, operation text, applied_at timestamptz)");
        var configuration = new Configuration(new Environment("summary", new SpringManagedTransactionFactory(), source));
        configuration.addMapper(ReleaseInstallationMapper.class);
        repository = new MybatisReleaseInstallationRepository( new SqlSessionTemplate(
                new SqlSessionFactoryBuilder().build(configuration)).getMapper(ReleaseInstallationMapper.class), Clock.systemUTC());
    }

    @BeforeEach
    void seed() {
        jdbc.execute("truncate metadata_release_installation, metadata_release_bundle, metadata_version_route_policy, metadata_version_route_revision, metadata_release_application");
        for (long app : List.of(11L, 12L)) {
            jdbc.update("insert into metadata_release_bundle values (?,201,?::jsonb)", app, """
                    {"roots":[{"key":{"resourceType":"REPORT_VERSION","metadataScope":"APP","appCode":"app","resourceCode":"sales"},
                    "originDomain":"reporting","version":"1","portableDigest":"%s"}]}
                    """.formatted("a".repeat(64)));
            jdbc.update("insert into metadata_release_installation (operation_tenant_id, app_id, id, bundle_id, state) values (7,?,101,201,'READY'),(7,?,102,201,'READY')", app, app);
            long policyId=app*100;
            jdbc.update("insert into metadata_version_route_policy values (?,'APP',?,null,'test','REPORT_VERSION','sales',1,1,false)",policyId,app);
            jdbc.update("insert into metadata_version_route_revision values (?,1,'ACTIVATE',?::jsonb)",policyId,versions(101));
        }
    }

    @Test void readsActiveReferenceAndNewDraftWithoutCrossAppOrEnvironmentLeakage() {
        jdbc.update("insert into metadata_version_route_revision values (1100,2,'SAVE',?::jsonb)",versions(102));
        jdbc.update("update metadata_version_route_policy set current_revision=2 where app_id=11");
        var values=repository.findPublicationSummaries(11L,List.of(101L,102L),"test",true);
        assertThat(values.get(101L).status()).isEqualTo(PublicationStatus.ROUTE_ACTIVE);
        assertThat(values.get(101L).pendingRevision()).isTrue();
        assertThat(values.get(102L).status()).isEqualTo(PublicationStatus.PENDING_ACTIVATION);
        assertStatus(12L,PublicationStatus.ROUTE_ACTIVE);
        assertThat(repository.findPublicationSummaries(11L,List.of(101L),"other",true).get(101L).status()).isEqualTo(PublicationStatus.PENDING_APPLICATION);
        assertThat(repository.findPublicationSummaries(11L,List.of(101L),"test",false).get(101L).status()).isEqualTo(PublicationStatus.INSTALLED);
        jdbc.update("update metadata_version_route_policy set paused=true where app_id=11");assertStatus(11L,PublicationStatus.PAUSED);
    }
    @Test void formalReceiptWinsAndOtherAppIsIndependent() {
        jdbc.update("insert into metadata_release_application values (11,601,101,'APPLY',now())");assertStatus(11L,PublicationStatus.FORMAL_APPLIED);assertStatus(12L,PublicationStatus.ROUTE_ACTIVE);
        jdbc.update("insert into metadata_release_application values (11,602,101,'REVERT',now())");assertStatus(11L,PublicationStatus.FORMAL_REVERTED);
        jdbc.update("update metadata_release_installation set state='INSTALLING' where app_id=12");assertStatus(12L,PublicationStatus.NOT_INSTALLED);
        assertThat(repository.findPublicationSummaries(13L,List.of(101L),"test",true)).isEmpty();
        assertThatThrownBy(()->repository.findPublicationSummaries(0L,List.of(101L),"test",true)).isInstanceOf(IllegalArgumentException.class);
    }
    private static String versions(long installation) {return "[{\"reference\":{\"origin\":\"PREPARED\",\"preparation\":{\"installationId\":\""+installation+"\"}}}]";}

    private void assertStatus(long app, PublicationStatus status) {
        assertThat(repository.findPublicationSummaries(app, List.of(101L), "test", true).get(101L).status()).isEqualTo(status);
    }
}
