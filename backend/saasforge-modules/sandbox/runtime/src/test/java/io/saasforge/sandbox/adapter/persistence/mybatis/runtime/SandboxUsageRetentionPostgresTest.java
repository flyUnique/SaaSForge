package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.security.PrincipalType;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.usage.UsageMeasurement;
import io.saasforge.usage.UsageRecord;
import io.saasforge.usage.UsageStatus;
import io.saasforge.usage.core.UsageRecordingService;
import io.saasforge.usage.adapter.persistence.JdbcUsageStore;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.mapping.Environment;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class SandboxUsageRetentionPostgresTest {
    @Container static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;
    static SqlSessionTemplate sql;
    static DataSourceTransactionManager manager;
    static UsageRecordingService usage;
    static final Instant OLD = Instant.parse("2020-01-01T00:00:00Z");
    static final Instant CUTOFF = OLD.plusSeconds(100);
    MybatisSandboxRetentionStore store;

    @BeforeAll static void initialize() throws Exception {
        var source = new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source, 11L, 1L); PlatformSchemaFixture.seedScope(source, 12L, 1L);
        PlatformSchemaFixture.seedScope(source, 12L, 2L);
        jdbc = new JdbcTemplate(source); manager = new DataSourceTransactionManager(source);
        usage = new UsageRecordingService(new JdbcUsageStore(jdbc), manager);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setEnvironment(new Environment("retention", new SpringManagedTransactionFactory(), source));
        for (var mapper : List.of(SandboxInstanceMapper.class, SandboxProcessMapper.class, SandboxOperationMapper.class,
                SandboxOperationResultMapper.class, SandboxEventMapper.class, SandboxProviderInboxMapper.class,
                SandboxWorkspaceArtifactMapper.class, SandboxPortLeaseMapper.class, SandboxSnapshotMapper.class)) configuration.addMapper(mapper);
        sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(configuration));
    }
    @BeforeEach void reset() {
        jdbc.execute("truncate sandbox_execution, sandbox_process, sandbox_snapshot, sandbox_provider_inbox, sandbox_port_lease, sandbox_workspace_artifact, sandbox_instance, sandbox_operation, sandbox_event, sandbox_operation_result, usage_measurement, usage_record");
        store = new MybatisSandboxRetentionStore(sql.getMapper(SandboxInstanceMapper.class), sql.getMapper(SandboxProcessMapper.class),
                sql.getMapper(SandboxOperationMapper.class), sql.getMapper(SandboxOperationResultMapper.class),
                sql.getMapper(SandboxEventMapper.class), sql.getMapper(SandboxProviderInboxMapper.class),
                sql.getMapper(SandboxWorkspaceArtifactMapper.class), sql.getMapper(SandboxPortLeaseMapper.class),
                sql.getMapper(SandboxSnapshotMapper.class), usage, manager);
    }
    @Test void parentSurvivesStartedRecentAndHeldFactsUntilAllScopedUsageIsEligible() {
        parent(1L, 11L); parent(2L, 11L); parent(3L, 11L); parent(4L, 11L); parent(5L, 12L);
        fact(101L, 11L, 1L, UsageStatus.STARTED, null);
        fact(102L, 11L, 2L, UsageStatus.SUCCEEDED, CUTOFF.plusSeconds(1));
        fact(103L, 11L, 3L, UsageStatus.SUCCEEDED, OLD);
        fact(104L, 11L, 4L, UsageStatus.SUCCEEDED, OLD);
        fact(105L, 12L, 5L, UsageStatus.SUCCEEDED, OLD);
        jdbc.update("update usage_record set legal_hold_until='infinity' where id=103");
        assertThat(store.deleteTerminal(1L, 11L, CUTOFF, List.of(1L,2L,3L,4L,5L))).isEqualTo(1L);
        assertThat(jdbc.queryForList("select id from sandbox_instance order by id", Long.class)).containsExactly(1L,2L,3L,5L);
        assertThat(jdbc.queryForList("select id from usage_record order by id", Long.class)).containsExactly(101L,102L,103L,105L);
        assertThat(jdbc.queryForObject("select count(*) from usage_measurement where record_id=104", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from usage_record u left join sandbox_instance s on s.id::text=u.resource_id and s.source_app_id=u.source_app_id and s.tenant_id=u.tenant_id where s.id is null", Long.class)).isZero();
    }
    @Test void parentFailureRollsBackGenericHeaderAndMeasurementDeletion() {
        parent(1L, 11L); fact(101L, 11L, 1L, UsageStatus.SUCCEEDED, OLD);
        jdbc.execute("create function fail_sandbox_delete() returns trigger language plpgsql as $$ begin raise exception 'parent failure'; end $$");
        jdbc.execute("create trigger fail_sandbox_delete before delete on sandbox_instance for each row execute function fail_sandbox_delete()");
        try {
            assertThatThrownBy(() -> store.deleteTerminal(1L, 11L, CUTOFF, List.of(1L))).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("select count(*) from sandbox_instance", Long.class)).isOne();
            assertThat(jdbc.queryForObject("select count(*) from usage_record", Long.class)).isOne();
            assertThat(jdbc.queryForObject("select count(*) from usage_measurement", Long.class)).isOne();
        } finally {
            jdbc.execute("drop trigger fail_sandbox_delete on sandbox_instance");
            jdbc.execute("drop function fail_sandbox_delete()");
        }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"PENDING", "IN_FLIGHT", "ACCEPTED", "UNKNOWN"})
    void uncertainOperationsProtectTheTerminalParentAndItsFacts(String operationStatus) {
        parent(1L, 11L);
        operation(101L, 1L, operationStatus, "NOT_STARTED");
        assertThat(store.findTerminalCandidates(1L, 11L, CUTOFF, null, 10)).isEmpty();
        assertThat(store.deleteTerminal(1L, 11L, CUTOFF, List.of(1L))).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sandbox_operation", Long.class)).isOne();
    }

    @Test void incompleteRemoteEffectAndUsableSnapshotProtectTerminalHistory() {
        parent(1L, 11L); parent(2L, 11L);
        operation(101L, 1L, "FAILED", "CLEANUP_PENDING");
        operation(102L, 2L, "SUCCEEDED", "COMPLETE");
        jdbc.update("""
                insert into sandbox_snapshot(id,tenant_id,source_app_id,sandbox_id,operation_id,name,
                    provider_snapshot_id,digest,status,created_at,updated_at,version_no)
                values (201,1,11,2,102,'usable','remote-snapshot',?,'AVAILABLE',?,?,0)
                """, digest(),Timestamp.from(OLD),Timestamp.from(OLD));
        assertThat(store.deleteTerminal(1L, 11L, CUTOFF, List.of(1L,2L))).isZero();
        assertThat(jdbc.queryForObject("select provider_snapshot_id from sandbox_snapshot where id=201", String.class))
                .isEqualTo("remote-snapshot");
    }

    @Test void pendingProviderReceiptAndUnknownProcessProtectTerminalHistory() {
        parent(1L, 11L); parent(2L, 11L);
        operation(101L, 1L, "SUCCEEDED", "COMPLETE");
        operation(102L, 2L, "SUCCEEDED", "COMPLETE");
        jdbc.update("""
                insert into sandbox_provider_inbox(id,tenant_id,source_app_id,provider_code,provider_binding_digest,
                    sandbox_id,capability_nonce_digest,sequence_no,provider_event_id,canonical_event_digest,
                    operation_id,fencing_token,acceptance_status,created_at)
                values (201,1,11,'test',?,1,?,1,'pending-event',?,101,0,'ACCEPTED',?)
                """, digest(),digest(),digest(),Timestamp.from(OLD));
        jdbc.update("""
                insert into sandbox_process(id,tenant_id,source_app_id,sandbox_id,operation_id,provider_binding_digest,
                    provider_process_id,status,created_at,updated_at,version_no)
                values (202,1,11,2,102,?,'unknown-process','UNKNOWN',?,?,0)
                """, digest(),Timestamp.from(OLD),Timestamp.from(OLD));
        assertThat(store.deleteTerminal(1L, 11L, CUTOFF, List.of(1L,2L))).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sandbox_provider_inbox",Long.class)).isOne();
        assertThat(jdbc.queryForObject("select count(*) from sandbox_process",Long.class)).isOne();
    }

    @Test void completedChildrenCanBeRemovedOnlyInTheExactAppAndTenant() {
        parent(1L, 11L); parent(2L, 12L); parent(3L, 11L);
        jdbc.update("update sandbox_instance set tenant_id=2 where id=3");
        operation(101L, 1L, "SUCCEEDED", "COMPLETE");
        jdbc.update("""
                insert into sandbox_snapshot(id,tenant_id,source_app_id,sandbox_id,operation_id,name,
                    provider_snapshot_id,digest,status,created_at,updated_at,version_no)
                values (201,1,11,1,101,'deleted','remote-snapshot',?,'DELETED',?,?,0)
                """, digest(),Timestamp.from(OLD),Timestamp.from(OLD));
        assertThat(store.deleteTerminal(1L, 11L, CUTOFF, List.of(1L,2L,3L))).isOne();
        assertThat(jdbc.queryForObject("select count(*) from sandbox_snapshot",Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from sandbox_operation",Long.class)).isZero();
        assertThat(jdbc.queryForList("select id from sandbox_instance order by id",Long.class)).containsExactly(2L,3L);
    }

    @Test void anOperationBecomingUnknownAfterDiscoveryIsProtectedByTheExecutionRecheck() {
        parent(1L, 11L);
        assertThat(store.findTerminalCandidates(1L, 11L, CUTOFF, null, 10))
                .extracting(io.saasforge.sandbox.adapter.retention.SandboxRetentionContributor.Candidate::resourceId)
                .containsExactly(1L);
        operation(101L, 1L, "UNKNOWN", "RECONCILING");
        assertThat(store.deleteTerminal(1L, 11L, CUTOFF, List.of(1L))).isZero();
    }


    @Test void anOwnedCompositeSourceRetainsItsOriginalOperationsAndTerminalInstance() {
        parent(1L,11L); parent(2L,12L);
        operation(101L,1L,"SUCCEEDED","COMPLETE");
        jdbc.update("""
                insert into sandbox_execution(id,tenant_id,source_app_id,call_identity,job_id,job_attempt,target_code,target_version,
                    input_digest,target_binding_digest,call_snapshot,call_digest,producer_token,state,requested_by_type,
                    execution_reference,issued_at,deadline,created_at,updated_at,sandbox_id)
                values (301,1,11,'native-call',401,1,'tool','1',repeat('a',64),repeat('a',64),'{}',repeat('a',64),
                    '00000000-0000-0000-0000-000000000001','RESERVED','SYSTEM','native-test',?,?,?, ?,1)
                """,Timestamp.from(OLD),Timestamp.from(CUTOFF),Timestamp.from(OLD),Timestamp.from(OLD));
        assertThat(store.findTerminalCandidates(1L,11L,CUTOFF,null,10)).isEmpty();
        assertThat(store.deleteTerminal(1L,11L,CUTOFF,List.of(1L))).isZero();
        assertThat(store.deleteTerminal(1L,12L,CUTOFF,List.of(2L))).isOne();
        assertThat(jdbc.queryForObject("select count(*) from sandbox_operation where id=101",Long.class)).isOne();
    }

    static void operation(Long id, Long parentId, String status, String effectPhase) {
        jdbc.update("""
                insert into sandbox_operation(id,tenant_id,source_app_id,sandbox_id,operation_type,status,
                    idempotency_key,request_json,request_digest,fencing_token,created_at,updated_at,version_no,provider_effect_phase)
                values (?,1,11,?,'PROCESS_EXECUTE',?,?,'{}'::jsonb,?,0,?,?,0,?)
                """,id,parentId,status,"operation-"+id,digest(),Timestamp.from(OLD),Timestamp.from(OLD),effectPhase);
    }

    static void parent(Long id, Long app) {
        jdbc.update("""
            insert into sandbox_instance(id,tenant_id,source_app_id,owner_type,owner_ref,template_code,template_version,template_digest,
            profile_code,profile_version,profile_digest,provider_code,protocol_version,provider_route_digest,provider_session_version,
            status,fencing_token,expires_at,created_at,updated_at,version_no)
            values (?,1,?,'USER','7','test',1,?,'test',1,?,'test','v1',?,0,'TERMINATED',0,?,?,?,0)
            """, id,app,digest(),digest(),digest(),Timestamp.from(OLD),Timestamp.from(OLD),Timestamp.from(OLD));
    }
    static void fact(Long id, Long app, Long parent, UsageStatus status, Instant completed) {
        usage.append(new UsageRecord(id,app,1L,"SANDBOX","SANDBOX_INSTANCE",parent.toString(),"SANDBOX_OPERATION","op-"+id,
                "PROVIDER_MEASUREMENT",null,PrincipalType.SYSTEM,null,null,OLD,completed,status,null,
                List.of(new UsageMeasurement("cpuMillis",null,"PROVIDER_COUNTER")),Map.of("source","provider")));
    }
    static String digest() { return "sha256:" + "a".repeat(64); }
}
