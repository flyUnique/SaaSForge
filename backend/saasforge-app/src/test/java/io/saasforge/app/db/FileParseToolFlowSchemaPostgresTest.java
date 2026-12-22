package io.saasforge.app.db;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** SQL shape/immutability tests; logical reference existence and live-owner fences are verified by application repository tests. */
@Testcontainers
class FileParseToolFlowSchemaPostgresTest {
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final List<String> TABLES = List.of("file_parse_flow_run", "file_parse_flow_node", "file_parse_flow_attempt", "file_parse_flow_decision", "file_parse_flow_item", "file_parse_flow_dependency");
    private static final Set<String> JSON = Set.of("plan_snapshot", "input_payload", "output_payload", "evidence", "input_artifact_refs", "output_artifact_refs", "safe_metrics", "media_snapshot");
    private static final String HASH = "a".repeat(64);
    private static final Timestamp START = Timestamp.from(Instant.parse("2026-10-30T00:00:00Z"));
    private static final Timestamp DEADLINE = Timestamp.from(Instant.parse("2026-10-30T00:10:00Z"));
    private static final AtomicLong IDS = new AtomicLong(1000);
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transactions;

    @BeforeAll static void initialize() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source); transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
    }

    @Test void sixTablesAreScopedTechnicalFactsWithoutPhysicalForeignKeys() throws Exception {
        assertThat(jdbc.queryForList("select tablename from pg_tables where schemaname='public' and tablename like 'file_parse_flow_%'", String.class)).containsExactlyInAnyOrderElementsOf(TABLES);
        for (String table : TABLES) {
            assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_schema='public' and table_name=? and is_nullable='NO' and column_name in ('tenant_id','source_app_id')", String.class, table))
                    .containsExactlyInAnyOrder("tenant_id", "source_app_id");
            assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where table_name=? and column_name in ('tenant_id','source_app_id') and column_default is not null", Integer.class, table)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where table_name=? and column_name in ('created_by','updated_by','created_by_id','updated_by_id')", Integer.class, table)).isZero();
        }
        assertThat(jdbc.queryForObject("select count(*) from pg_constraint where contype='f' and connamespace='public'::regnamespace", Integer.class)).isZero();
        try (var resource = getClass().getResourceAsStream("/db/platform-owned-tables.txt")) {
            assertThat(resource).isNotNull(); String tables = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            for (String table : TABLES) assertThat(tables).contains("\n" + table + "\n");
        }
    }

    @Test void debugOwnersCannotPretendToOwnProductionReceiptsOrPublishedDraftIds() {
        var valid = debug(); insert("file_parse_flow_run", valid);
        var receipt = debug(); receipt.put("active_receipt_id", 801L);
        assertRejected("file_parse_flow_run", receipt);
        var request = debug(); request.put("production_request_id", 101L);
        assertRejected("file_parse_flow_run", request);
        var draft = debug(); draft.put("profile_version_id", 201L);
        assertRejected("file_parse_flow_run", draft);
        var missing = debug(); missing.put("debug_snapshot_ref", null);
        assertRejected("file_parse_flow_run", missing);
        var actor = debug(); actor.put("requested_by_type", "SYSTEM"); actor.put("requested_by_id", null); actor.put("requested_by_ref", "junit:schema");
        assertRejected("file_parse_flow_run", actor);
    }

    @Test void productionUnitOwnersSeparateInitialRootsAndRealRepairRounds() {
        var root = run(); root.put("owner_kind", "PRODUCTION_UNIT"); root.put("owner_id", 501L); root.put("unit_id", 501L); root.put("original_root_unit_id", 501L);
        root.put("purpose", "INITIAL_EXTRACT"); root.put("flow_slot", "unit/501/INITIAL_EXTRACT/initial");
        insert("file_parse_flow_run", root);
        var repair = new LinkedHashMap<>(root); repair.put("id", IDS.incrementAndGet()); repair.put("owner_id", 502L); repair.put("unit_id", 502L);
        repair.put("purpose", "REPAIR"); repair.put("owning_stage_code", "BUSINESS_MATCH"); repair.put("repair_round_code", "round1"); repair.put("repair_source_digest", HASH);
        repair.put("flow_slot", "unit/502/REPAIR/round1"); insert("file_parse_flow_run", repair);
        var missingSource = new LinkedHashMap<>(repair); missingSource.put("id", IDS.incrementAndGet()); missingSource.put("repair_source_digest", null);
        assertRejected("file_parse_flow_run", missingSource);
        var wrongOwner = new LinkedHashMap<>(repair); wrongOwner.put("id", IDS.incrementAndGet()); wrongOwner.put("unit_id", 503L);
        assertRejected("file_parse_flow_run", wrongOwner);
        var wrongStage = new LinkedHashMap<>(repair); wrongStage.put("id", IDS.incrementAndGet()); wrongStage.put("owning_stage_code", "EXTRACT");
        assertRejected("file_parse_flow_run", wrongStage);
    }

    @Test void logicalSlotsDoNotResetAcrossGenerationsAndScopeIsExplicit() {
        var original = run(); insert("file_parse_flow_run", original);
        var next = new LinkedHashMap<>(original); next.put("id", IDS.incrementAndGet()); next.put("generation", 2L);
        assertRejected("file_parse_flow_run", next);
        next.put("source_app_id", 3L); insert("file_parse_flow_run", next);
        var missingApp = run(); missingApp.put("source_app_id", null); assertRejected("file_parse_flow_run", missingApp);
        var forgedSystem = run(); forgedSystem.put("requested_by_id", 1L); assertRejected("file_parse_flow_run", forgedSystem);
        var missingRef = run(); missingRef.put("requested_by_ref", null); assertRejected("file_parse_flow_run", missingRef);
        var forgedSlot = run(); forgedSlot.put("flow_slot", "stage/other"); assertRejected("file_parse_flow_run", forgedSlot);
    }

    @Test void firstPlanInputAndOwnerFactsCannotBeRewritten() {
        var run = run(); insert("file_parse_flow_run", run);
        assertThatThrownBy(() -> jdbc.update("update file_parse_flow_run set input_digest=? where id=?", "b".repeat(64), run.get("id")))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("update file_parse_flow_run set plan_snapshot='{}'::jsonb || '{\"changed\":true}'::jsonb where id=?", run.get("id")))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        jdbc.update("update file_parse_flow_run set state='WAITING',version_no=version_no+1 where id=?", run.get("id"));
        assertThat(jdbc.queryForObject("select state from file_parse_flow_run where id=?", String.class, run.get("id"))).isEqualTo("WAITING");
    }

    @Test void decisionsItemsAndDependenciesAreAppendOnlyOutsideOwnedRetention() {
        var run = run(); insert("file_parse_flow_run", run); long flow = (Long) run.get("id");
        var node = node(flow); insert("file_parse_flow_node", node); long nodeId = (Long) node.get("id");
        Map<String, Map<String, Object>> rows = Map.of(
                "file_parse_flow_decision", scoped(flow, Map.of("node_id", nodeId, "flow_generation", 1L, "decision_type", "SWITCH", "decision_slot", "select", "input_digest", HASH, "rule_digest", HASH, "evidence_digest", HASH, "evidence", "{}", "occurred_at", START)),
                "file_parse_flow_item", scoped(flow, Map.of("foreach_node_id", nodeId, "item_key", "page-1", "stable_order", 0, "source_kind", "ARTIFACT", "source_id", 801L, "source_digest", HASH, "collection_digest", HASH, "frozen_at", START)),
                "file_parse_flow_dependency", scoped(flow, Map.of("attempt_id", 901L, "reference_kind", "ARTIFACT", "reference_id", 801L, "reference_role", "INPUT", "content_digest", HASH, "bound_at", START)));
        for (var entry : rows.entrySet()) {
            insert(entry.getKey(), entry.getValue()); long id = (Long) entry.getValue().get("id");
            assertThatThrownBy(() -> jdbc.update("update " + entry.getKey() + " set execution_ref='rewritten' where id=?", id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThatThrownBy(() -> jdbc.update("delete from " + entry.getKey() + " where id=?", id)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            transactions.executeWithoutResult(status -> {
                jdbc.queryForObject("select set_config('saasforge.file_parse_flow_retention_run',?,true)", String.class, Long.toString(flow));
                assertThat(jdbc.update("delete from " + entry.getKey() + " where id=?", id)).isEqualTo(1);
            });
        }
    }

    @Test void nodeInstancesAttemptsAndManifestOrdersHaveScopedUniqueKeys() {
        var run = run(); insert("file_parse_flow_run", run); long flow = (Long) run.get("id");
        var node = node(flow); insert("file_parse_flow_node", node); long nodeId = (Long) node.get("id");
        var collision = new LinkedHashMap<>(node); collision.put("id", IDS.incrementAndGet()); collision.put("node_path", "body/different"); assertRejected("file_parse_flow_node", collision);
        var item = scoped(flow, Map.of("foreach_node_id", nodeId, "item_key", "a", "stable_order", 0, "source_kind", "ARTIFACT", "source_id", 802L, "source_digest", HASH, "collection_digest", HASH, "frozen_at", START));
        insert("file_parse_flow_item", item);
        var duplicateOrder = new LinkedHashMap<>(item); duplicateOrder.put("id", IDS.incrementAndGet()); duplicateOrder.put("item_key", "b"); assertRejected("file_parse_flow_item", duplicateOrder);
        var attempt = scoped(flow, Map.of("node_id", nodeId, "attempt_no", 1, "owner_kind", "PRODUCTION_STAGE", "owner_id", run.get("owner_id"),
                "owner_generation", 1L, "flow_generation", 1L, "job_id", 601L, "job_attempt", 1));
        attempt.putAll(Map.of("parent_job_id", 301L, "stage_receipt_id", 401L, "execution_window_no", 1, "lease_token", "actual-random-test-token",
                "lease_until", DEADLINE, "deadline", DEADLINE, "input_digest", HASH, "tool_digest", HASH, "outcome", "RUNNING", "started_at", START));
        attempt.put("executed_by_type", "SYSTEM"); insert("file_parse_flow_attempt", attempt);
        var duplicateAttempt = new LinkedHashMap<>(attempt); duplicateAttempt.put("id", IDS.incrementAndGet()); assertRejected("file_parse_flow_attempt", duplicateAttempt);
        var fakeActor = new LinkedHashMap<>(attempt); fakeActor.put("id", IDS.incrementAndGet()); fakeActor.put("attempt_no", 2); fakeActor.put("executed_by_id", 0L); assertRejected("file_parse_flow_attempt", fakeActor);
    }

    @Test void waitingReceiptsSupportMultipleRealUnitFlowsWithoutInventingAStageFlowOwner() {
        var receipt = new LinkedHashMap<String, Object>();
        receipt.putAll(Map.of("id", IDS.incrementAndGet(), "tenant_id", 9L, "source_app_id", 2L, "request_id", 101L, "async_job_id", 301L,
                "stage_code", "EXTRACT", "stage_order", 5, "processor_code", "document.routed-extract", "processor_version", "1", "stage_attempt", 1));
        receipt.putAll(Map.of("job_attempt", 1, "stage_idempotency_key", HASH, "execution_target", "IN_PROCESS", "status", "WAITING_NODES",
                "input_digest", HASH, "input_artifact_refs", "[]", "output_artifact_refs", "[]", "safe_metrics", "{}", "retryable", false, "created_at", START));
        receipt.putAll(Map.of("version_no", 0L, "request_generation", 1L, "pending_flow_nodes", true));
        insert("file_parse_stage_receipt", receipt);
        var missingSignal = new LinkedHashMap<>(receipt); missingSignal.put("id", IDS.incrementAndGet()); missingSignal.put("stage_idempotency_key", "b".repeat(64)); missingSignal.put("pending_flow_nodes", false);
        assertRejected("file_parse_stage_receipt", missingSignal);
    }

    @Test void entityColumnsMatchThePhysicalContractAndIdsUseAssignId() throws Exception {
        for (String suffix : List.of("Run", "Node", "Attempt", "Decision", "Item", "Dependency")) {
            var type = Class.forName("io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlow" + suffix + "Entity");
            var table = type.getAnnotation(com.baomidou.mybatisplus.annotation.TableName.class).value();
            var columns = new java.util.HashSet<String>();
            for (var field : type.getDeclaredFields()) {
                if (field.isAnnotationPresent(com.baomidou.mybatisplus.annotation.TableId.class)) {
                    var id = field.getAnnotation(com.baomidou.mybatisplus.annotation.TableId.class);
                    assertThat(field.getType()).isEqualTo(Long.class); assertThat(id.type()).isEqualTo(com.baomidou.mybatisplus.annotation.IdType.ASSIGN_ID); columns.add(id.value());
                } else columns.add(field.getAnnotation(com.baomidou.mybatisplus.annotation.TableField.class).value());
            }
            assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_name=? and table_schema='public'", String.class, table))
                    .containsExactlyInAnyOrderElementsOf(columns);
        }
    }

    @Test void debugNativeMediaRequiresRealFlowOriginAndKeepsItsOwnImmutableFrame() {
        var image=technicalMedia();insert("file_parse_debug_technical_file",image);
        assertThatThrownBy(() -> jdbc.update("update file_parse_debug_technical_file set media_snapshot='{}'::jsonb where id=?",image.get("id")))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        var missingOrigin=technicalMedia();missingOrigin.put("flow_attempt_id",null);assertRejected("file_parse_debug_technical_file",missingOrigin);
        var wrongMime=technicalMedia();wrongMime.put("media_snapshot","{\"contentType\":\"text/plain\"}");assertRejected("file_parse_debug_technical_file",wrongMime);
        var missingFrame=technicalMedia();missingFrame.put("media_snapshot","{\"contentType\":\"image/png\",\"width\":2,\"height\":3}");assertRejected("file_parse_debug_technical_file",missingFrame);
        var inventedAffine=technicalMedia();inventedAffine.put("source_width",2);assertRejected("file_parse_debug_technical_file",inventedAffine);
    }
    private static Map<String,Object> technicalMedia() {
        long id=IDS.incrementAndGet();var row=new LinkedHashMap<String,Object>();
        row.putAll(Map.of("id",id,"tenant_id",9L,"source_app_id",2L,"run_id",100L,"run_case_id",101L,"side","CANDIDATE","plan_digest",HASH,"root_code","root","location","schema","call_digest",HASH));
        row.putAll(Map.of("logical_key",String.format("%064x",id),"source_request_id",102L,"source_artifact_id",103L,"source_digest",HASH,"input_digest",HASH,"role","INPUT_PNG","file_id",id+10000,"file_code","schema-"+id,"digest",HASH,"size_bytes",100));
        row.putAll(Map.of("execution_reference","schema:actual-flow-child","completed_at",START,"flow_attempt_id",201L,"media_snapshot",
                "{\"contentType\":\"image/png\",\"width\":2,\"height\":3,\"frame\":{\"kind\":\"SELF_FILE\",\"fileId\":null,\"pageIndex\":null}}"));
        return row;
    }

    private static Map<String, Object> run() {
        long id = IDS.incrementAndGet(); var result = new LinkedHashMap<String, Object>();
        result.putAll(Map.of("id", id, "tenant_id", 9L, "source_app_id", 2L, "owner_kind", "PRODUCTION_STAGE", "owner_id", id + 10000,
                "production_request_id", id + 10000, "owning_stage_code", "EXTRACT", "tool_stage_code", "EXTRACT", "purpose", "STAGE", "flow_slot", "stage/EXTRACT"));
        result.putAll(Map.of("definition_kind", "PUBLISHED_PROFILE", "profile_version_id", 201L, "plan_digest", HASH, "input_digest", HASH,
                "plan_snapshot", "{}", "input_payload", "{}", "state", "RUNNING", "generation", 1L, "owner_generation", 1L, "parent_job_id", 301L));
        result.putAll(Map.of("active_receipt_id", 401L, "execution_window_no", 1, "deadline", DEADLINE, "requested_by_type", "SYSTEM", "requested_by_ref", "junit:flow-schema",
                "execution_ref", "junit:flow-schema", "created_at", START, "updated_at", START, "version_no", 0L));
        return result;
    }
    private static Map<String, Object> debug() {
        var result = run(); long id = (Long) result.get("id");
        result.put("owner_kind", "DEBUG_CASE"); result.put("owner_id", id + 10000); result.put("production_request_id", null); result.put("active_receipt_id", null);
        result.put("debug_run_id", id + 20000); result.put("run_case_id", id + 10000); result.put("debug_side", "BASELINE"); result.put("debug_root_code", "root-a"); result.put("debug_side_plan_digest", HASH);
        result.put("purpose", "INITIAL_EXTRACT"); result.put("flow_slot", "side/BASELINE/root/root-a/stage/EXTRACT/purpose/INITIAL_EXTRACT/round/initial");
        result.put("definition_kind", "DEBUG_SNAPSHOT"); result.put("profile_version_id", null); result.put("debug_snapshot_ref", "debug-run/target/root-a"); result.put("debug_snapshot_digest", HASH);
        result.put("requested_by_type", "SYS_USER"); result.put("requested_by_id", 1L); result.put("requested_by_ref", null);
        return result;
    }
    private static Map<String, Object> node(long flow) {
        var result = scoped(flow, Map.of("node_path", "body", "instance_key", HASH, "kind", "TOOL", "state", "PENDING", "current_attempt", 0,
                "created_at", START, "updated_at", START, "version_no", 0L));
        return result;
    }
    private static Map<String, Object> scoped(long flow, Map<String, Object> values) {
        var result = new LinkedHashMap<String, Object>(values);
        result.putAll(Map.of("id", IDS.incrementAndGet(), "tenant_id", 9L, "source_app_id", 2L, "flow_run_id", flow, "execution_ref", "junit:flow-schema"));
        return result;
    }
    private static void assertRejected(String table, Map<String, Object> values) { assertThatThrownBy(() -> insert(table, values)).isInstanceOf(DataIntegrityViolationException.class); }
    private static void insert(String table, Map<String, Object> values) {
        String columns = String.join(",", values.keySet());
        String placeholders = values.keySet().stream().map(key -> JSON.contains(key) ? "?::jsonb" : "?").collect(java.util.stream.Collectors.joining(","));
        jdbc.update("insert into " + table + "(" + columns + ") values(" + placeholders + ")", values.values().toArray());
    }
}
