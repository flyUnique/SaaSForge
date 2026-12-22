package io.saasforge.credential.testsupport;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialActionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialRecordMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialSecretMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialVersionMapper;
import io.saasforge.credential.adapter.persistence.mybatis.credential.MybatisCredentialRepository;
import io.saasforge.credential.adapter.transaction.SpringCredentialUnitOfWork;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.apache.ibatis.mapping.Environment;
import org.flywaydb.core.Flyway;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** A real migrated PostgreSQL and all module mappers; reusable by protocol/concurrency tests. */
public final class CredentialPostgresFixture implements AutoCloseable {
    private final PostgreSQLContainer database = new PostgreSQLContainer("postgres:18-alpine");
    public final DriverManagerDataSource source;
    public final SqlSessionTemplate sql;
    public final JdbcTemplate jdbc;
    public final MybatisCredentialRepository records;
    public final SpringCredentialUnitOfWork transactions;

    public CredentialPostgresFixture() throws Exception {
        database.start();
        try {
            source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:saasforge-test-schema").load().migrate();
            PlatformSchemaFixture.seedScope(source, 1L, 1L);
            PlatformSchemaFixture.seedScope(source, 2L, 1L);
            PlatformSchemaFixture.seedScope(source, 1L, 2L);
            jdbc = new JdbcTemplate(source);
            var configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.setEnvironment(new Environment("credential-test", new SpringManagedTransactionFactory(), source));
            var pagination = new MybatisPlusInterceptor();
            pagination.addInnerInterceptor(new PaginationInnerInterceptor(com.baomidou.mybatisplus.annotation.DbType.POSTGRE_SQL));
            configuration.addInterceptor(pagination);
            configuration.addMapper(CredentialRecordMapper.class);
            configuration.addMapper(CredentialVersionMapper.class);
            configuration.addMapper(CredentialSecretMapper.class);
            configuration.addMapper(CredentialActionMapper.class);
            configuration.addMapper(io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialBindingMapper.class);
            configuration.addMapper(io.saasforge.credential.adapter.persistence.mybatis.credential.CredentialUseLogMapper.class);
            configuration.addMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthClientRegistrationMapper.class);
            configuration.addMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthConnectionMapper.class);
            configuration.addMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthRefreshGrantMapper.class);
            configuration.addMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenSetMapper.class);
            configuration.addMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthTokenOperationMapper.class);
            configuration.addMapper(io.saasforge.credential.adapter.persistence.mybatis.oauth.OAuthAuthorizationAttemptMapper.class);
            sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
            records = new MybatisCredentialRepository(sql.getMapper(CredentialRecordMapper.class),
                    sql.getMapper(CredentialVersionMapper.class), sql.getMapper(CredentialSecretMapper.class),
                    sql.getMapper(CredentialActionMapper.class),new io.saasforge.credential.adapter.maintenance.JdbcCredentialEnvelopeStore(new org.springframework.jdbc.core.JdbcTemplate(source)));
            transactions = new SpringCredentialUnitOfWork(new DataSourceTransactionManager(source));
        } catch (Exception ex) {
            database.close();
            throw ex;
        }
    }

    @Override public void close() { database.close(); }
}
