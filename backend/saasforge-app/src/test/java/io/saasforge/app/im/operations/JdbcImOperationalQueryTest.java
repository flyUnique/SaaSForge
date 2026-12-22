package io.saasforge.app.im.operations;

import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImOperationalQueryPort.Latency;
import java.math.BigInteger;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** Real PostgreSQL conversion/aggregation test; full migration/association coverage lives in ImProductionFlowTest. */
@Testcontainers
class JdbcImOperationalQueryTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;
    final ImScope scope = new ImScope(11L, 21L);

    @BeforeAll static void schema() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        jdbc.execute("create table im_dispatch(tenant_id bigint, source_app_id bigint, conversation_id bigint, run_id bigint, state text, created_at timestamp)");
        jdbc.execute("create table agent_run(tenant_id bigint, source_app_id bigint, id bigint, status text, started_at timestamp, primary key(tenant_id,source_app_id,id))");
        jdbc.execute("create table im_delivery(tenant_id bigint, source_app_id bigint, conversation_id bigint, state text, terminal_at timestamp, created_at timestamp)");
        jdbc.execute("create table im_stream_attempt(tenant_id bigint, source_app_id bigint, conversation_id bigint, first_text_at timestamp, started_at timestamp)");
        jdbc.execute("create table im_feedback_revision(tenant_id bigint, source_app_id bigint, conversation_id bigint, submitted_by bigint, message_id bigint, rating text, revision_no bigint)");
        jdbc.execute("create table im_history(tenant_id bigint, source_app_id bigint, conversation_id bigint, action text)");
    }
    @BeforeEach void reset() {
        jdbc.execute("truncate im_dispatch, agent_run, im_delivery, im_stream_attempt, im_feedback_revision, im_history");
    }
    @Test void preservesJdbcPerRowAndFinalAverageTruncationForAllThreeScopedPopulations() {
        // PostgreSQL numeric::bigint rounds; ResultSet.getLong truncates toward zero, including negatives.
        assertThat(jdbc.queryForObject("select 1.9::numeric::bigint", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select -1.9::numeric::bigint", Long.class)).isEqualTo(-2);
        List<Long> converted = jdbc.query("select value from (values (1.9::numeric),(-1.9::numeric)) samples(value)", (r, n) -> r.getLong(1));
        assertThat(converted).containsExactly(1L, -1L);
        for (String values : List.of("1.9,2.9", "-1.9,-2.9", "-1.9,2.9,5.9")) {
            reset();
            seed("array[" + values + "]::numeric[]");
            var expected = baseline();
            var overview = new JdbcImOperationalQuery(jdbc).conversation(scope, 31L);
            assertThat(overview.queueLatency()).isEqualTo(expected);
            assertThat(overview.deliveryLatency()).isEqualTo(expected);
            assertThat(overview.ttft()).isEqualTo(expected);
        }
    }
    @Test void negativeSqlMetricsMatchTheActualWebWireFixture() throws Exception {
        seed("array[-1.9,0.9]::numeric[]");
        jdbc.update("update im_delivery set state='ACCEPTED'");
        var result=new JdbcImOperationalQuery(jdbc).conversation(scope,31L);
        var json=io.saasforge.app.web.config.WebJsonMapper.copyOf(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(),new io.saasforge.app.web.config.WebDateTimeProperties());
        var expected=new tools.jackson.databind.json.JsonMapper().readTree(java.nio.file.Path.of("../../packages/platform-console/src/entities/im/negative-operations-fixture.json").toFile());
        assertThat(new tools.jackson.databind.json.JsonMapper().readTree(json.writeValueAsString(result))).isEqualTo(expected);
    }
    @Test void excludesNullEndpointsAndOtherScopesAndKeepsEmptyMetricsNull() {
        seed("array[null]::numeric[]");
        var overview = new JdbcImOperationalQuery(jdbc).conversation(scope, 31L);
        assertThat(overview.queueLatency()).isEqualTo(new Latency(0, null, null, null));
        assertThat(overview.deliveryLatency()).isEqualTo(new Latency(0, null, null, null));
        assertThat(overview.ttft()).isEqualTo(new Latency(0, null, null, null));
    }
    @Test void aggregatesCompleteLargeHistoryWithoutOverflowingALongSum() {
        // Each duration fits long; 20,000 historical observations sum beyond long.
        seed("array_fill(500000000000000::numeric, array[20000])");
        var overview = new JdbcImOperationalQuery(jdbc).conversation(scope, 31L);
        var expected = new Latency(20000, 500000000000000L, 500000000000000L, 500000000000000L);
        assertThat(overview.queueLatency()).isEqualTo(expected);
        assertThat(overview.deliveryLatency()).isEqualTo(expected);
        assertThat(overview.ttft()).isEqualTo(expected);
    }
    private Latency baseline() {
        List<Long> values = jdbc.query("select extract(epoch from (first_text_at-started_at))*1000 value from im_stream_attempt where tenant_id=11 and source_app_id=21 and conversation_id=31 and first_text_at is not null", (r,n) -> r.getLong("value"));
        BigInteger sum = values.stream().map(BigInteger::valueOf).reduce(BigInteger.ZERO, BigInteger::add);
        return new Latency(values.size(), sum.divide(BigInteger.valueOf(values.size())).longValueExact(), values.stream().min(Long::compareTo).orElseThrow(), values.stream().max(Long::compareTo).orElseThrow());
    }
    private void seed(String samples) {
        jdbc.execute("insert into im_stream_attempt select 11,21,31,timestamp '2000-01-01' + value * interval '1 millisecond',timestamp '2000-01-01' from unnest(" + samples + ") value");
        // Same population, independent actual adapter paths; unrelated tenant/App/conversation never contribute.
        jdbc.execute("insert into agent_run select tenant_id,source_app_id,row_number() over (), 'SUCCEEDED',first_text_at from im_stream_attempt");
        jdbc.execute("insert into im_dispatch select tenant_id,source_app_id,31,id,'COMPLETE',timestamp '2000-01-01' from agent_run");
        jdbc.execute("insert into im_delivery select tenant_id,source_app_id,conversation_id,'DELIVERED',first_text_at,started_at from im_stream_attempt");
        for (String tuple : List.of("12,21,31", "11,22,31", "11,21,32")) {
            jdbc.execute("insert into im_stream_attempt values (" + tuple + ",timestamp '2020-01-01',timestamp '2000-01-01')");
            jdbc.execute("insert into im_delivery values (" + tuple + ",'DELIVERED',timestamp '2020-01-01',timestamp '2000-01-01')");
        }
    }
}
