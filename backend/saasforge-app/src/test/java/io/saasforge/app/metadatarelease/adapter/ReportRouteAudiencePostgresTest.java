package io.saasforge.app.metadatarelease.adapter;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.IamTenantMapper;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.MybatisPlusIamTenantRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class ReportRouteAudiencePostgresTest {

    @Container
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");

    private SqlSessionFactory sessions;

    @BeforeEach
    void schema() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("drop table if exists sys_tenant_app, sys_tenant");
        jdbc.execute("create table sys_tenant(id bigint primary key, tenant_code text, tenant_name text, status text)");
        jdbc.execute("create table sys_tenant_app(tenant_id bigint, app_id bigint, status text, primary key(tenant_id, app_id))");
        jdbc.execute("""
                insert into sys_tenant values
                    (2098227000000000002, 'shared', 'Shared tenant', 'ACTIVE'),
                    (2, 'disabled', 'Disabled tenant', 'DISABLED'),
                    (3, 'disabled-link', 'Disabled App link', 'ACTIVE'),
                    (4, 'second-app', 'Second App tenant', 'ACTIVE'),
                    (5, 'first-app', 'First App tenant', 'ACTIVE'),
                    (6, 'unlinked', 'Unlinked tenant', 'ACTIVE')
                """);
        jdbc.execute("""
                insert into sys_tenant_app values
                    (2098227000000000002, 11, 'ACTIVE'),
                    (2098227000000000002, 22, 'DISABLED'),
                    (2, 11, 'ACTIVE'),
                    (3, 11, 'DISABLED'),
                    (4, 22, 'ACTIVE'),
                    (5, 11, 'ACTIVE')
                """);
        var configuration = new MybatisConfiguration();
        configuration.addMapper(IamTenantMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        sessions = factory.getObject();
    }

    @Test
    void snapshotsOnlyActiveTenantsWithAnActiveAssociationToTheRequestedApp() {
        try (var session = sessions.openSession()) {
            var adapter = new MybatisPlusIamTenantRepository(session.getMapper(IamTenantMapper.class));

            assertThat(adapter.findActiveTenantIdsByAppId(11L)).containsExactlyInAnyOrder(2098227000000000002L, 5L);
            assertThat(adapter.findActiveTenantIdsByAppId(22L)).containsExactly(4L);
            assertThat(adapter.findActiveTenantIdsByAppId(33L)).isEmpty();
        }
    }

    @Test
    void refusesMissingAppInsteadOfFallingBackToAnyTenantScope() {
        try (var session = sessions.openSession()) {
            var repository = new MybatisPlusIamTenantRepository(session.getMapper(IamTenantMapper.class));

            assertThatThrownBy(() -> repository.findActiveTenantIdsByAppId(null))
                    .isInstanceOf(NullPointerException.class);
        }
    }
}
