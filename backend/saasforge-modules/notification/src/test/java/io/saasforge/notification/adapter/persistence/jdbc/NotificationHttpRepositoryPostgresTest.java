package io.saasforge.notification.adapter.persistence.jdbc;

import io.saasforge.notification.domain.http.NotificationHttpDelivery;
import io.saasforge.notification.domain.http.NotificationHttpAttempt;
import io.saasforge.notification.domain.http.NotificationHttpPhase;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.util.List;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class NotificationHttpRepositoryPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test void scopedFactsEnforceGenerationAttemptUniquenessAndOptimisticFence() throws Exception {
        var ds = new PGSimpleDataSource(); ds.setURL(POSTGRES.getJdbcUrl()); ds.setUser(POSTGRES.getUsername()); ds.setPassword(POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(ds);
        PlatformSchemaFixture.initialize(ds);
        PlatformSchemaFixture.seedScope(ds, 11L, 7L);
        var repo = new JdbcNotificationHttpRepository(jdbc);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var now = Instant.parse("2026-11-07T01:02:03Z");
        var binding = new NotificationHttpDelivery(1L,11L,7L,20L,30L,40L,0L,50L,0L,"/notify",
                "https://example.com","/base","/base/notify","a".repeat(64),"b".repeat(64),"notification:30",false,1,null,now,now.plusSeconds(300),0L);
        tx.executeWithoutResult(status -> repo.insertDelivery(binding));
        assertThat(repo.findDelivery(12L,7L,30L)).isEmpty();
        assertThat(repo.findDelivery(11L,8L,30L)).isEmpty();
        tx.executeWithoutResult(status -> {
            assertThat(repo.lockDelivery(12L,7L,30L)).isEmpty();
            var locked = repo.lockDelivery(11L,7L,30L).orElseThrow();
            repo.updateDelivery(locked.bindJob(60L),0L);
        });
        assertThat(repo.findJobBindings(11L, 7L, List.of(30L, 31L))).singleElement()
                .satisfies(job -> assertThat(job.activeJobId()).isEqualTo(60L));
        assertThat(repo.findJobBindings(12L, 7L, List.of(30L))).isEmpty();
        assertThat(repo.findJobBindings(11L, 8L, List.of(30L))).isEmpty();
        assertThat(repo.findJobBindings(11L, 7L, List.of())).isEmpty();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> repo.updateDelivery(binding.bindJob(70L),0L)))
                .isInstanceOf(IllegalStateException.class);
        var attempt = NotificationHttpAttempt.prepare(2L,11L,7L,1L,1,60L,1,"call-1",now.plusSeconds(20).plusNanos(789),now);
        tx.executeWithoutResult(status -> repo.insertAttempt(attempt));
        tx.executeWithoutResult(status -> repo.updateAttempt(attempt.dispatched(now),NotificationHttpPhase.PREPARED));
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> repo.updateAttempt(attempt.dispatched(now),NotificationHttpPhase.PREPARED)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(repo.attempts(12L,7L,1L)).isEmpty();
        assertThat(repo.attempts(11L,8L,1L)).isEmpty();
        assertThat(repo.attempts(11L,7L,1L)).singleElement().satisfies(row -> assertThat(row.phase()).isEqualTo(NotificationHttpPhase.DISPATCHED));
        assertThat(repo.attempts(11L,7L,1L).getFirst().deadline()).isEqualTo(attempt.deadline());
        jdbc.update("""
                insert into async_job(job_id,tenant_id,source_app_id,execution_scope,job_type,biz_type,biz_id,trigger_mode,
                    status,max_attempts,next_run_at,created_at,updated_at,requested_by_type,trace_id)
                values(60,7,11,'APP','notification-http','notification','20','THREAD','FAILED',1,now(),now(),now(),'SYSTEM',
                    'notification-http-fixture')
                """);
        var retention=new io.saasforge.notification.adapter.retention.JdbcNotificationHttpRetentionPort(jdbc);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> retention.beforeDelete(io.saasforge.security.ExecutionScope.APP,7L,11L,java.util.List.of(60L))))
                .hasMessageContaining("REFERENCED");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> retention.deleteKnownFacts(11L,7L,java.util.List.of(20L))))
                .hasMessageContaining("UNRESOLVED");
        assertThat(repo.findDelivery(11L,7L,30L)).isPresent();
        tx.executeWithoutResult(status -> {
            var returned=attempt.dispatched(now).returned(200,now);
            repo.updateAttempt(returned,NotificationHttpPhase.DISPATCHED);
            repo.updateAttempt(returned.published(now),NotificationHttpPhase.RETURNED);
            retention.lockJobs(11L,7L,java.util.List.of(20L));
            retention.deleteKnownFacts(11L,7L,java.util.List.of(20L));
            retention.beforeDelete(io.saasforge.security.ExecutionScope.APP,7L,11L,java.util.List.of(60L));
        });
        assertThat(repo.findDelivery(11L,7L,30L)).isEmpty();
        assertThat(repo.attempts(11L,7L,1L)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f'",Integer.class)).isZero();
    }
}
