package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowAdmission;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual SQL atomicity/fencing; node Job creation is a controlled native-table fixture, with no Tool/file/supplier execution. */
class FileParseFlowRuntimePostgresTest extends FileParseFlowPostgresSupport {
    static final String PARALLEL="{\"type\":\"PARALLEL\",\"id\":\"both\",\"join\":\"ALL\",\"branches\":[{\"code\":\"left\",\"body\":"+node("left-tool","inspect","{}")+"},{\"code\":\"right\",\"body\":"+node("right-tool","inspect","{}")+"}]}";
    static FlowExecutionAuthority coordinator() { return new FlowExecutionAuthority(7,1,900L,1,DEADLINE,900L,1,null,null,HASH,HASH,DEADLINE); }
    @Test void failedSecondJobInsertRollsBackTheWholeControlActivationAndBudget() {
        try(var engine=new FileParseToolFlowTestRuntime()) {
            var plan=compile(engine,PARALLEL);var created=new AtomicInteger();
            var runtime=new MybatisFileParseFlowRuntimeRepository(store,(run,node) -> {
                long id=node.id()+20000;job(id,run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),"PENDING",0);
                if(created.incrementAndGet()==2)throw new IllegalStateException("controlled second Job failure");return id;
            },(run,node,source) -> {throw new AssertionError("no manifest expected");},(run,attempt,result) -> null);
            var service=new FileParseFlowExecutionService(runs,runtime,run -> new FileParseFlowPlanResolver.Resolved(plan,false,false),engine.expressions,new FileParseFlowReducer(),CLOCK,(recoveryRun,recoveryAuthority) -> {});
            var ref=service.open(new FileParseFlowAdmission(owner(),plan,input(),window()));
            var before=runs.find(ref).orElseThrow().budget();
            assertThatThrownBy(() -> service.advance(ref,coordinator())).hasMessage("controlled second Job failure");
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_node",Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_id>20000",Integer.class)).isZero();
            assertThat(runs.find(ref).orElseThrow().budget()).isEqualTo(before);
        }
    }
    @Test void restartKeepsTheSameNodesAndAChildClaimInvalidatesAnOlderReducerSnapshot() {
        try(var engine=new FileParseToolFlowTestRuntime()) {
            var plan=compile(engine,PARALLEL);
            var runtime=new MybatisFileParseFlowRuntimeRepository(store,(run,node) -> {
                long id=node.id()+20000;job(id,run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),"PENDING",0);return id;
            },(run,node,source) -> {throw new AssertionError("no manifest expected");},(run,attempt,result) -> null);
            var service=new FileParseFlowExecutionService(runs,runtime,run -> new FileParseFlowPlanResolver.Resolved(plan,false,false),engine.expressions,new FileParseFlowReducer(),CLOCK,(recoveryRun,recoveryAuthority) -> {});
            var ref=service.open(new FileParseFlowAdmission(owner(),plan,input(),window()));service.advance(ref,coordinator());
            var restart=new FileParseFlowExecutionService(runs,runtime,run -> new FileParseFlowPlanResolver.Resolved(plan,false,false),engine.expressions,new FileParseFlowReducer(),CLOCK,(recoveryRun,recoveryAuthority) -> {});
            restart.advance(ref,coordinator());
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_node",Integer.class)).isEqualTo(3);
            assertThat(jdbc.queryForObject("select count(*) from async_job where job_id>20000",Integer.class)).isEqualTo(2);
            var before=runtime.load(ref,coordinator());
            var node=nodes.children(ref,jdbc.queryForObject("select id from file_parse_flow_node where kind='PARALLEL'",Long.class),0,100).getFirst();
            jdbc.update("update async_job set status='RUNNING',attempts=1 where job_id=?",node.currentJobId());
            var child=new FlowExecutionAuthority(7,1,900L,1,DEADLINE,node.currentJobId(),1,null,null,HASH,HASH,NOW.plusSeconds(60));
            nodes.claim(new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(new FileParseFlowRunRef(SCOPE,ref.runId()),node.id()),child,CLOCK).orElseThrow();
            assertThat(runtime.commit(ref,coordinator(),before.facts().versionNo(),new FileParseFlowReducer().advance(before.run(),plan,before.facts()))).isFalse();
        }
    }
    static io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan compile(FileParseToolFlowTestRuntime engine,String body) {
        var request=FileParseToolFlowTestRuntime.request(body);
        return engine.compiler.compile(new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(request.definition(),request.stageCode(),request.inputSchema(),
                io.saasforge.expression.model.ExpressionScopeKey.app(SCOPE.sourceAppId()),"profile:500",1L,request.limits(),io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.PUBLISH));
    }
    static String choice() {
        String eval="{\"type\":\"EVAL\",\"definition\":{\"providerCode\":\"AVIATOR\",\"providerContractVersion\":\"1\",\"dialectVersion\":\"SAFE_V1\",\"source\":\"true\"},\"resultType\":\"BOOLEAN\",\"inputs\":{}}";
        return "{\"type\":\"SWITCH\",\"id\":\"choice\",\"cases\":[{\"code\":\"first\",\"when\":"+eval+",\"body\":"+node("chosen","inspect","{}")+"}],\"default\":{\"code\":\"other\",\"body\":"+node("unchosen","inspect","{}")+"}}";
    }
    static MybatisFileParseFlowRuntimeRepository runtime() {
        return new MybatisFileParseFlowRuntimeRepository(store,(run,node) -> {
            long id=node.id()+20000;job(id,run.owner().scope().tenantId(),run.owner().scope().sourceAppId(),"PENDING",0);return id;
        },(run,node,source) -> {throw new AssertionError("no manifest expected");},(run,attempt,result) -> null);
    }
    @Test void realExpressionReceiptsSurviveRestartAndAcceptedToolOutputCompletesTheSameGraph() {
        try(var engine=new FileParseToolFlowTestRuntime()) {
            var plan=compile(engine,choice());var runtime=runtime();
            var service=new FileParseFlowExecutionService(runs,runtime,run -> new FileParseFlowPlanResolver.Resolved(plan,false,false),engine.expressions,new FileParseFlowReducer(),CLOCK,(recoveryRun,recoveryAuthority) -> {});
            var ref=service.open(new FileParseFlowAdmission(owner(),plan,input(),window()));service.advance(ref,coordinator());
            assertThat(jdbc.queryForObject("select expression_evaluation_count from file_parse_flow_run",Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision where decision_type='EXPRESSION_EVAL' and evidence->>'kind'='RESULT'",Integer.class)).isEqualTo(1);
            service.advance(ref,coordinator());assertThat(engine.evaluations).hasValue(1);
            var tool=jdbc.queryForMap("select id,current_job_id from file_parse_flow_node where kind='TOOL'");
            long nodeId=((Number)tool.get("id")).longValue(),jobId=((Number)tool.get("current_job_id")).longValue();
            jdbc.update("update async_job set status='RUNNING',attempts=1 where job_id=?",jobId);
            var child=new FlowExecutionAuthority(7,1,900L,1,DEADLINE,jobId,1,null,null,HASH,plan.tools().getFirst().descriptorDigest(),NOW.plusSeconds(60));
            var lease=nodes.claim(new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(ref,nodeId),child,CLOCK).orElseThrow();
            assertThat(attempts.accept(lease,io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(JSON.readTree("{\"nativeTextLength\":9}"))).accepted()).isTrue();
            jdbc.update("update async_job set status='SUCCEEDED' where job_id=?",jobId);
            assertThat(service.advance(ref,coordinator())).isInstanceOf(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult.Complete.class);
            assertThat(service.advance(ref,coordinator())).isInstanceOf(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult.Complete.class);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_node where kind='TOOL'",Integer.class)).isEqualTo(1);
            assertThat(engine.evaluations).hasValue(1);
        }
    }
    @Test void aPersistedFailedRunCannotBecomePendingOrDispatchMoreWork() {
        try(var engine=new FileParseToolFlowTestRuntime()) {
            var plan=compile(engine,choice());var runtime=runtime();
            var service=new FileParseFlowExecutionService(runs,runtime,run -> new FileParseFlowPlanResolver.Resolved(plan,false,false),engine.expressions,new FileParseFlowReducer(),CLOCK,(recoveryRun,recoveryAuthority) -> {});
            var ref=service.open(new FileParseFlowAdmission(owner(),plan,input(),window()));service.advance(ref,coordinator());
            jdbc.update("update file_parse_flow_run set state='FAILED',safe_error_code='FLOW_EVALUATION_FAILED' where id=?",ref.runId());
            assertThat(service.advance(ref,coordinator())).isInstanceOf(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult.Failed.class);
            assertThat(engine.evaluations).hasValue(1);
        }
    }
    @Test void missingNativeExpressionProviderIsAHardFailureWithAConservativeReservation() {
        try(var engine=new FileParseToolFlowTestRuntime()) {
            var plan=compile(engine,choice());var runtime=runtime();
            var absent=new io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter(
                    org.mockito.Mockito.mock(io.saasforge.expression.port.ExpressionCompiler.class),org.mockito.Mockito.mock(io.saasforge.expression.port.ExpressionEvaluator.class),
                    io.saasforge.expression.registry.ExpressionEngineRegistry.from(java.util.List.of()));
            var service=new FileParseFlowExecutionService(runs,runtime,run -> new FileParseFlowPlanResolver.Resolved(plan,false,false),absent,new FileParseFlowReducer(),CLOCK,(recoveryRun,recoveryAuthority) -> {});
            var ref=service.open(new FileParseFlowAdmission(owner(),plan,input(),window()));
            assertThat(service.advance(ref,coordinator())).isInstanceOf(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult.Failed.class);
            assertThat(jdbc.queryForObject("select expression_evaluation_count from file_parse_flow_run",Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_node where kind='TOOL'",Integer.class)).isZero();
            var restart=new FileParseFlowExecutionService(runs,runtime,run -> new FileParseFlowPlanResolver.Resolved(plan,false,false),engine.expressions,new FileParseFlowReducer(),CLOCK,(recoveryRun,recoveryAuthority) -> {});
            assertThat(restart.advance(ref,coordinator())).isInstanceOf(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult.Failed.class);
            assertThat(engine.evaluations).hasValue(0);
        }
    }

    @Test void compositeCollectedFailurePersistsAResolvableSubtreeAcrossRestartAndControlProofReplay() {
        try (var engine = new FileParseToolFlowTestRuntime()) {
            String schema = "{\"type\":\"object\",\"x-flow-collect-outcomes\":true,\"properties\":{\"pages\":{\"type\":\"array\",\"maxItems\":2,\"x-flow-port\":\"PAGE_MANIFEST\",\"items\":{\"type\":\"object\",\"properties\":{\"label\":{\"type\":\"string\"}},\"required\":[\"label\"],\"additionalProperties\":false}}},\"required\":[\"pages\"],\"additionalProperties\":false}";
            String body = "{\"type\":\"FOREACH\",\"id\":\"pages\",\"items\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/pages\"},\"parallelism\":2,\"failurePolicy\":\"COLLECT_OUTCOMES\",\"body\":" + PARALLEL + "}";
            var request = FileParseToolFlowTestRuntime.request(body, schema);
            var plan = engine.compiler.compile(new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(
                    request.definition(), request.stageCode(), request.inputSchema(), io.saasforge.expression.model.ExpressionScopeKey.app(SCOPE.sourceAppId()),
                    "profile:500", 1L, request.limits(), io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest.Mode.PUBLISH));
            var input = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot(input().definition(),
                    new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.Payload(JSON.readTree("{\"pages\":[{\"label\":\"bad\"},{\"label\":\"good\"}]}"), 262144));
            var runtime = new MybatisFileParseFlowRuntimeRepository(store, (run, node) -> {
                long id = node.id() + 20000;
                job(id, run.owner().scope().tenantId(), run.owner().scope().sourceAppId(), "PENDING", 0);
                return id;
            }, (run, node, source) -> java.util.stream.IntStream.range(0, source.size()).mapToObj(order ->
                    new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.ManifestItem(IDS.incrementAndGet(), SCOPE, run.id(), node.id(),
                            order == 0 ? "file-a/1" : "file-b/1", order,
                            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.SourceKind.ARTIFACT, 100L + order, HASH, HASH,
                            new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.Payload(source.get(order), 262144), NOW, "async-job:900")).toList(),
                    (run, attempt, result) -> null);
            io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver resolver = run -> new FileParseFlowPlanResolver.Resolved(plan, false, true);
            var service = new FileParseFlowExecutionService(runs, runtime, resolver, engine.expressions, new FileParseFlowReducer(), CLOCK, (run, authority) -> {});
            var ref = service.open(new FileParseFlowAdmission(owner(), plan, input, window()));
            service.advance(ref, coordinator());
            var tools = jdbc.queryForList("select id,current_job_id,item_key from file_parse_flow_node where kind='TOOL' order by id");
            assertThat(tools).hasSize(4);
            for (var tool : tools) {
                long nodeId = ((Number) tool.get("id")).longValue(), jobId = ((Number) tool.get("current_job_id")).longValue();
                jdbc.update("update async_job set status='RUNNING',attempts=1 where job_id=?", jobId);
                var child = new FlowExecutionAuthority(7, 1, 900L, 1, DEADLINE, jobId, 1, null, null, HASH, plan.tools().getFirst().descriptorDigest(), NOW.plusSeconds(60));
                var lease = nodes.claim(new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(ref, nodeId), child, CLOCK).orElseThrow();
                var result = tool.get("item_key").equals("file-a/1")
                        ? new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult(null, java.util.List.of(), java.util.List.of(), new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.Failure(
                                io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind.CONTENT, "FIELD_MISSING", java.util.Set.of(io.saasforge.fileparsing.core.quality.FileParseContentFailureReason.FIELD_MISSING), java.util.List.of(99L)))
                        : io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(JSON.readTree("{\"nativeTextLength\":2}"));
                assertThat(attempts.accept(lease, result).accepted()).isTrue();
                jdbc.update("update async_job set status='SUCCEEDED' where job_id=?", jobId);
            }
            var restart = new FileParseFlowExecutionService(runs, runtime, resolver, engine.expressions, new FileParseFlowReducer(), CLOCK, (run, authority) -> {});
            assertThat(restart.advance(ref, coordinator())).isInstanceOf(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowAdvanceResult.Complete.class);
            var proof = new MybatisFileParseFlowProofRepository(store, (run, attempt, result) -> null).read(owner(), ref);
            var failed = proof.facts().nodes().values().stream().filter(v -> v.node().kind() == io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.PARALLEL
                    && "file-a/1".equals(v.node().itemKey())).findFirst().orElseThrow();
            assertThat(failed.terminalAttemptId()).isNull();
            assertThat(proof.attempts()).filteredOn(v -> failed.node().id().equals(proof.facts().nodes().values().stream()
                    .filter(n -> n.node().id().equals(v.nodeId())).findFirst().orElseThrow().node().parentNodeId())).hasSize(2);
            var raw = proof.facts();
            var historical = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(raw.versionNo(), raw.now(), raw.nodes(), raw.manifests(), raw.decisions(), raw.evaluations(), false, true, raw.unknownNodes());
            var replay = new FileParseFlowReducer().verifyAccepted(proof.run(), plan, historical);
            assertThat(replay.output().json().at("/items/0/errorRef").asString()).isEqualTo("node/" + failed.node().id());
            assertThat(replay.output().json().at("/items/1/outcome").asString()).isEqualTo("SUCCEEDED");
            assertThat(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(replay.output().json())).isEqualTo(proof.run().resultDigest());
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt", Integer.class)).isEqualTo(4);
        }
    }

}
