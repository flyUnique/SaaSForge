package io.saasforge.app.metadatachange.adapter.agent;


import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMetadataEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentPolicyMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentPolicyRepository;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.testsupport.PlatformSchemaFixture;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class AgentPolicyMetadataPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static SqlSessionFactory sessions;
    @BeforeAll static void initialize() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        for (long app : List.of(2L, 3L)) for (long tenant : List.of(9L, 10L)) PlatformSchemaFixture.seedScope(source, app, tenant);
        var configuration = new MybatisConfiguration();
        configuration.addMapper(AgentPolicyMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        sessions = factory.getObject();
    }
    @Test void policyHistoryPagesByExactAppTenantAndTargetWithoutVisibleFallback() {
        try (var session = sessions.openSession(true)) {
            var repository = new MybatisAgentPolicyRepository(session.getMapper(AgentPolicyMapper.class), new AgentMetadataEntityConverter());
            repository.insert(policy(90001L, 2L, null, 1));
            var previous = policy(90002L, 2L, 9L, 1);
            repository.insert(previous);
            assertThat(repository.updateStatusIfVersionMatches(previous.retire(1L, previous.activatedAt().plusSeconds(1)),
                    previous.versionNo())).isTrue();
            repository.insert(policy(90003L, 2L, 9L, 2));
            repository.insert(policy(90004L, 2L, 10L, 1));
            repository.insert(policy(90005L, 3L, 9L, 1));
            var owner = MetadataOwner.tenant(2L, 9L);
            var target = AgentPolicyTarget.forTenant();
            assertThat(repository.countExactHistory(owner, target, "RUNTIME")).isEqualTo(2);
            assertThat(repository.pageExactHistory(owner, target, "RUNTIME", 0, 1)).extracting(AgentPolicy::id).containsExactly(90003L);
            assertThat(repository.pageExactHistory(owner, target, "RUNTIME", 1, 1)).extracting(AgentPolicy::id).containsExactly(90002L);
            assertThat(repository.findExactHistory(owner, target, "RUNTIME", 90001L)).isEmpty();
            assertThat(repository.findExactHistory(owner, target, "RUNTIME", 90004L)).isEmpty();
            assertThat(repository.findExactHistory(owner, target, "RUNTIME", 90005L)).isEmpty();
            assertThat(repository.countExactHistory(owner, AgentPolicyTarget.forCapability(12L), "RUNTIME")).isZero();
            assertThat(repository.findExactHistory(owner, target, "OTHER", 90003L)).isEmpty();
            assertThat(repository.findExactHistory(MetadataOwner.app(2L), AgentPolicyTarget.forApp(), "RUNTIME", 90001L)).isPresent();
        }
    }
    private static AgentPolicy policy(Long id, Long app, Long tenant, int version) {
        var time = Instant.parse("2026-10-02T00:00:00Z");
        return new AgentPolicy(id, io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app, tenant), tenant == null ? AgentPolicyTarget.forApp() : AgentPolicyTarget.forTenant(),
                "RUNTIME", version, new AgentPolicyContent(false, 2, 2, 1, 1000, 1000, 1000, 1000,
                AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE), "a".repeat(64), AgentPolicyStatus.ACTIVE,
                1L, time, 1L, time, null, null, 1L);
    }
}
