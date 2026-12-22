package io.saasforge.app.db;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile.HttpEndpointProfileEntityConverter;
import io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile.HttpEndpointProfileMapper;
import io.saasforge.httpclient.adapter.persistence.mybatis.httpprofile.MybatisPlusHttpEndpointProfileRepository;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfilePageQuery;
import io.saasforge.httpclient.core.service.CreateHttpEndpointProfileCommand;
import io.saasforge.httpclient.core.service.HttpEndpointProfileService;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.mapping.Environment;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class HttpClientMigrationRepositoryPostgresTest {
    @Test
    void maintainsConfigurationAuditAndPermissionReferencesAndIsolatesNewWrites() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:18-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(),database.getUsername(),database.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            PlatformSchemaFixture.seedScope(source,1L,1L);
            jdbc.update("""
                    INSERT INTO http_endpoint_profile
                    (id,app_id,tenant_id,profile_code,profile_name,base_url,allowed_path_patterns,allowed_methods,
                    allowed_header_names,allow_private_network,auth_type,timeout_seconds,status,created_at,updated_at,version_no)
                    VALUES (301,1,1,'historical','Historical','https://example.com','["/*"]','["POST"]','[]',false,'NONE',20,'ACTIVE',now(),now(),4)
                    """);
            jdbc.update("INSERT INTO sys_role(id,tenant_id,role_code,role_name,user_type,status,created_at,updated_at) VALUES (901,1,'HTTP_TEST','HTTP test','INTERNAL','ACTIVE',now(),now())");
            jdbc.update("INSERT INTO sys_role_permission(id,tenant_id,role_id,permission_id,created_at) SELECT 902,1,901,id,now() FROM sys_permission WHERE permission_code='http-client:profile:read' AND metadata_scope='GLOBAL'");
            assertThat(jdbc.queryForObject("""
                    select p.permission_code from sys_role_permission grant_row
                    join sys_permission p on p.id=grant_row.permission_id where grant_row.id=902
                    """, String.class)).isEqualTo("http-client:profile:read");
            assertThat(jdbc.queryForObject("SELECT created_by FROM http_endpoint_profile WHERE id=301",Long.class)).isNull();
            PlatformSchemaFixture.seedScope(source,2L,1L);
            PlatformSchemaFixture.seedScope(source,1L,2L);
            var configuration=new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.setEnvironment(new Environment("http-test",new SpringManagedTransactionFactory(),source));
            var pagination=new MybatisPlusInterceptor();pagination.addInnerInterceptor(new PaginationInnerInterceptor(com.baomidou.mybatisplus.annotation.DbType.POSTGRE_SQL));configuration.addInterceptor(pagination);
            configuration.addMapper(HttpEndpointProfileMapper.class);
            var sql=new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
            var repository=new MybatisPlusHttpEndpointProfileRepository(sql.getMapper(HttpEndpointProfileMapper.class),new HttpEndpointProfileEntityConverter(new tools.jackson.databind.json.JsonMapper()));
            var targetService=new HttpEndpointProfileService(repository,new AtomicLong(1000)::incrementAndGet,Clock.systemUTC(),org.mockito.Mockito.mock(io.saasforge.httpclient.port.HttpProfileAuthenticationPolicyPort.class));
            var transactionAdvice = new org.springframework.transaction.interceptor.TransactionInterceptor(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source), new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource());
            var proxy = new org.springframework.aop.framework.ProxyFactory(targetService);
            proxy.setProxyTargetClass(true);
            proxy.addAdvice(transactionAdvice);
            var service=(HttpEndpointProfileService)proxy.getProxy();
            var first=service.create(context(1L,1L),command(1L,1L));
            var second=service.create(context(2L,1L),command(2L,1L));
            var third=service.create(context(1L,2L),command(1L,2L));
            assertThat(repository.findByCode(1L,1L,"same")).hasValueSatisfying(value->assertThat(value.id()).isEqualTo(first.id()));
            assertThat(repository.findByCode(2L,1L,"same")).hasValueSatisfying(value->assertThat(value.id()).isEqualTo(second.id()));
            assertThat(repository.findByCode(1L,2L,"same")).hasValueSatisfying(value->assertThat(value.id()).isEqualTo(third.id()));
            assertThat(repository.findById(2L,1L,first.id())).isEmpty();
            assertThat(repository.findById(1L,2L,first.id())).isEmpty();
            assertThat(repository.page(new HttpEndpointProfilePageQuery(1L,1L,null,"same",1,20)).items()).hasSize(1);
            var duplicate=io.saasforge.httpclient.core.model.HttpEndpointProfile.create(9999L,1L,1L,"same","Duplicate",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,HttpAuthType.NONE,null,Duration.ofSeconds(20),java.time.Instant.now(),1001L);
            var softly=new org.assertj.core.api.SoftAssertions();
            softly.assertThatThrownBy(()->repository.insert(duplicate)).isInstanceOf(io.saasforge.httpclient.core.service.HttpProfileConflictException.class);
            var duplicateId=io.saasforge.httpclient.core.model.HttpEndpointProfile.create(first.id(),1L,1L,"different-code","Duplicate ID",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,HttpAuthType.NONE,null,Duration.ofSeconds(20),java.time.Instant.now(),1001L);
            softly.assertThatThrownBy(()->repository.insert(duplicateId)).isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
            var authenticated=service.update(context(1L,1L),new io.saasforge.httpclient.core.service.UpdateHttpEndpointProfileCommand(1L,1L,first.id(),"New profile",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,HttpAuthType.BEARER,new io.saasforge.httpclient.core.model.HttpAuthenticationBinding(7L,null,null),Duration.ofSeconds(20),0L,1001L));
            var clearedCommand=new io.saasforge.httpclient.core.service.UpdateHttpEndpointProfileCommand(1L,1L,first.id(),"New profile",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,HttpAuthType.NONE,null,Duration.ofSeconds(20),authenticated.versionNo(),1001L);
            var cleared=service.update(context(1L,1L),clearedCommand);
            softly.assertThat(repository.findById(1L,1L,first.id()).orElseThrow().authentication().credentialBindingId()).isNull();
            softly.assertThat(service.update(context(1L,1L),new io.saasforge.httpclient.core.service.UpdateHttpEndpointProfileCommand(1L,1L,first.id(),"New profile",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,HttpAuthType.NONE,null,Duration.ofSeconds(20),cleared.versionNo(),1001L)).versionNo()).isEqualTo(cleared.versionNo());
            softly.assertAll();
            service.disable(context(1L,1L),1L,1L,301L,4L,1001L);
            assertThat(jdbc.queryForObject("SELECT created_by FROM http_endpoint_profile WHERE id=301",Long.class)).isNull();
            assertThat(jdbc.queryForObject("SELECT updated_by FROM http_endpoint_profile WHERE id=301",Long.class)).isEqualTo(1001L);
            assertThatThrownBy(()->service.disable(context(1L,1L),1L,1L,301L,4L,1001L)).isInstanceOf(io.saasforge.httpclient.core.service.HttpProfileConflictException.class);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE contype='f'",Integer.class)).isZero();
            assertThat(Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate().migrationsExecuted).isZero();
        }
    }
    private static io.saasforge.security.SecurityContext context(Long app, Long tenant) {
        return new io.saasforge.security.SecurityContext(new io.saasforge.security.TenantContext(tenant,"tenant","ORGANIZATION","Tenant",tenant),
                new io.saasforge.security.AppContext(app,"app","App",0L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER,1001L,"Maintainer","INTERNAL"),
                Set.of(),Set.of("http-client:profile:write"),List.of(),"http-test").withSessionId(10L);
    }
    private static CreateHttpEndpointProfileCommand command(Long app,Long tenant) {
        return new CreateHttpEndpointProfileCommand(app,tenant,"same","New profile",URI.create("https://example.com"),List.of("/*"),Set.of("POST"),Set.of(),false,HttpAuthType.NONE,null,Duration.ofSeconds(20),1001L);
    }
}
