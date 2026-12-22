package io.saasforge.audit.adapter.event;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.audit.adapter.persistence.mybatis.AuditLogMapper;
import io.saasforge.audit.adapter.persistence.mybatis.MybatisPlusAuditLogRepository;
import io.saasforge.audit.application.SynchronousAuditRecordWriter;
import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import io.saasforge.audit.event.AuditRecordEvent;
import io.saasforge.audit.event.AuditRetentionClass;
import io.saasforge.security.ExecutionScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AuditSynchronousPostgresTest {
    @Test
    void synchronousAuditJoinsRollbackRejectsReadOnlyAndPreservesPolicyAndScope() throws Exception {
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
            var writer = new SynchronousAuditRecordWriter(repository,
                    new AuditRecordEventMapper(), manager);
            var transaction = new TransactionTemplate(manager);
            var now = Instant.parse("2026-10-09T00:00:00Z");
            var event = event(11L, now, Map.of("sourceAction", "UPDATE"));
            assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                jdbc.update("insert into audit_commit_probe(id) values (1)");
                writer.append(event);
                assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isEqualTo(1L);
                throw new IllegalStateException("rollback");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from audit_commit_probe", Long.class)).isZero();
            // A repository write failure must roll back the caller's business mutation.
            jdbc.execute("create function reject_audit_probe() returns trigger language plpgsql as $$ begin raise exception 'audit unavailable'; end $$");
            jdbc.execute("create trigger reject_audit before insert on audit_log for each row execute function reject_audit_probe()");
            assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                jdbc.update("insert into audit_commit_probe(id) values (2)");
                writer.append(event);
            })).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("select count(*) from audit_commit_probe",Long.class)).isZero();
            jdbc.execute("drop trigger reject_audit on audit_log");
            var readOnly = new TransactionTemplate(manager);
            readOnly.setReadOnly(true);
            assertThatThrownBy(() -> readOnly.executeWithoutResult(status -> writer.append(event)))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("read-only");
            PlatformSchemaFixture.seedScope(source,12L,1L);
            writer.append(event);
            writer.append(event(12L,now,Map.of("sourceAction","UPDATE")));
            assertThat(jdbc.queryForList("select source_app_id from audit_log order by source_app_id",Long.class)).containsExactly(11L,12L);
            assertThat(jdbc.queryForObject("select retention_until from audit_log where source_app_id=11",java.sql.Timestamp.class).toInstant())
                    .isEqualTo(now.plusSeconds(730L*24*60*60));
            for (long app : new long[]{11L, 12L}) {
                var scopedEvent = event(app, now, Map.of("sourceAction", "UPDATE"));
                var envelope = new io.saasforge.event.model.EventEnvelope("same-event", scopedEvent.eventType(),
                        scopedEvent.schemaVersion(), scopedEvent.aggregateType(), scopedEvent.aggregateId(), now,
                        scopedEvent.payload(), scopedEvent.eventContext().values());
                var record = new AuditRecordEventMapper().toRecord(envelope);
                repository.append(record);
                repository.append(record);
            }
            assertThat(jdbc.queryForList("select source_app_id from audit_log where event_id='same-event' order by source_app_id", Long.class))
                    .containsExactly(11L, 12L);
            assertThatThrownBy(() -> writer.append(event(11L,now,Map.of("accessToken","secret"))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(jdbc.queryForObject("select count(*) from audit_log",Long.class)).isEqualTo(4L);
        }
    }
    private AuditRecordEvent event(Long app, Instant now, Map<String,Object> payload) {
        return new AuditRecordEvent(ExecutionScope.APP,app,1L,"SYS_USER",8L,"Operator","configuration.updated",
                "configuration","27",null,AuditOutcome.SUCCESS,null,now,null,null,null,
                AuditPayloadSensitivity.INTERNAL,AuditPayloadPersistencePolicy.SUMMARY_ONLY,
                AuditRetentionClass.SECURITY,null,payload);
    }
}
