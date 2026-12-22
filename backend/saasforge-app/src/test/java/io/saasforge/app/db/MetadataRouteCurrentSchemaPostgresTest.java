package io.saasforge.app.db;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
@Testcontainers(disabledWithoutDocker = true)
class MetadataRouteCurrentSchemaPostgresTest {
    @Container static final PostgreSQLContainer DATABASE=new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;
    @BeforeAll static void migrate() {
        Flyway.configure().dataSource(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword()).locations("classpath:db/migration").load().migrate();
        jdbc=new JdbcTemplate(new DriverManagerDataSource(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword()));
    }
    @Test void ownsExactlyOneRoutingStorageContractAndKeepsRuntimeScopeWithoutPhysicalForeignKeys() {
        for(String table:java.util.List.of("report_release_binding","report_managed_request","metadata_rollout_policy","metadata_rollout_revision","metadata_rollout_root","metadata_rollout_tenant")) assertThat(jdbc.queryForObject("select to_regclass(?)",String.class,table)).isNull();
        for (String table : java.util.List.of("report_execution", "report_schedule")) {
            assertThat(jdbc.queryForList("""
                    select column_name from information_schema.columns
                    where table_schema=current_schema() and table_name=?
                    and column_name in ('source_app_id','tenant_id','route_binding_id')
                    """, String.class, table)).containsExactlyInAnyOrder("source_app_id", "tenant_id", "route_binding_id");
            assertThat(jdbc.queryForObject("""
                    select count(*) from pg_constraint where conrelid=?::regclass and contype='f'
                    """, Integer.class, table)).isZero();
        }
    }
    @Test void globalOwnerHasIndependentSourceAppAndRuntimeTenantWithoutAnAppDefault() {
        insert(1,"GLOBAL",null,null,11,21); insert(2,"GLOBAL",null,null,12,21);insert(3,"GLOBAL",null,null,11,22);
        assertThat(jdbc.queryForObject("select count(*) from metadata_version_route_binding where metadata_scope='GLOBAL'",Integer.class)).isEqualTo(3);
        assertThatThrownBy(()->insert(4,"APP",12L,null,11,21)).hasMessageContaining("ck_route_binding_owner");
        assertThatThrownBy(()->insert(5,"TENANT",11L,22L,11,21)).hasMessageContaining("ck_route_binding_owner");
        assertThatThrownBy(()->insert(6,"GLOBAL",11L,null,11,21)).hasMessageContaining("ck_route_binding_owner");
    }
    static void insert(long id,String scope,Long app,Long ownerTenant,long source,long tenant) {
        jdbc.update("insert into metadata_version_route_binding(id,metadata_scope,app_id,owner_tenant_id,source_app_id,tenant_id,environment_code,resource_type,resource_key,idempotency_key,request_fingerprint,requested_by_type,requested_by,decision_json,bound_at) values (?,?,?,?,?,?,'test','TEST','resource','same',repeat('a',64),'SYS_USER',7,'{}'::jsonb,now())",id,scope,app,ownerTenant,source,tenant);
    }
}
