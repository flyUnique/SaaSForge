package io.saasforge.messaging.adapter.persistence.mybatis;

import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.util.ArrayList;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PersistentMessagingPermissionPostgresTest {
    @Test void messagingCapabilitiesAreExplicitGlobalCatalogEntriesWithNoAutomaticRoleGrants() throws Exception {
        try (var database=new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();var source=new DriverManagerDataSource(database.getJdbcUrl(),database.getUsername(),database.getPassword());
            PlatformSchemaFixture.initialize(source);var jdbc=new JdbcTemplate(source);var expected=new ArrayList<String>();
            for (String action:List.of("read","write","activate","disable","archive","test")) expected.add("messaging:connection:"+action);
            for (String action:List.of("read","write","activate","disable","archive","default","use")) expected.add("messaging:binding:"+action);
            for (String action:List.of("read","write","activate","disable","archive","drain")) expected.add("messaging:subscription:"+action);
            assertThat(jdbc.queryForList("select permission_code from sys_permission where permission_code like 'messaging:%' and permission_type='API'",String.class))
                    .containsExactlyInAnyOrderElementsOf(expected);
            assertThat(jdbc.queryForList("select permission_code from sys_permission where permission_code like 'messaging:%' and permission_type='MENU'",String.class))
                    .containsExactlyInAnyOrder("messaging:connection:*","messaging:binding:*","messaging:subscription:*");
            assertThat(jdbc.queryForObject("""
                    select count(*) from sys_permission where permission_code like 'messaging:%' and
                    (metadata_scope<>'GLOBAL' or app_id is not null or tenant_id is not null or api_key_enabled or api_key_risk_level<>'FORBIDDEN'
                    or created_by_type<>'SYSTEM' or created_by_id is not null or created_execution_reference not like 'migration:V%')
                    """,Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from sys_role_permission r join sys_permission p on p.id=r.permission_id where p.permission_code like 'messaging:%'",Long.class)).isZero();
        }
    }
}
