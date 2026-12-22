package io.saasforge.fileparsing.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.adapter.crypto.Sha256FileParseCandidateDigest;
import io.saasforge.fileparsing.port.FileParseCandidateDigestContext;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItemState;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.testsupport.PlatformSchemaFixture;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real scoped SQL and full domain decoding; no application database is used. */
@Testcontainers(disabledWithoutDocker = true)
class FileParseReadAccessBatchPostgresTest {
    @Container
    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:18-alpine");
    private static final Instant NOW = Instant.parse("2026-11-05T00:00:00Z");
    private static final AtomicInteger QUERIES = new AtomicInteger();
    private static final AtomicInteger FETCH_SIZE = new AtomicInteger();
    private static final JsonMapper JSON = new JsonMapper();
    private static JdbcTemplate jdbc;
    private static MybatisFileParseGroupRepository groups;
    private static MybatisFileParseCandidateItemRepository candidates;
    private static TransactionTemplate transaction;

    @BeforeAll
    static void initialize() throws Exception {
        var source = new UnpooledDataSource("org.postgresql.Driver", DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);
        jdbc = new JdbcTemplate(source);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("read-access-batch", new SpringManagedTransactionFactory(), source));
        configuration.addMapper(FileParseGroupMapper.class);
        configuration.addMapper(FileParseGroupItemMapper.class);
        configuration.addMapper(FileParseArtifactMapper.class);
        configuration.addMapper(FileParseCandidateItemMapper.class);
        configuration.addInterceptor(new QueryCount());
        var session = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
        var converter = new FileParsingEntityConverter(JSON);
        groups = new MybatisFileParseGroupRepository(session.getMapper(FileParseGroupMapper.class),
                session.getMapper(FileParseGroupItemMapper.class), session.getMapper(FileParseArtifactMapper.class), converter);
        candidates = new MybatisFileParseCandidateItemRepository(session.getMapper(FileParseCandidateItemMapper.class),
                converter, new FileParsePayloadJsonCodec(JSON));
    }

    @BeforeEach
    void seed() {
        jdbc.execute("truncate file_parse_group, file_parse_candidate_item");
        save(100L, 7L, 10L);
        save(101L, 7L, 10L);
        save(102L, 7L, 20L);
        save(103L, 8L, 10L);
        QUERIES.set(0);
    }

    @Test
    void oneQueryPerCollectionPreservesCompleteSingularResultsAndOrder() {
        var firstGroups = groups.findByRequestId(7L, 10L, 100L);
        var secondGroups = groups.findByRequestId(7L, 10L, 101L);
        var firstCandidates = candidates.findByRequestId(7L, 10L, 100L);
        var secondCandidates = candidates.findByRequestId(7L, 10L, 101L);
        QUERIES.set(0);
        var ids = List.of(101L, 100L, 100L, 102L, 103L);
        assertThat(groups.findByRequestIds(7L, 10L, ids)).containsExactly(firstGroups.getFirst(), secondGroups.getFirst());
        assertThat(candidates.findByRequestIds(7L, 10L, ids)).containsExactly(
                io.saasforge.fileparsing.port.FileParseCandidateItemRepository.ReadBinding.from(firstCandidates.getFirst()),
                io.saasforge.fileparsing.port.FileParseCandidateItemRepository.ReadBinding.from(secondCandidates.getFirst()));
        assertThat(QUERIES.get()).isEqualTo(2);
        assertThat(firstCandidates.getFirst().candidatePayload().path("value").asLong()).isEqualTo(100L);
    }

    @Test
    void bothAppsAndBothTenantsRemainIndependentEvenWithAllRequestIdsSupplied() {
        var ids = List.of(100L, 101L, 102L, 103L);
        assertThat(groups.findByRequestIds(7L, 20L, ids)).extracting(FileParseGroup::requestId).containsExactly(102L);
        assertThat(candidates.findByRequestIds(7L, 20L, ids)).extracting(io.saasforge.fileparsing.port.FileParseCandidateItemRepository.ReadBinding::requestId).containsExactly(102L);
        assertThat(groups.findByRequestIds(8L, 10L, ids)).extracting(FileParseGroup::requestId).containsExactly(103L);
        assertThat(candidates.findByRequestIds(8L, 10L, ids)).extracting(io.saasforge.fileparsing.port.FileParseCandidateItemRepository.ReadBinding::requestId).containsExactly(103L);
    }

    @Test
    void authorizationBatchRetainsBindingsWithoutKeepingCandidateBodiesOrSummaries() {
        var bindings = candidates.findByRequestIds(7L, 10L, List.of(100L, 101L));
        assertThat(bindings).hasSize(2);
        assertThat(bindings).allSatisfy(binding -> {
            var stored = JSON.valueToTree(binding);
            assertThat(stored.has("candidatePayload")).isFalse();
            assertThat(stored.has("safeSummary")).isFalse();
            assertThat(stored.path("profileVersionId").asLong()).isEqualTo(300L);
        });
    }

    @Test
    void streamingTraversesMultipleFetchWindowsAndRejectsACorruptFinalRowWithoutPartialResults() {
        transaction.executeWithoutResult(status -> {
            for (int index = 0; index < 260; index++) {
                saveCandidate(3000L + index, 100L + index % 2, 7L, 10L,
                        JSON.valueToTree(Map.of("value", index, "body", "x".repeat(4096))));
            }
        });
        QUERIES.set(0);
        var bindings = transaction.execute(status -> candidates.findByRequestIds(7L, 10L, List.of(100L, 101L)));
        assertThat(bindings).hasSize(262).extracting(binding -> binding.candidateItemId()).doesNotHaveDuplicates();
        assertThat(QUERIES.get()).isOne();
        assertThat(FETCH_SIZE.get()).isEqualTo(128);
        jdbc.update("update file_parse_candidate_item set candidate_payload = '{\"value\":999}'::jsonb where candidate_item_id = 3259");
        assertThatThrownBy(() -> transaction.execute(status -> candidates.findByRequestIds(7L, 10L, List.of(100L, 101L))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("payload digest mismatch");
    }

    @Test
    void batchCandidatesStillRejectCorruptPayloadDigests() {
        jdbc.update("update file_parse_candidate_item set candidate_payload = '{\"value\":999}'::jsonb where request_id = 100");
        assertThatThrownBy(() -> candidates.findByRequestIds(7L, 10L, List.of(100L, 101L)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("payload digest mismatch");
    }

    @Test
    void emptyAndInvalidBatchesNeverFallBackToUnboundedQueries() {
        assertThat(groups.findByRequestIds(7L, 10L, List.of())).isEmpty();
        assertThat(candidates.findByRequestIds(7L, 10L, List.of())).isEmpty();
        assertThatThrownBy(() -> groups.findByRequestIds(null, 10L, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> candidates.findByRequestIds(7L, null, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> groups.findByRequestIds(7L, 10L, List.of(0L))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> candidates.findByRequestIds(7L, 10L, List.of(-1L))).isInstanceOf(IllegalArgumentException.class);
        assertThat(QUERIES.get()).isZero();
    }

    private void save(Long request, Long tenant, Long app) {
        groups.save(new FileParseGroup(request + 1000, tenant, app, request, "g-" + request, "document", 0,
                FileParseGroupState.DRAFT, BigDecimal.ONE, Map.of("label", "group"), 1,
                "SYSTEM", null, "job:batch-test", NOW, "SYSTEM", null, "job:batch-test", NOW));
        saveCandidate(request + 2000, request, tenant, app, JSON.valueToTree(Map.of("value", request)));
    }

    private void saveCandidate(Long id, Long request, Long tenant, Long app, tools.jackson.databind.JsonNode payload) {
        String digest = new Sha256FileParseCandidateDigest().digest(
                new FileParseCandidateDigestContext(tenant, app, request, 300L, "v1"), payload);
        candidates.save(new FileParseCandidateItem(id, tenant, app, request, 300L, null, request + 1000,
                "c-" + id, "v1", payload, digest, 85, 0, 0,
                FileParseCandidateItemState.READY, Map.of("label", "candidate"), 1,
                "SYSTEM", null, "job:batch-test", NOW, "SYSTEM", null, "job:batch-test", NOW, null));
    }

    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static final class QueryCount implements Interceptor {
        @Override public Object intercept(Invocation invocation) throws Throwable {
            QUERIES.incrementAndGet();
            var statement = (java.sql.Statement) invocation.proceed();
            FETCH_SIZE.set(statement.getFetchSize());
            return statement;
        }
    }
}
