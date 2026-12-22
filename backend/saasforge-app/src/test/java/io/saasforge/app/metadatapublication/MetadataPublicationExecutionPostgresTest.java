package io.saasforge.app.metadatapublication;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.port.MetadataRevisionReader;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationService;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
class MetadataPublicationExecutionPostgresTest {
    @Container static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:16-alpine");
    static final Instant NOW = Instant.parse("2026-10-02T12:00:00Z");
    static JdbcTemplate jdbc;
    static DataSourceTransactionManager transactions;

    @BeforeAll static void setup() throws Exception {
        var ds = new PooledDataSource("org.postgresql.Driver", DB.getJdbcUrl(), DB.getUsername(), DB.getPassword());
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(ds);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds, 2L, 9L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds, 3L, 10L);
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("create table publication_test_native_effect(id bigint primary key, app_id bigint not null)");
        jdbc.execute("alter table audit_log add constraint publication_test_no_central_write check(false) not valid");
        transactions = new DataSourceTransactionManager(ds);
    }

    @BeforeEach void reset() { jdbc.execute("truncate audit_log, publication_test_native_effect"); }

    @Test void nativeTransactionsCommitAcrossTwoAppsWithoutCentralWritesOrAnOuterCoordinatorTransaction() {
        for (long app : new long[] {2L, 3L}) {
            var context = context(app, app == 2L ? 9L : 10L);
            var identity = new MetadataIdentity(MetadataScope.APP, app, "TEST_CONFIG", "alpha");
            service(context, identity, false).execute(context, identity, app, MetadataPublicationModels.Action.PUBLISH, "exact", " validated configuration ");
        }
        assertThat(jdbc.queryForList("select app_id from publication_test_native_effect order by app_id", Long.class)).containsExactly(2L, 3L);
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
    }

    @Test void responseReadFailurePreservesCommittedNativeEffectAndSignalsThatRetryRequiresInspection() {
        var context = context(2L, 9L);
        var identity = new MetadataIdentity(MetadataScope.APP, 2L, "TEST_CONFIG", "alpha");
        assertThatThrownBy(() -> service(context, identity, true).execute(context, identity, 2L,
                MetadataPublicationModels.Action.PUBLISH, "exact", "validated configuration"))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, failure -> {
                    assertThat(failure.errorCode()).isEqualTo("METADATA_PUBLICATION_RESULT_STATE_UNAVAILABLE");
                    assertThat(failure.details()).containsEntry("nativeCallSucceeded", true)
                            .containsEntry("actionMayHaveCommitted", true).containsEntry("resultRevisionId", 2L);
                });
        assertThat(jdbc.queryForObject("select count(*) from publication_test_native_effect where app_id=2", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
    }

    private MetadataPublicationService service(SecurityContext context, MetadataIdentity identity, boolean failResponseRead) {
        var reader = mock(MetadataRevisionReader.class);
        var revision = new MetadataRevision(context.appId(), identity, 1, null, null, null, null, 42L,
                context.appId(), context.tenantId(), NOW, "DRAFT", false, "exact", null);
        if (failResponseRead) when(reader.get(context, identity, context.appId())).thenReturn(revision).thenThrow(new IllegalStateException("state unavailable"));
        else when(reader.get(context, identity, context.appId())).thenReturn(revision);
        var provider = new MetadataPublicationProvider() {
            @Override public String resourceType() { return "TEST_CONFIG"; }
            @Override public List<MetadataPublicationModels.Capability> actions(SecurityContext original, MetadataRevision exact) {
                return List.of(new MetadataPublicationModels.Capability(MetadataPublicationModels.Action.PUBLISH, "发布", true, null));
            }
            @Override public Long execute(SecurityContext original, MetadataRevision exact, MetadataPublicationModels.Action action, String reason) {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                assertThat(original).isSameAs(context);
                assertThat(reason).isEqualTo("validated configuration");
                new TransactionTemplate(transactions).executeWithoutResult(status ->
                        jdbc.update("insert into publication_test_native_effect values (?,?)", exact.id(), original.appId()));
                return exact.id();
            }
        };
        return new MetadataPublicationService(reader, List.of(provider));
    }

    private SecurityContext context(Long app, Long tenant) {
        return new SecurityContext(new TenantContext(tenant, "t", "ADMIN", "Tenant", 1), new AppContext(app, "app", "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Publisher", "INTERNAL"), Set.of(), Set.of(), List.of(), "trace-publication");
    }
}
