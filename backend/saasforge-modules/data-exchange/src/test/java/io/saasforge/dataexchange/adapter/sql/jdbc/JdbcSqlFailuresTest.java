package io.saasforge.dataexchange.adapter.sql.jdbc;

import com.clickhouse.client.api.ServerException;
import io.saasforge.dataexchange.adapter.datasource.jdbc.ResolvedResourceLimits;
import io.saasforge.dataexchange.adapter.datasource.jdbc.mysql.MySqlJdbcStrategy;
import io.saasforge.dataexchange.domain.datasource.ExchangeDatabaseType;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.SQLExceptionOverride;
import org.junit.jupiter.api.Test;

import java.net.SocketTimeoutException;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcSqlFailuresTest {
    @Test
    void mysqlEvictsTimedOutProtocolStreamsButKeepsNormalPoolErrorHandling() {
        var pool = new HikariConfig();
        new MySqlJdbcStrategy().configurePool(pool, new ResolvedResourceLimits(2, 1000, 500, 1000, 50));
        var policy = pool.getExceptionOverride();
        assertThat(policy).isNotNull();
        assertThat(policy.adjudicate(new SQLException("redacted", "HY000", 3024)))
                .isEqualTo(SQLExceptionOverride.Override.MUST_EVICT);
        assertThat(policy.adjudicate(new SQLException("redacted", "HY000", 9999)))
                .isEqualTo(SQLExceptionOverride.Override.CONTINUE_EVICT);
        assertThat(policy.adjudicate(new SQLException("redacted", "08000")))
                .isEqualTo(SQLExceptionOverride.Override.CONTINUE_EVICT);
    }

    @Test
    void recognizesTypedClickHouseTimeoutThroughGenericSqlWrapper() {
        var failure = new SQLException("redacted", new ServerException(159, "redacted", 500, "query"));
        assertThat(JdbcSqlFailures.isTimeout(failure, ExchangeDatabaseType.CLICKHOUSE)).isTrue();
        assertThat(JdbcSqlFailures.isTimeout(failure, ExchangeDatabaseType.MYSQL)).isFalse();
    }

    @Test
    void recognizesVendorAndNetworkTimeoutWithoutMatchingMessagesOrBroadSqlStates() {
        assertThat(JdbcSqlFailures.isTimeout(new SQLException("redacted", "HY000", 3024),
                ExchangeDatabaseType.MYSQL)).isTrue();
        assertThat(JdbcSqlFailures.isTimeout(new SQLException("timeout", "HY000", 9999),
                ExchangeDatabaseType.MYSQL)).isFalse();
        var wrapper = new SQLException("redacted", new SocketTimeoutException());
        assertThat(JdbcSqlFailures.isTimeout(wrapper, ExchangeDatabaseType.CLICKHOUSE)).isTrue();
    }
}
