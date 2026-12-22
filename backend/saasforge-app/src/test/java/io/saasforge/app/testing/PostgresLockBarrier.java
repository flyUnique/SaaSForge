package io.saasforge.app.testing;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;

/** Owns the blocker, contender and pool; proves the database wait before the committed change. */
public final class PostgresLockBarrier {
    private PostgresLockBarrier() { }

    public static <T> T duringWait(JdbcTemplate jdbc, String lockSql, Callable<T> contender,
            Runnable committedChange) throws Exception {
        try (var blocker = jdbc.getDataSource().getConnection()) {
            blocker.setAutoCommit(false);
            int pid;
            try (var statement = blocker.createStatement(); var result = statement.executeQuery("select pg_backend_pid()")) {
                result.next(); pid = result.getInt(1);
            }
            try (var statement = blocker.createStatement()) { statement.execute(lockSql); }
            try (var pool = Executors.newSingleThreadExecutor()) {
                var pending = pool.submit(contender);
                try {
                    org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                        assertThat(pending.isDone()).as("contender must still be waiting").isFalse();
                        assertThat(jdbc.queryForObject("select count(*) from pg_stat_activity where ?=any(pg_blocking_pids(pid))",
                                Integer.class, pid)).as("actual PostgreSQL blocked contender").isPositive();
                    });
                    committedChange.run();
                } finally { blocker.rollback(); }
                return pending.get(15, TimeUnit.SECONDS);
            }
        }
    }
}
