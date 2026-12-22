package io.saasforge.app.im.stream;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImScope;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers
class ImSseLifecyclePostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test void replayStatementTimeoutCancelsSlowSqlWithoutDamagingThePooledConnection() {
        var config = new HikariConfig();
        config.setJdbcUrl(POSTGRES.getJdbcUrl()); config.setUsername(POSTGRES.getUsername()); config.setPassword(POSTGRES.getPassword());
        config.setMaximumPoolSize(1);
        try (var pool = new HikariDataSource(config)) {
            var reads = new io.saasforge.app.im.config.ImStreamingConfiguration().imSseReplayTransactions(
                    new org.springframework.jdbc.support.JdbcTransactionManager(pool)).operations();
            var jdbc = new JdbcTemplate(pool);
            long start = System.nanoTime();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> reads.execute(tx -> {
                assertThat(jdbc.queryForObject("show transaction_isolation",String.class)).isEqualTo("read committed");
                assertThat(jdbc.queryForObject("show transaction_read_only",String.class)).isEqualTo("on");
                jdbc.execute("select pg_sleep(20)"); return null;
            })).isInstanceOf(org.springframework.dao.DataAccessException.class)
                    .hasRootCauseInstanceOf(org.postgresql.util.PSQLException.class)
                    .satisfies(error -> assertThat(((java.sql.SQLException)error.getCause()).getSQLState()).isEqualTo("57014"));
            assertThat(Duration.ofNanos(System.nanoTime()-start)).isBetween(Duration.ofSeconds(4),Duration.ofSeconds(8));
            assertThat(Thread.currentThread().isInterrupted()).isFalse();
            assertThat(jdbc.queryForObject("select 1",Integer.class)).isEqualTo(1);
        }
    }

    @Test void closeWaitsForAnActiveJdbcReaderWithoutInterruptingItsSocketOrEmittingLateFrames() throws Exception {
        var config = new HikariConfig();
        config.setJdbcUrl(POSTGRES.getJdbcUrl()); config.setUsername(POSTGRES.getUsername()); config.setPassword(POSTGRES.getPassword());
        config.setMaximumPoolSize(2); config.setMinimumIdle(0);
        try (var pool = new HikariDataSource(config)) {
            var jdbc = new JdbcTemplate(pool);
            var query = mock(ImEventService.class);
            var identity = new ImExecutionIdentity("fixture", new ImScope(1L,2L),3L,4L);
            when(query.capture(any(),eq(5L))).thenReturn(identity);
            var finished = new CompletableFuture<Void>(); var failure = new AtomicReference<Throwable>();
            var reader = new AtomicReference<Thread>();
            when(query.replay(eq(identity),eq(5L),anyLong(),anyInt())).thenAnswer(call -> {
                reader.set(Thread.currentThread());
                try { jdbc.execute("select pg_sleep(0.8) /* im_sse_shutdown_probe */"); }
                catch (Throwable error) { failure.set(error); throw error; }
                finally { finished.complete(null); }
                return new ImEventService.Page(List.of(),0L,false);
            });
            var request = new MockHttpServletRequest(); request.setAsyncSupported(true);
            var writes = new java.util.concurrent.atomic.AtomicInteger();
            var output = new HttpServletResponseWrapper(new MockHttpServletResponse()) {
                @Override public ServletOutputStream getOutputStream() { return new ServletOutputStream() {
                    @Override public boolean isReady() { return true; }
                    @Override public void setWriteListener(WriteListener listener) { }
                    @Override public void write(int value) { writes.incrementAndGet(); }
                }; }
            };
            try (var service = new ImSseService(query,new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(),new io.saasforge.app.im.config.ImStreamingConfiguration().imSseReplayTransactions(new org.springframework.jdbc.support.JdbcTransactionManager(pool)).operations())) {
                service.connect(null,5L,0L,request,output);
                await().atMost(Duration.ofSeconds(3)).until(() -> jdbc.queryForObject("select count(*) from pg_stat_activity where state='active' and wait_event='PgSleep' and query like '%im_sse_shutdown_probe%'", Integer.class) == 1);
                service.close();
                assertThat(finished.isDone()).as("successful shutdown must await replay completion").isTrue();
                assertThat(failure.get()).as("close must not interrupt PostgreSQL socket IO").isNull();
                assertThat(reader.get().isAlive()).as("reader ownership ends only after exit").isFalse();
                assertThat(writes.get()).as("no frames after closure").isZero();
                assertThat(request.isAsyncStarted()).isFalse();
                assertThat(jdbc.queryForObject("select 1",Integer.class)).isEqualTo(1);
            } finally { finished.get(3,TimeUnit.SECONDS); }
        }
    }
}
