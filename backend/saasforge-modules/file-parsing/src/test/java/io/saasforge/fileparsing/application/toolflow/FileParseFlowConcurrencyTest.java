package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.adapter.persistence.mybatis.resource.PostgresFileParseResourceAdmission;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetedInvocationPort;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real PostgreSQL budget races and executing Tool bodies; owner/lease metadata is a controlled fixture. */
@Testcontainers
class FileParseFlowConcurrencyTest {
    @Container static final PostgreSQLContainer DATABASE=new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    @BeforeAll static void initialize() throws Exception {
        var source=new DriverManagerDataSource(DATABASE.getJdbcUrl(),DATABASE.getUsername(),DATABASE.getPassword());
        PlatformSchemaFixture.initialize(source);jdbc=new JdbcTemplate(source);tx=new TransactionTemplate(new DataSourceTransactionManager(source));
    }
    @Test void fiveRunnableToolsShareFourActualOwnerSlotsWithoutAnOuterPoolHoldingOne() throws Exception {
        String branches=java.util.stream.IntStream.range(0,5).mapToObj(i -> "{\"code\":\"branch-"+i+"\",\"body\":"+node("tool-"+i,"inspect","{}")+"}")
                .collect(java.util.stream.Collectors.joining(","));
        try (var f=new FileParseFlowControlHarness("{\"type\":\"PARALLEL\",\"id\":\"root\",\"join\":\"ALL\",\"branches\":["+branches+"]}")) {
            f.settle();
            var active=new AtomicInteger();var maximum=new AtomicInteger();var calls=new AtomicInteger();
            var entered=new CountDownLatch(4);var released=new CountDownLatch(1);
            FileParseTool tool=new FileParseTool() {
                public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor() {
                    return FileParseToolFlowTestRuntime.tool("inspect",FileParseToolFlowTestRuntime.EMPTY,FileParseToolFlowTestRuntime.NUMERIC_OUTPUT).descriptor();
                }
                public FileParseToolResult execute(FileParseToolInput input,FileParseToolExecutionContext context) {
                    maximum.accumulateAndGet(active.incrementAndGet(),Math::max);calls.incrementAndGet();entered.countDown();
                    try { assertThat(released.await(20,TimeUnit.SECONDS)).isTrue(); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt();throw new IllegalStateException(interrupted); }
                    finally {active.decrementAndGet();}
                    return FileParseToolResult.success(FileParseFlowControlHarness.JSON.readTree("{\"nativeTextLength\":10}"));
                }
            };
            var admission=new PostgresFileParseResourceAdmission(jdbc,tx,Clock.fixed(FileParseFlowControlHarness.NOW,ZoneOffset.UTC));
            var invoker=new FileParseFlowBudgetedInvocationPort(admission,FileParseFlowToolInvocationPort.pure(),4,1);
            var leaves=f.activeTools().stream().map(a -> f.nodes.get(a.instanceKey()).node()).toList();
            var results=new ArrayList<java.util.concurrent.Future<Boolean>>();
            try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
                for (int i=0;i<5;i++) {
                    var original=leaves.get(i);long jobId=700L+i;
                    var n=new FileParseFlowRuntimeRecords.NodeSnapshot(original.id(),original.scope(),original.flowRunId(),original.nodePath(),original.instanceKey(),original.parentNodeId(),
                            original.itemKey(),original.itemOrder(),original.kind(),original.state(),0,1,jobId,null,null,null,null,null,null,original.executionRef(),original.createdAt(),original.updatedAt(),0);
                    var job=AsyncJob.create(new SubmitAsyncJobCommand(7L,21L,"fixture-node","FLOW",n.id().toString(),Map.of(),3,"node-"+i,AsyncJobTriggerMode.SCHEDULED,0,Duration.ofSeconds(600)),
                            jobId,AsyncJobRequester.system(),null,FileParseFlowControlHarness.NOW);
                    job.markRunning(FileParseFlowControlHarness.NOW);
                    var authority=new FlowExecutionAuthority(7,1,90L,1,f.run.deadline(),jobId,1,null,null,"a".repeat(64),"b".repeat(64),f.run.deadline());
                    var lease=new FileParseFlowNodeLease(new FlowNodeRef(new FileParseFlowRunRef(n.scope(),n.flowRunId()),n.id()),900L+i,1,authority,"lease-token","async-job:"+jobId+"/attempt:1");
                    results.add(pool.submit(() -> {
                        try (var prepared=invoker.prepare(f.run,n,tool,new FileParseToolInput(Map.of(),Map.of(),List.of()),job,f.run.deadline())) {
                            prepared.execute(lease);return true;
                        } catch (FileParseResourceWait wait) {return false;}
                    }));
                }
                try {
                    assertThat(entered.await(20,TimeUnit.SECONDS)).isTrue();
                    assertThat(maximum).hasValue(4);assertThat(calls).hasValue(4);
                    assertLegacyRootSharesTheSameBudget(f.run.deadline());
                } finally {released.countDown();}
                var outcomes=new ArrayList<Boolean>();for (var result:results)outcomes.add(result.get(20,TimeUnit.SECONDS));
                assertThat(outcomes).containsExactlyInAnyOrder(true,true,true,true,false);
            }
            assertThat(maximum).hasValue(4);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_resource_lease where state='ACTIVE'",Integer.class)).isZero();
        }
    }
    private static void assertLegacyRootSharesTheSameBudget(java.time.Instant deadline) {
        var requests=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class);
        var request=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseRequestSnapshot.class);
        org.mockito.Mockito.when(request.status()).thenReturn(io.saasforge.fileparsing.core.request.FileParseRequestStatus.PROCESSING);
        org.mockito.Mockito.when(request.asyncJobId()).thenReturn(90L);
        org.mockito.Mockito.when(requests.findSnapshotById(7L,21L,10L)).thenReturn(java.util.Optional.of(request));
        org.mockito.Mockito.when(request.tenantId()).thenReturn(7L);
        org.mockito.Mockito.when(request.sourceAppId()).thenReturn(21L);
        org.mockito.Mockito.when(request.requestId()).thenReturn(10L);
        org.mockito.Mockito.when(request.bizType()).thenReturn("PARSE_FIXTURE");
        org.mockito.Mockito.when(request.bizId()).thenReturn("10");
        var jobs = org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobRepository.class);
        var job = AsyncJob.create(new SubmitAsyncJobCommand(7L, 21L, "file-parsing.pipeline", "PARSE_FIXTURE", "10",
                Map.of("requestId", "10"), 3, "ordinary-root", AsyncJobTriggerMode.THREAD, 0,
                Duration.between(FileParseFlowControlHarness.NOW, deadline)),
                90L, AsyncJobRequester.system(), null, FileParseFlowControlHarness.NOW);
        job.markRunning(FileParseFlowControlHarness.NOW);
        org.mockito.Mockito.when(jobs.findById(7L, 21L, 90L)).thenReturn(java.util.Optional.of(job));
        var windows = new io.saasforge.fileparsing.application.scheduling.FileParseExecutionDeadline(jobs);
        var admitted=new AtomicInteger();
        var admission=new PostgresFileParseResourceAdmission(jdbc,tx,Clock.fixed(FileParseFlowControlHarness.NOW,ZoneOffset.UTC));
        try (var legacy=new io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls(admission,requests,
                new io.saasforge.fileparsing.config.FileParsingProperties(),Clock.fixed(FileParseFlowControlHarness.NOW,ZoneOffset.UTC),List.of()).withExecutionDeadline(windows)) {
            assertThatThrownBy(() -> legacy.execute(7L,21L,10L,"ordinary-root","ai","other-provider","default",Duration.ofSeconds(1),
                    () -> {admitted.incrementAndGet();return "known";})).isInstanceOf(FileParseResourceWait.class);
            assertThat(admitted).hasValue(0);
        }
    }
}
