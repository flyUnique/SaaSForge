package io.saasforge.audit.adapter.event;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.audit.adapter.persistence.mybatis.AuditLogMapper;
import io.saasforge.audit.adapter.persistence.mybatis.MybatisPlusAuditLogRepository;
import io.saasforge.audit.autoconfigure.AuditRuntimeAutoConfiguration;
import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import io.saasforge.audit.event.AuditRecordEvent;
import io.saasforge.audit.event.AuditRetentionClass;
import io.saasforge.audit.port.AuditLogRepository;
import io.saasforge.event.publisher.DefaultEventPublisher;
import io.saasforge.security.ExecutionScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class AuditAfterCommitPostgresTest {
    @Test
    void auditAfterCommitPersistsIndependentlyAndDoesNotEmitForRolledBackBusinessWork() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:18-alpine"); var source = new HikariDataSource()) {
            database.start();
            source.setJdbcUrl(database.getJdbcUrl());
            source.setUsername(database.getUsername());
            source.setPassword(database.getPassword());
            source.setMaximumPoolSize(3);
            PlatformSchemaFixture.initialize(source);
            PlatformSchemaFixture.seedScope(source, 11L, 1L);
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("create table audit_commit_probe(id bigint primary key)");
            var configuration = new MybatisConfiguration();
            configuration.addMapper(AuditLogMapper.class);
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setConfiguration(configuration);
            var repository = new MybatisPlusAuditLogRepository(
                    new SqlSessionTemplate(factory.getObject()).getMapper(AuditLogMapper.class), new tools.jackson.databind.json.JsonMapper());
            var manager = new DataSourceTransactionManager(source);
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AuditRuntimeAutoConfiguration.class))
                    .withBean(AuditLogRepository.class, () -> repository)
                    .withBean(PlatformTransactionManager.class, () -> manager)
                    .withBean(ObjectMapper.class, ObjectMapper::new)
                    .run(context -> {
                        assertThat(context).hasSingleBean(AuditRecordEventListener.class);
                        var sequence = new AtomicInteger();
                        var now = Instant.parse("2026-10-01T00:00:00Z");
                        var publisher = new DefaultEventPublisher(List.of(context.getBean(AuditRecordEventListener.class)),
                                (name, envelope) -> { throw new AssertionError("unexpected async dispatcher"); },
                                (name, envelope) -> { throw new AssertionError("unexpected outbox dispatcher"); },
                                () -> "audit-commit-" + sequence.incrementAndGet(), Clock.fixed(now, ZoneOffset.UTC),
                                (name, mode, envelope, failure) -> { throw new AssertionError("audit listener failed", failure); });
                        var transaction = new TransactionTemplate(manager);
                        var event = new AuditRecordEvent(ExecutionScope.APP, 11L, 1L, "SYS_USER", 8L, "Operator",
                                "metadata.snapshot.created", "metadata_snapshot", "2105404636205678594", null,
                                AuditOutcome.SUCCESS, null, now, "trace-audit-commit", null, null,
                                AuditPayloadSensitivity.INTERNAL, AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                                AuditRetentionClass.OPERATIONAL, null, Map.of("sourceAction", "CREATE_DATASET",
                                        "auditOutcome", "SUCCESS", "versionId", "2105404636205678594"));
                        transaction.executeWithoutResult(status -> {
                            jdbc.update("insert into audit_commit_probe(id) values (1)");
                            publisher.publish(event, event.eventContext());
                            // A later completion participant may roll back work on the already committed outer resource.
                            var outerConnection = org.springframework.jdbc.datasource.DataSourceUtils.getConnection(source);
                            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                                    new org.springframework.transaction.support.TransactionSynchronization() {
                                        @Override public void afterCommit() {
                                            try { outerConnection.rollback(); }
                                            catch (java.sql.SQLException failure) { throw new IllegalStateException(failure); }
                                        }
                                    });
                            assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isZero();
                        });
                        assertThat(jdbc.queryForObject("select count(*) from audit_commit_probe", Long.class)).isEqualTo(1L);
                        assertThat(jdbc.queryForObject("select count(*) from audit_log where event_id='audit-commit-1'", Long.class))
                                .isEqualTo(1L);
                        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                            jdbc.update("insert into audit_commit_probe(id) values (2)");
                            publisher.publish(event, event.eventContext());
                            throw new IllegalStateException("business rollback");
                        })).isInstanceOf(IllegalStateException.class);
                        assertThat(jdbc.queryForObject("select count(*) from audit_commit_probe", Long.class)).isEqualTo(1L);
                        assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isEqualTo(1L);
                    });
        }
    }
}
