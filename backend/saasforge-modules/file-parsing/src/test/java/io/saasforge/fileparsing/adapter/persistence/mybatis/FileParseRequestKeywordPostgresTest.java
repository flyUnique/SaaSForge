package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.testsupport.PlatformSchemaFixture;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Queries an independent PostgreSQL container, never an application database. */
@Testcontainers(disabledWithoutDocker = true)
class FileParseRequestKeywordPostgresTest {
    @Container
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    private static final long FIRST = 9007199254740993L;
    private static final long SECOND_APP = 9007199254740994L;
    private static final Instant NOW = Instant.parse("2026-11-04T00:00:00Z");
    private static final AtomicReference<String> SQL = new AtomicReference<>();
    private static JdbcTemplate jdbc;
    private static MybatisFileParseRequestRepository requests;

    @BeforeAll
    static void initialize() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        jdbc = new JdbcTemplate(source);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("request-keyword-test", new SpringManagedTransactionFactory(), source));
        configuration.addMapper(FileParseRequestMapper.class);
        configuration.addInterceptor(new SqlCapture());
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        requests = new MybatisFileParseRequestRepository(session.getMapper(FileParseRequestMapper.class), new FileParsingEntityConverter(new JsonMapper()));
    }

    @BeforeEach
    void seed() {
        jdbc.execute("truncate file_parse_request");
        save(FIRST, 7, 10, "invoice", "invoice-alpha", "input-alpha", FileParseRequestStatus.PROCESSING);
        save(SECOND_APP, 7, 20, "invoice", "invoice-alpha", "input-alpha", FileParseRequestStatus.PROCESSING);
        save(FIRST + 2, 8, 10, "invoice", "invoice-alpha", "input-alpha", FileParseRequestStatus.PROCESSING);
        save(FIRST + 3, 7, 10, "other-profile", "invoice-alpha", "input-alpha", FileParseRequestStatus.PROCESSING);
        save(FIRST + 4, 7, 10, "invoice", "restricted", "restricted-file", FileParseRequestStatus.PROCESSING);
        save(FIRST + 5, 7, 10, "invoice", "invoice-beta", "input-beta", FileParseRequestStatus.FAILED);
        save(Long.MAX_VALUE, 7, 10, "invoice", "maximum", "maximum-file", FileParseRequestStatus.PROCESSING);
        save(FIRST + 6, 7, 10, "invoice", "ref-9223372036854775808-tail", "overflow-file", FileParseRequestStatus.PROCESSING);
        save(42, 7, 10, "invoice", "numeric-id", "numeric-file", FileParseRequestStatus.PROCESSING);
        save(FIRST + 7, 7, 10, "invoice", "ref-42-tail", "business-file", FileParseRequestStatus.PROCESSING);
        save(FIRST + 8, 7, 10, "invoice", "file-business", "input-42-tail", FileParseRequestStatus.PROCESSING);
    }

    @ParameterizedTest
    @CsvSource({"10,9007199254740993", "20,9007199254740994"})
    void exactRequestIdFindsTheCreatedRequestInItsOwnApp(long app, long id) {
        assertMatches(7, app, "invoice", "  " + id + "  ", null, FileParseBusinessReadScope.all(), List.of(), id);
    }

    @Test
    void exactIdRemainsInsideEveryScopeAndFilterForCountAndPage() {
        assertMatches(7, 10, "invoice", Long.toString(SECOND_APP), null, FileParseBusinessReadScope.all(), List.of());
        assertMatches(7, 20, "invoice", Long.toString(FIRST), null, FileParseBusinessReadScope.all(), List.of());
        assertMatches(8, 10, "invoice", Long.toString(FIRST), null, FileParseBusinessReadScope.all(), List.of());
        assertMatches(7, 10, "other-profile", Long.toString(FIRST), null, FileParseBusinessReadScope.all(), List.of());
        assertMatches(7, 10, "invoice", Long.toString(FIRST), null, FileParseBusinessReadScope.none(), List.of());
        assertMatches(7, 10, "invoice", Long.toString(FIRST), null, FileParseBusinessReadScope.only(Set.of("restricted")), List.of());
        assertMatches(7, 10, "invoice", Long.toString(FIRST), "invoice-beta", FileParseBusinessReadScope.all(), List.of());
        assertMatches(7, 10, "invoice", Long.toString(FIRST), null, FileParseBusinessReadScope.all(), List.of(FileParseRequestStatus.FAILED));
        assertMatches(7, 10, "invoice", Long.toString(FIRST), "invoice-alpha", FileParseBusinessReadScope.only(Set.of("invoice-alpha")),
                List.of(FileParseRequestStatus.PROCESSING), FIRST);
    }

    @Test
    void numericKeywordAlsoRetainsBothOriginalPartialTextMatches() {
        assertMatches(7, 10, "invoice", "42", null, FileParseBusinessReadScope.all(), List.of(), 42L, FIRST + 7, FIRST + 8);
        assertMatches(7, 10, "invoice", "alpha", null, FileParseBusinessReadScope.all(), List.of(), FIRST);
        assertMatches(7, 10, "invoice", "input-bet", null, FileParseBusinessReadScope.all(), List.of(), FIRST + 5);
    }

    @Test
    void requestIdUsesBoundLongEqualityAndNeverColumnCastingOrPartialMatching() {
        assertMatches(7, 10, "invoice", Long.toString(Long.MAX_VALUE), null, FileParseBusinessReadScope.all(), List.of(), Long.MAX_VALUE);
        assertThat(SQL.get().toLowerCase()).containsPattern("\\bid\\s*=\\s*\\?")
                .doesNotContain("cast(", "::text").doesNotContainPattern("\\bid\\s+like\\b");
        assertMatches(7, 10, "invoice", "900719925474099", null, FileParseBusinessReadScope.all(), List.of());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "+1", "1e3", "１２３", "99999999999999999999999999999999999999999999999999"})
    void nonPositiveNonDecimalAndOverflowKeywordsRemainSafeTextQueries(String keyword) {
        assertMatches(7, 10, "invoice", keyword, null, FileParseBusinessReadScope.all(), List.of());
    }

    @Test
    void zeroRetainsTheOriginalPartialBusinessTextMatch() {
        assertMatches(7, 10, "invoice", "0", null, FileParseBusinessReadScope.all(), List.of(), FIRST + 6);
    }

    @Test
    void overflowStillMatchesAnOriginalBusinessIdentifier() {
        assertMatches(7, 10, "invoice", "9223372036854775808", null, FileParseBusinessReadScope.all(), List.of(), FIRST + 6);
    }

    private static void assertMatches(long tenant, long app, String profile, String keyword, String bizId,
            FileParseBusinessReadScope scope, List<FileParseRequestStatus> statuses, Long... expected) {
        assertThat(requests.countByScope(tenant, app, profile, keyword, bizId, scope, statuses)).isEqualTo(expected.length);
        assertThat(requests.pageByScope(tenant, app, profile, keyword, bizId, scope, statuses, 0, 100))
                .extracting(FileParseRequestSnapshot::requestId).containsExactlyInAnyOrder(expected);
    }

    private static void save(long id, long tenant, long app, String profile, String bizId, String fileCode, FileParseRequestStatus status) {
        requests.save(new FileParseRequestSnapshot(id, tenant, app, 30L, 31L, profile, "handler", fileCode, "a".repeat(64),
                "GENERIC", bizId, id, "keyword-" + id, FileParseSubmissionMode.SINGLE_FILE, FileParseStageCode.EXTRACT,
                1, 0, 0, 0, 0, 0, status, "SYS_USER", 88L, NOW, null, status.isTerminal() ? NOW : null, null, 0));
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static final class SqlCapture implements Interceptor {
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            SQL.set(((StatementHandler) invocation.getTarget()).getBoundSql().getSql());
            return invocation.proceed();
        }
    }
}
