package io.saasforge.app.metadatarelease;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentCapabilityMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentCapabilityVersionMapper;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.AgentMetadataEntityConverter;
import io.saasforge.agent.adapter.persistence.mybatis.metadata.MybatisAgentCapabilityRepository;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AgentMetadataOwnerLookupPostgresTest {
    @Test
    void exactOwnerHistoryAndWritesStaySeparateFromTenantVisibility() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            PlatformSchemaFixture.initialize(source);
            PlatformSchemaFixture.seedScope(source, 11L, 21L);
            PlatformSchemaFixture.seedScope(source, 12L, 21L);
            PlatformSchemaFixture.seedScope(source, 11L, 22L);
            var jdbc = new JdbcTemplate(source);
            var configuration = new MybatisConfiguration();
            configuration.addMapper(AgentCapabilityMapper.class);
            configuration.addMapper(AgentCapabilityVersionMapper.class);
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setConfiguration(configuration);
            var session = new SqlSessionTemplate(factory.getObject());
            var repository = new MybatisAgentCapabilityRepository(session.getMapper(AgentCapabilityMapper.class),
                    session.getMapper(AgentCapabilityVersionMapper.class), new AgentMetadataEntityConverter());
            var owners = new MetadataOwner[]{MetadataOwner.app(11L), MetadataOwner.tenant(11L, 21L),
                    MetadataOwner.app(12L), MetadataOwner.tenant(12L, 21L), MetadataOwner.tenant(11L, 22L)};
            for (int i = 0; i < owners.length; i++) {
                long id = 100L + i;
                var owner = owners[i];
                jdbc.update("""
                        insert into agent_capability(id,app_id,tenant_id,capability_code,capability_name,
                            capability_kind,status,created_by,created_at,updated_at,version_no)
                        values(?,?,?,'same_code',?,'TOOL','ACTIVE',31,now(),now(),0)
                        """, id, owner.appId(), owner.tenantId(), "Owner " + i);
                jdbc.update("""
                        insert into agent_capability_version(id,app_id,tenant_id,capability_id,capability_version,
                            capability_kind,execution_target,status,input_schema,output_schema,data_classification,
                            required_permissions,allowed_principal_types,allowed_authentication_methods,audiences,
                            risk_level,minimum_approval_mode,idempotency_mode,retry_policy_payload,cost_model_payload,
                            timeout_millis,max_input_bytes,max_output_bytes,content_hash,created_by,created_at,updated_at,version_no)
                        values(?,?,?,?,1,'TOOL','LOCAL_TRUSTED','STAGED','{}','{}','INTERNAL','["test:read"]','["SYS_USER"]',
                            '["BEARER"]','["ADMIN"]','READ_ONLY','NONE','IDEMPOTENT','{}','{}',1000,1000,1000,repeat('a',64),31,now(),now(),0)
                        """, id + 1000, owner.appId(), owner.tenantId(), id);
                assertThat(repository.findExactByCode(owner, "same_code").orElseThrow().id()).isEqualTo(id);
                assertThat(repository.countExactHistory(owner, id)).isOne();
                assertThat(repository.findExactHistory(owner, id, id + 1000).orElseThrow().scope()).isEqualTo(owner);
                assertThat(repository.pageExactHistory(owner, id, 0, 10)).hasSize(1);
                var other = owners[(i + 1) % owners.length];
                assertThat(repository.findExactById(other, id)).isEmpty();
                assertThat(repository.findExactHistory(other, id, id + 1000)).isEmpty();
                assertThat(repository.countExactHistory(other, id)).isZero();
                var row = repository.findExactById(owner, id).orElseThrow();
                var forged = new io.saasforge.agent.core.capability.AgentCapability(row.id(), other, row.code(),
                        "Wrong owner", row.kind(), row.status(), row.createdBy(), row.createdAt(), 31L,
                        row.updatedAt(), row.versionNo() + 1);
                assertThat(repository.updateIfVersionMatches(forged, 0)).isFalse();
                new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(ignored -> {
                    repository.lockExactHistory(owner, id);
                    assertThat(repository.countExactHistory(owner, id)).isOne();
                });
            }
            assertThat(repository.findVisibleByCode(new AgentMetadataLookup(11L, 21L), "same_code").orElseThrow().id()).isEqualTo(101L);
            assertThat(repository.findVisibleByCode(new AgentMetadataLookup(12L, 21L), "same_code").orElseThrow().id()).isEqualTo(103L);
            assertThat(repository.findVisibleByCode(new AgentMetadataLookup(11L, 22L), "same_code").orElseThrow().id()).isEqualTo(104L);
            assertThat(repository.findVisibleByCode(new AgentMetadataLookup(11L, 23L), "same_code").orElseThrow().id()).isEqualTo(100L);
            assertThat(repository.findVisibleVersionByRef(new AgentMetadataLookup(11L, 21L), new AgentCapabilityRef("same_code", 1))
                    .orElseThrow().id()).isEqualTo(1101L);
            assertThat(repository.findVisibleVersionByRef(new AgentMetadataLookup(12L, 21L), new AgentCapabilityRef("same_code", 1))
                    .orElseThrow().id()).isEqualTo(1103L);
            assertThatThrownBy(() -> repository.findExactByCode(MetadataOwner.global(), "same_code"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new AgentMetadataLookup(null, 21L)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new AgentMetadataLookup(11L, 0L)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
