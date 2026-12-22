package io.saasforge.fileparsing.application.pipeline;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

/** Real PostgreSQL and default MyBatis session caching, without application or storage fixtures. */
@Testcontainers
class FileParseStageTransactionsPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");

    private static JdbcTemplate jdbc;
    private static DataSourceTransactionManager transactionManager;
    private static ProcessFixtureMapper mapper;
    private static FileParseStageTransactions transactions;

    @BeforeAll
    static void initialize() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        // Technical process fixture: no business actor, user data, or physical cross-table relationships.
        jdbc.execute("""
                create table file_parse_process_fixture (
                    tenant_id bigint not null,
                    source_app_id bigint not null,
                    process_id bigint not null,
                    stage_value integer not null,
                    primary key (tenant_id, source_app_id, process_id)
                )
                """);
        transactionManager = new DataSourceTransactionManager(source);
        var configuration = new MybatisConfiguration();
        configuration.addMapper(ProcessFixtureMapper.class);
        assertThat(configuration.getLocalCacheScope()).isEqualTo(LocalCacheScope.SESSION);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        mapper = new SqlSessionTemplate(factory.getObject()).getMapper(ProcessFixtureMapper.class);
        var proxy = new ProxyFactory(new FileParseStageTransactions());
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(transactionManager, new AnnotationTransactionAttributeSource()));
        transactions = (FileParseStageTransactions) proxy.getProxy();
    }

    @BeforeEach
    void resetProcessFixtures() {
        jdbc.execute("truncate file_parse_process_fixture");
    }

    @Test
    void snapshotReadsCommittedStageChangesDespiteAnOuterNonTransactionalSessionCache() {
        seed(11L, 21L, 1L, 10);
        var outer = new TransactionTemplate(transactionManager);
        outer.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        outer.executeWithoutResult(status -> {
            assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isTrue();
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(mapper.read(11L, 21L, 1L)).isEqualTo(10);
            assertThat(transactions.readSnapshot(() -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
                return mapper.read(11L, 21L, 1L);
            })).isEqualTo(10);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

            transactions.execute(() -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(mapper.update(11L, 21L, 1L, 20)).isEqualTo(1);
                return null;
            });
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            // The suspended outer SqlSession still holds its original cache entry.
            assertThat(mapper.read(11L, 21L, 1L)).isEqualTo(10);
            assertThat(transactions.readSnapshot(() -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
                return mapper.read(11L, 21L, 1L);
            })).isEqualTo(20);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isTrue();
        });
        assertThat(mapper.read(11L, 21L, 1L)).isEqualTo(20);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
    }

    @Test
    void snapshotJoinsAnExistingWriteTransactionAndDoesNotCommitItsPendingProcess() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            seed(11L, 21L, 2L, 30);
            assertThat(transactions.readSnapshot(() -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isFalse();
                return mapper.read(11L, 21L, 2L);
            })).isEqualTo(30);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            status.setRollbackOnly();
        });
        assertThat(mapper.read(11L, 21L, 2L)).isNull();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_process_fixture", Long.class)).isZero();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @Test
    void snapshotsKeepTheSameProcessIdIsolatedByBothAppAndTenant() {
        seed(11L, 21L, 3L, 40);
        seed(11L, 22L, 3L, 50);
        seed(12L, 21L, 3L, 60);
        assertThat(transactions.readSnapshot(() -> mapper.read(11L, 21L, 3L))).isEqualTo(40);
        assertThat(transactions.readSnapshot(() -> mapper.read(11L, 22L, 3L))).isEqualTo(50);
        assertThat(transactions.readSnapshot(() -> mapper.read(12L, 21L, 3L))).isEqualTo(60);
        assertThat(transactions.readSnapshot(() -> mapper.read(12L, 22L, 3L))).isNull();
    }

    private static void seed(long tenantId, long sourceAppId, long processId, int stageValue) {
        jdbc.update("""
                insert into file_parse_process_fixture (tenant_id, source_app_id, process_id, stage_value)
                values (?, ?, ?, ?)
                """, tenantId, sourceAppId, processId, stageValue);
    }

    public interface ProcessFixtureMapper {
        @Select("""
                select stage_value from file_parse_process_fixture
                where tenant_id = #{tenantId} and source_app_id = #{sourceAppId} and process_id = #{processId}
                """)
        Integer read(@Param("tenantId") long tenantId, @Param("sourceAppId") long sourceAppId,
                     @Param("processId") long processId);

        @Update("""
                update file_parse_process_fixture set stage_value = #{stageValue}
                where tenant_id = #{tenantId} and source_app_id = #{sourceAppId} and process_id = #{processId}
                """)
        int update(@Param("tenantId") long tenantId, @Param("sourceAppId") long sourceAppId,
                   @Param("processId") long processId, @Param("stageValue") int stageValue);
    }
}
