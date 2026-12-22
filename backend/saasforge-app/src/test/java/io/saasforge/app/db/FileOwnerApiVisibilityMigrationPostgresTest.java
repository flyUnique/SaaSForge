package io.saasforge.app.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class FileOwnerApiVisibilityMigrationPostgresTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void ownerApiBindingIsAnExplicitAssociationTransportModeWithoutNewForeignKeys() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        var jdbc = new JdbcTemplate(source);
        jdbc.update("""
                insert into file_asset(id,tenant_id,file_code,original_filename,content_type,extension,size_bytes,
                    storage_provider,storage_bucket,object_key,upload_mode,status,sensitivity_level,created_by_type,
                    created_by_id,created_at,updated_at,version_no)
                values(92101,1,'owner-api-file','input.json','application/json','json',2,
                    'TEST','test','owner-api/object','DIRECT','AVAILABLE','RESTRICTED','SYSTEM',null,now(),now(),0)
                """);
        jdbc.update("""
                insert into file_binding(id,tenant_id,source_app_id,file_id,biz_type,biz_id,biz_role,visibility,
                    bound_by_type,bound_by_id,bound_at,bound_execution_reference)
                values(92102,1,1,92101,'OWNER','92103','INPUT','OWNER_API',
                    'SYSTEM',null,now(),'owner-api-session:92103')
                """);
        assertThat(jdbc.queryForObject("select visibility from file_binding where id=92102", String.class)).isEqualTo("OWNER_API");
        assertThat(jdbc.queryForObject("select bound_by_id from file_binding where id=92102", Long.class)).isNull();
        assertThatThrownBy(() -> jdbc.update("update file_binding set visibility='UNREGISTERED' where id=92102"))
                .hasMessageContaining("file_binding_visibility_check");
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f' and connamespace='public'::regnamespace", Integer.class))
                .isZero();
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().validate();
    }
}
