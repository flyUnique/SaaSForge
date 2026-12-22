package io.saasforge.app.iam;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.IamTenantMapper;
import io.saasforge.iam.adapter.persistence.mybatis.tenant.MybatisPlusIamTenantRepository;
import io.saasforge.iam.port.IamTenantCandidate;
import io.saasforge.iam.port.IamTenantCandidatePage;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class IamTenantCandidatesPostgresTest {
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
        jdbc.execute("insert into sys_tenant values (2098227000000000002,'a','Alpha','ACTIVE'),(2,'b','Beta','DISABLED'),(3,'c','Gamma','ACTIVE'),(4,'d','Delta','ACTIVE'),(5,'percent','100%_Company','ACTIVE')");
        jdbc.execute("insert into sys_tenant_app values (2098227000000000002,11,'ACTIVE'),(2098227000000000002,22,'DISABLED'),(2,11,'ACTIVE'),(3,11,'DISABLED'),(4,22,'ACTIVE'),(5,11,'ACTIVE')");
        var config = new MybatisConfiguration();
        config.addMapper(IamTenantMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        sessions = factory.getObject();
    }

    @Test
    void pagesWithinCurrentAppAndComputesAvailabilityFromBothStatuses() {
        IamTenantCandidatePage first = search(11L, null, List.of(), 0, 2);
        assertThat(first.total()).isEqualTo(4);
        assertThat(first.items()).extracting(IamTenantCandidate::tenantId).containsExactly(2098227000000000002L, 2L);
        assertThat(first.items()).extracting(IamTenantCandidate::available).containsExactly(true, false);
        assertThat(search(11L, null, List.of(), 2, 2).items()).extracting(IamTenantCandidate::tenantId).containsExactly(3L, 5L);
        assertThat(search(22L, null, List.of(), 0, 20).items()).extracting(IamTenantCandidate::tenantId).containsExactly(2098227000000000002L, 4L);
        assertThat(search(22L, null, List.of(), 0, 20).items()).extracting(IamTenantCandidate::available).containsExactly(false, true);
        assertThat(search(33L, null, List.of(), 0, 20).items()).isEmpty();
    }

    @Test
    void selectedIdHydrationCannotReadAnotherAppAndSearchIsLiteralCaseInsensitive() {
        assertThat(search(11L, null, List.of(4L, 2098227000000000002L), 0, 20).items())
                .extracting(IamTenantCandidate::tenantId).containsExactly(2098227000000000002L);
        assertThat(search(11L, "ALP", List.of(), 0, 20).items()).extracting(IamTenantCandidate::tenantName).containsExactly("Alpha");
        assertThat(search(11L, "%_", List.of(), 0, 20).items()).extracting(IamTenantCandidate::tenantId).containsExactly(5L);
        assertThat(search(11L, "' or 1=1 --", List.of(), 0, 20).total()).isZero();
    }

    private IamTenantCandidatePage search(Long appId, String keyword, List<Long> ids, long offset, int limit) {
        try (var session = sessions.openSession()) {
            return new MybatisPlusIamTenantRepository(session.getMapper(IamTenantMapper.class))
                    .pageCandidates(appId, keyword, ids, offset, limit);
        }
    }
}
