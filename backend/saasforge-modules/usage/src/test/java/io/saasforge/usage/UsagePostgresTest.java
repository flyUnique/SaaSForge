package io.saasforge.usage;

import io.saasforge.security.PrincipalType;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.usage.autoconfigure.UsageAutoConfiguration;
import io.saasforge.usage.port.UsageRecorder;
import io.saasforge.usage.port.UsageRetentionPort;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class UsagePostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    static final Instant NOW = Instant.parse("2026-10-09T10:00:00Z");
    static HikariDataSource source;
    static JdbcTemplate jdbc;
    static PlatformTransactionManager manager;
    @BeforeAll static void initialize() throws Exception {
        source = new HikariDataSource();
        source.setJdbcUrl(DATABASE.getJdbcUrl()); source.setUsername(DATABASE.getUsername()); source.setPassword(DATABASE.getPassword());
        source.setMaximumPoolSize(5);
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source,11L,1L); PlatformSchemaFixture.seedScope(source,12L,1L);
        PlatformSchemaFixture.seedScope(source,11L,2L);
        jdbc = new JdbcTemplate(source); manager = new DataSourceTransactionManager(source);
        jdbc.execute("create table usage_probe(id bigint primary key)");
    }
    @AfterAll static void close() { if(source != null) source.close(); }
    @BeforeEach void clear() { jdbc.execute("truncate usage_measurement, usage_record"); jdbc.execute("truncate usage_probe"); }
    void withRecorder(java.util.function.BiConsumer<UsageRecorder, UsageRetentionPort> assertions) {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(UsageAutoConfiguration.class))
                .withBean(JdbcTemplate.class, () -> jdbc).withBean(PlatformTransactionManager.class, () -> manager)
                .run(context -> {
                    assertThat(context).hasSingleBean(UsageRecorder.class);
                    assertions.accept(context.getBean(UsageRecorder.class),context.getBean(UsageRetentionPort.class));
                });
    }
    @Test void storesExactScopeRequesterAndNullVersusZeroIncludingActualSystemExecution() {
        withRecorder((recorder, retention) -> {
            recorder.append(started(1L,11L)); recorder.append(started(2L,12L));
            recorder.append(new UsageRecord(3L,11L,1L,"PROVIDER","resource","resource","operation","op",
                    "EXECUTE",null,PrincipalType.SYSTEM,null,null,NOW,NOW,UsageStatus.SUCCEEDED,null,
                    List.of(new UsageMeasurement("cpu",0L,"PROVIDER_COUNTER")),Map.of("provider","test")));
            assertThat(jdbc.queryForObject("select quantity from usage_measurement where record_id=1 and metric_code='prompt_tokens'",Long.class)).isNull();
            assertThat(jdbc.queryForObject("select quantity from usage_measurement where record_id=3",Long.class)).isZero();
            assertThat(jdbc.queryForObject("select requested_by_id from usage_record where id=3",Long.class)).isNull();
            assertThat(jdbc.queryForObject("select request_session_id from usage_record where id=1",Long.class)).isEqualTo(9L);
            assertThat(jdbc.queryForList("select source_app_id from usage_record order by id",Long.class)).containsExactly(11L,12L,11L);
        });
    }
    @Test void storesExistingRequesterTypesWithoutFabricatingMissingSessionsAndSqlRejectsForgedFacts() {
        withRecorder((recorder, retention) -> {
            for (var type : List.of(PrincipalType.SYS_USER,PrincipalType.CUSTOMER,PrincipalType.SYSTEM)) {
                Long id = 10L + type.ordinal();
                recorder.append(new UsageRecord(id,11L,1L,"SANDBOX","SANDBOX_INSTANCE","1","SANDBOX_OPERATION","op-"+id,
                        "OPERATION_MEASUREMENT",null,type,7L,null,NOW,NOW,UsageStatus.SUCCEEDED,null,
                        List.of(new UsageMeasurement("fileReadBytes",0L,"BYTE")),Map.of("source","runtime")));
            }
            assertThat(jdbc.queryForObject("select count(*) from usage_record where requested_by_id=7 and request_session_id is null",Long.class)).isEqualTo(3L);
            assertThatThrownBy(() -> insertRawRequester(101L,"CUSTOMER",7L,0L))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> insertRawRequester(102L,"ANONYMOUS",7L,null))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
        });
    }
    private void insertRawRequester(Long id, String type, Long actor, Long session) {
        jdbc.update("""
                insert into usage_record(id,source_app_id,tenant_id,source_type,resource_type,resource_id,
                execution_reference_type,execution_reference_id,purpose,requested_by_type,requested_by_id,
                request_session_id,occurred_at,completed_at,status,dimensions,append_fact_digest)
                values (?,11,1,'SANDBOX','SANDBOX_INSTANCE','1','SANDBOX_OPERATION','op','READ',?,?,?,now(),now(),'SUCCEEDED','{}',?)
                """, id,type,actor,session,"a".repeat(64));
    }
    @Test void duplicateAppendValidatesEveryFactAndRemainsIdempotentAfterCompletion() {
        withRecorder((recorder, retention) -> {
            var fact = started(1L,11L);
            recorder.append(fact); recorder.append(fact);
            assertThat(jdbc.queryForObject("select count(*) from usage_record",Long.class)).isEqualTo(1L);
            assertThatThrownBy(() -> recorder.append(started(1L,12L))).isInstanceOf(IllegalStateException.class);
            var changed = new UsageRecord(1L,11L,1L,"EMBEDDING","resource","resource","ingestion","op",
                    "INDEX","fingerprint",PrincipalType.SYS_USER,7L,9L,NOW,null,UsageStatus.STARTED,null,
                    List.of(new UsageMeasurement("input_count",3L,"INPUT"),new UsageMeasurement("prompt_tokens",null,"TOKEN")),Map.of());
            assertThatThrownBy(() -> recorder.append(changed)).isInstanceOf(IllegalStateException.class);
            recorder.complete(11L,1L,1L,completion(0L)); recorder.append(fact);
            assertThat(jdbc.queryForObject("select quantity from usage_measurement where record_id=1 and metric_code='prompt_tokens'",Long.class)).isZero();
        });
    }
    @Test void completionUsesExactScopeStartedCasAndStableMetricIdentity() {
        withRecorder((recorder, retention) -> {
            recorder.append(started(1L,11L));
            assertThat(recorder.complete(12L,1L,1L,completion(8L))).isFalse();
            assertThat(recorder.complete(11L,2L,1L,completion(8L))).isFalse();
            assertThatThrownBy(() -> recorder.complete(11L,1L,1L,new UsageCompletion(UsageStatus.SUCCEEDED,NOW,null,
                    List.of(new UsageMeasurement("new_metric",1L,"TOKEN"))))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> recorder.complete(11L,1L,1L,new UsageCompletion(UsageStatus.SUCCEEDED,NOW,null,
                    List.of(new UsageMeasurement("prompt_tokens",1L,"OTHER"))))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> recorder.complete(11L,1L,1L,new UsageCompletion(UsageStatus.SUCCEEDED,NOW.minusSeconds(1),null,List.of())))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(recorder.complete(11L,1L,1L,new UsageCompletion(UsageStatus.UNKNOWN,NOW,"PROVIDER_UNKNOWN",
                    List.of(new UsageMeasurement("prompt_tokens",null,"TOKEN"))))).isTrue();
            assertThat(recorder.complete(11L,1L,1L,completion(99L))).isFalse();
            assertThat(jdbc.queryForObject("select status from usage_record where id=1",String.class)).isEqualTo("UNKNOWN");
            assertThat(jdbc.queryForObject("select safe_code from usage_record where id=1",String.class)).isEqualTo("PROVIDER_UNKNOWN");
            assertThat(jdbc.queryForObject("select quantity from usage_measurement where record_id=1 and metric_code='input_count'",Long.class)).isEqualTo(2L);
        });
    }
    @Test void headerAndMeasurementsJoinBusinessRollbackAndRejectReadOnly() {
        withRecorder((recorder, retention) -> {
            var tx = new TransactionTemplate(manager);
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                jdbc.update("insert into usage_probe values (1)"); recorder.append(started(1L,11L));
                throw new IllegalStateException("business rollback");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(jdbc.queryForObject("select count(*) from usage_record",Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from usage_measurement",Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from usage_probe",Long.class)).isZero();
            tx.setReadOnly(true);
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> recorder.append(started(1L,11L))))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("read-only");
        });
    }
    @Test void concurrentCompletionsOnlyPersistOneTerminalFact() {
        withRecorder((recorder, retention) -> {
            recorder.append(started(1L,11L));
            try(var pool = Executors.newFixedThreadPool(2)) {
                var start = new CountDownLatch(1);
                var first = pool.submit(() -> { start.await(); return recorder.complete(11L,1L,1L,completion(4L)); });
                var second = pool.submit(() -> { start.await(); return recorder.complete(11L,1L,1L,completion(9L)); });
                start.countDown();
                assertThat(List.of(first.get(),second.get())).containsExactlyInAnyOrder(true,false);
                assertThat(jdbc.queryForObject("select quantity from usage_measurement where record_id=1 and metric_code='prompt_tokens'",Long.class)).isIn(4L,9L);
            } catch(Exception failure) { throw new AssertionError(failure); }
        });
    }
    @Test void cleanupRespectsExactScopeStartedFactsAndLegalHoldAndDeletesMetricChildren() {
        withRecorder((recorder, retention) -> {
            recorder.append(started(1L,11L)); recorder.append(started(2L,12L)); recorder.append(started(3L,11L));
            recorder.append(started(4L,11L,2L));
            recorder.complete(11L,1L,1L,completion(1L)); recorder.complete(12L,1L,2L,completion(1L));
            recorder.complete(11L,2L,4L,completion(1L));
            jdbc.update("update usage_record set legal_hold_until='infinity' where id=1");
            assertThat(retention.findRetainedResourceIds(11L,1L,"EMBEDDING","resource",List.of("resource"),NOW)).containsExactly("resource");
            assertThat(retention.findRetainedResourceIds(12L,1L,"EMBEDDING","resource",List.of("resource"),NOW)).isEmpty();
            assertThat(retention.findRetainedResourceIds(11L,1L,"OTHER","resource",List.of("resource"),NOW)).isEmpty();
            assertThat(retention.hasLegalHold(11L,1L,"EMBEDDING","resource",List.of("resource"))).isTrue();
            assertThat(retention.deleteByResources(11L,1L,"EMBEDDING","resource",List.of("resource"),NOW)).isZero();
            jdbc.update("update usage_record set legal_hold_until=null where id=1");
            assertThat(retention.deleteByResources(11L,1L,"EMBEDDING","resource",List.of("resource"),NOW)).isEqualTo(1L);
            assertThat(jdbc.queryForList("select id from usage_record order by id",Long.class)).containsExactly(2L,3L,4L);
            assertThat(jdbc.queryForObject("select count(*) from usage_measurement where record_id=1",Long.class)).isZero();
            assertThat(jdbc.queryForList("select distinct record_id from usage_measurement order by record_id", Long.class))
                    .containsExactly(2L,3L,4L);
        });
    }
    @Test void cleanupRollsBackMeasurementsTogetherWithTheirParent() {
        withRecorder((recorder, retention) -> {
            recorder.append(started(1L,11L));
            recorder.complete(11L,1L,1L,completion(1L));
            assertThatThrownBy(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                assertThat(retention.deleteByResources(11L,1L,"EMBEDDING","resource",List.of("resource"),NOW))
                        .isEqualTo(1L);
                assertThat(jdbc.queryForObject("select count(*) from usage_measurement", Long.class)).isZero();
                throw new IllegalStateException("cleanup rollback");
            })).isInstanceOf(IllegalStateException.class).hasMessage("cleanup rollback");
            assertThat(jdbc.queryForObject("select count(*) from usage_record", Long.class)).isEqualTo(1L);
            assertThat(jdbc.queryForObject("select count(*) from usage_measurement", Long.class)).isEqualTo(2L);
        });
    }
    @Test void usesOneMicrosecondPrecisionPolicyForSameInstantAndEarlierCompletions() {
        withRecorder((recorder, retention) -> {
            var occurred = Instant.parse("2026-10-09T10:00:00.000000600Z");
            var fact = fractionalStarted(1L, occurred);
            recorder.append(fact);
            assertThat(recorder.complete(11L,1L,1L,new UsageCompletion(UsageStatus.SUCCEEDED,occurred,null,List.of()))).isTrue();
            assertThat(jdbc.queryForObject("select occurred_at from usage_record where id=1",java.sql.Timestamp.class).toInstant())
                    .isEqualTo(Instant.parse("2026-10-09T10:00:00Z"));
            assertThat(jdbc.queryForObject("select completed_at from usage_record where id=1",java.sql.Timestamp.class).toInstant())
                    .isEqualTo(Instant.parse("2026-10-09T10:00:00Z"));
            recorder.append(fact);
            // Storage precision never aliases distinct original append identities.
            assertThatThrownBy(() -> recorder.append(fractionalStarted(1L,occurred.minusNanos(1))))
                    .isInstanceOf(IllegalStateException.class);
            recorder.append(fractionalStarted(2L,occurred));
            assertThatThrownBy(() -> recorder.complete(11L,1L,2L,new UsageCompletion(UsageStatus.SUCCEEDED,
                    occurred.minusNanos(1000),null,List.of()))).isInstanceOf(IllegalArgumentException.class);
            assertThat(jdbc.queryForObject("select status from usage_record where id=2",String.class)).isEqualTo("STARTED");
            var rollover = Instant.parse("2026-10-09T10:00:00.999999600Z");
            recorder.append(fractionalStarted(3L,rollover));
            assertThat(recorder.complete(11L,1L,3L,new UsageCompletion(UsageStatus.SUCCEEDED,rollover,null,List.of()))).isTrue();
            assertThat(jdbc.queryForObject("select occurred_at from usage_record where id=3",java.sql.Timestamp.class).toInstant())
                    .isEqualTo(Instant.parse("2026-10-09T10:00:00.999999Z"));
        });
    }
    static UsageRecord fractionalStarted(Long id,Instant occurred) {
        return new UsageRecord(id,11L,1L,"PROVIDER","resource","resource","operation","op","READ",null,
                PrincipalType.SYSTEM,null,null,occurred,null,UsageStatus.STARTED,null,List.of(),Map.of());
    }
    static UsageRecord started(Long id,Long app) {
        return started(id,app,1L);
    }
    static UsageRecord started(Long id,Long app,Long tenant) {
        return new UsageRecord(id,app,tenant,"EMBEDDING","resource","resource","ingestion","op","INDEX","fingerprint",
                PrincipalType.SYS_USER,7L,9L,NOW,null,UsageStatus.STARTED,null,
                List.of(new UsageMeasurement("input_count",2L,"INPUT"),new UsageMeasurement("prompt_tokens",null,"TOKEN")),Map.of());
    }
    static UsageCompletion completion(Long tokens) {
        return new UsageCompletion(UsageStatus.SUCCEEDED,NOW,null,List.of(new UsageMeasurement("prompt_tokens",tokens,"TOKEN")));
    }
}
