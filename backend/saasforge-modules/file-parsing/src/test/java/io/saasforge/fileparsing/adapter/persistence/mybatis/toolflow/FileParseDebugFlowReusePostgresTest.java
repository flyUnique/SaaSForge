package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRepository;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.fileparsing.support.FileParseToolFlowFixtures;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

/** Actual PostgreSQL owner/Flow/native intent and confirmation. Supplier outcomes are explicitly controlled. */
class FileParseDebugFlowReusePostgresTest extends FileParseFlowPostgresSupport {
    @ParameterizedTest @ValueSource(booleans={false,true})
    void onlyConfirmedNativeOutcomesAreReusableAndCancellationCannotClearUncertainty(boolean known) {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var repository=new PostgresFileParseDebugRepository(jdbc,tx,JSON);var scope=new FileParseDebugRecords.Scope(7L,10L);
            var descriptor=FileParseToolFlowFixtures.descriptor("test.native","1",FileParseToolDescriptor.EffectClass.EXTERNAL_CALL,
                    FileParseStageCode.EXTRACT,FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY);
            var tool=new io.saasforge.fileparsing.port.toolflow.FileParseTool() {
                @Override public FileParseToolDescriptor descriptor(){return descriptor;}
                @Override public FileParseToolResult execute(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput input,
                        io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext context){throw new AssertionError("metadata fixture only");}
            };
            var tools=new FileParseToolRegistry(List.of(tool));var definition=FileParseFlowDefinition.parse("""
                    {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"native","tool":{"code":"test.native","version":"1"},
                    "inputs":{},"parameters":{},"retry":{"maxAttempts":3}}}
                    """);
            var plan=new FileParseFlowCompiler(tools,runtime.expressions).compile(new FileParseFlowCompileRequest(definition,FileParseStageCode.EXTRACT,
                    new FileParseFlowPortSchema(descriptor.inputSchema()),io.saasforge.expression.model.ExpressionScopeKey.app(10L),"debug-target",1,
                    FileParseFlowLimits.defaults(),FileParseFlowCompileRequest.Mode.PUBLISH));
            var owner=new FileParseFlowOwner.DebugOwner(SCOPE,700L,710L,FileParseFlowOwner.Side.CANDIDATE,"root-a",FileParseStageCode.EXTRACT,
                    FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,HASH,null);
            var old=repository.findRun(scope,700L).orElseThrow();var flow=runs.freeze(owner,plan,new FileParseFlowInputSnapshot(
                    new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:700",old.frozenDigest()),input().input()),
                    new FileParseFlowExecutionWindow(3,970L,null,1,DEADLINE,3L,1,"async-job:970/attempt:1"));
            var ref=new FileParseFlowRunRef(SCOPE,flow.id());
            repository.suspendCaseForFlow(new FileParseDebugRecords.Lease(repository.pageRunCases(scope,700L,0,100).getFirst(),3),List.of(ref),NOW);
            var node=nodes.activate(ref,"body",FileParseFlowNodeIdentity.key(plan.digest(),"body",Map.of()),null,null,null,definition.body().kind(),901L,"async-job:970/attempt:1");
            var authority=new FlowExecutionAuthority(3,1,970L,1,DEADLINE,901L,1,3L,1,HASH,plan.tools().getFirst().descriptorDigest(),NOW.plusSeconds(60));
            var lease=nodes.claim(new FlowNodeRef(ref,node.id()),authority,CLOCK).orElseThrow();
            var nativeRepository=new MybatisFileParseFlowNativeCallRepository(store,ignored -> new FileParseFlowPlanResolver.Resolved(plan,false,false),tools);
            var dispatches=new AtomicInteger();
            var operation=new NativeCallOperation() {
                @Override public String nativeKind(){return "AI_INVOCATION";}
                @Override public FileParseToolDescriptor.PortGrant requiredGrant(){return FileParseToolDescriptor.PortGrant.AI;}
                @Override public Preparation prepare(String identity,NativeCallPlan call) {
                    // The controlled owning source is a real scoped native invocation row; no success/Flow result is synthesized.
                    long id=IDS.incrementAndGet();
                    jdbc.update("""
                            insert into ai_invocation(id,source_app_id,tenant_id,invocation_type,status,provider_code,model_name,biz_type,biz_id,idempotency_key,
                                retention_expires_at,created_at,updated_at,attempt_count)
                            values (?,10,7,'AGENT_MODEL_TURN','PENDING','controlled','controlled-model','FILE_PARSE_DEBUG_RUN','700',?,?,?,?,0)
                            """,id,identity,at(DEADLINE),at(NOW),at(NOW));
                    return new Preparation(new FileParseFlowRuntimeRecords.NativeReference("AI_INVOCATION",id,FileParseFlowRuntimeRecords.NativeUse.DISPATCH,call.slot(),call.targetBindingDigest()),true);
                }
                @Override public void verify(FileParseFlowRuntimeRecords.NativeReference reference,String identity,NativeCallPlan call) {
                    assertThat(jdbc.queryForObject("select count(*) from ai_invocation where source_app_id=10 and tenant_id=7 and id=? and idempotency_key=?",Integer.class,reference.id(),identity)).isOne();
                }
                @Override public NativeCallOutcome dispatch(FileParseFlowRuntimeRecords.NativeReference reference,NativeCallPlan call) {
                    dispatches.incrementAndGet();
                    var digest=io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.createObjectNode());
                    jdbc.update("""
                            update ai_invocation set status=?,completed_at=?,request_payload='{}',request_digest=?,response_payload=?,response_digest=?,provider_error_code=?
                            where tenant_id=7 and source_app_id=10 and id=?
                            """,known?"SUCCEEDED":"FAILED",at(NOW),digest,known?"{}":null,known?digest:null,known?null:"AI_STREAM_OUTCOME_UNKNOWN",reference.id());
                    return known?new NativeCallOutcome.KnownReturned(reference,JSON.createObjectNode()):new NativeCallOutcome.Unknown(reference,"CONTROLLED_OUTCOME_UNKNOWN");
                }
                @Override public NativeCallOutcome lookup(FileParseFlowRuntimeRecords.NativeReference reference,NativeCallPlan call) {
                    assertThat(dispatches).hasValue(1);
                    var status=jdbc.queryForObject("select status from ai_invocation where source_app_id=10 and tenant_id=7 and id=?",String.class,reference.id());
                    return "SUCCEEDED".equals(status)?new NativeCallOutcome.KnownReturned(reference,JSON.createObjectNode()):new NativeCallOutcome.Unknown(reference,"CONTROLLED_OUTCOME_UNKNOWN");
                }
            };
            var call=new NativeCallPlan("AI_INVOCATION","controlled","1",HASH,HASH,"generate",1,authority.leaseUntil());
            new FileParseFlowNativeCallService(nativeRepository).execute(lease,call,operation,(original,dispatch) -> dispatch.get());
            assertThat(repository.hasUnresolvedNativeCalls(scope,700L)).isEqualTo(!known);
            assertThat(repository.hasUnresolvedNativeCalls(new FileParseDebugRecords.Scope(7L,20L),700L)).isFalse();
            assertThat(repository.hasUnresolvedNativeCalls(new FileParseDebugRecords.Scope(8L,10L),700L)).isFalse();
            if(!known) {
                var original=nativeRepository.reserve(lease,call,operation);
                decisions.append(new io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision(lease.node(),1,
                        FileParseFlowRuntimeRecords.DecisionType.NATIVE_CONFIRMATION,"forged-plan-digest",lease.attemptId(),null,HASH,HASH,
                        JSON.valueToTree(Map.of("nativeReference",original.reference(),"nativePlanDigest","b".repeat(64),"callIdentity",original.callIdentity(),
                                "outcome","KNOWN_RETURNED","resultDigest",HASH)),null,null,null,lease.executionRef()));
                assertThat(repository.hasUnresolvedNativeCalls(scope,700L)).as("a claimed confirmation for another native plan cannot clear UNKNOWN").isTrue();
            }
            repository.cancel(scope,700L,8L,NOW.plusSeconds(1));
            assertThat(repository.hasUnresolvedNativeCalls(scope,700L)).isEqualTo(!known);
            assertThat(dispatches).hasValue(1);
        }
    }
}
