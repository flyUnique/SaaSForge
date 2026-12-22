package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseExecutionUnitMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseExecutionUnitRepository;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseRepairSource;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real SQL supervision/lease transitions; no recognition, artifact or business effects. */
class FileParseFlowUnitSupervisionTest extends FileParseFlowPostgresSupport {
    private static final FileParseExecutionScope UNIT_SCOPE = new FileParseExecutionScope(7L,10L,100L);
    private FileParseExecutionUnitRepository units;

    @BeforeEach void repository() {
        var proxy = new ProxyFactory(new MybatisFileParseExecutionUnitRepository(sql.getMapper(FileParseExecutionUnitMapper.class),JSON,IDS::incrementAndGet,CLOCK));
        proxy.addAdvice(new TransactionInterceptor(tx.getTransactionManager(),new AnnotationTransactionAttributeSource()));
        units = (FileParseExecutionUnitRepository) proxy.getProxy();
    }

    @Test void suspendedRootResumesTheSameAttemptAcrossThreeParentTicksAndCancellationFencesIt() {
        insert(800L,root(),false);
        var lease = units.findByUnitCode(UNIT_SCOPE,"root").orElseThrow();
        var run = runs.freeze(new FileParseFlowOwner.UnitOwner(SCOPE,100L,800L,800L,
                FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,null,FileParseStageCode.EXTRACT),plan(),input(),unitWindow());
        var suspended = units.suspendForFlow(lease,new FileParseFlowRunRef(SCOPE,run.id()));
        assertThat(suspended.unit().leaseUntil()).isNull();
        assertThat(suspended.unit().attempt()).isEqualTo(1);
        assertThat(units.claim(UNIT_SCOPE,"root",7,NOW,NOW.plusSeconds(60))).isEmpty();
        jdbc.update("update async_job set attempts=4 where job_id=900");
        var resumed = units.resumeFlow(suspended,coordinator(run,4));
        assertThat(resumed.attempt()).isEqualTo(1);
        assertThat(resumed.generation()).isEqualTo(7);
        var waitingAgain = units.suspendForFlow(resumed,new FileParseFlowRunRef(SCOPE,run.id()));
        assertThat(waitingAgain.unit().flowSupervision()).isEqualTo(suspended.unit().flowSupervision());
        jdbc.update("update async_job set status='CANCELLED',cancellation_requested_at=? where job_id=900",at(NOW));
        assertThatThrownBy(() -> units.resumeFlow(waitingAgain,coordinator(run,4))).hasMessage("FILE_PARSE_UNIT_FLOW_SUPERVISION_STALE");
        assertThat(units.findByUnitCode(UNIT_SCOPE,"root").orElseThrow().state()).isEqualTo(FileParseUnitSnapshot.State.WAITING_NODES);
    }


    @Test void repairFlowDefinitionBelongsToTheFrozenPolicySourceRatherThanTheRoutedExecutionTarget() {
        jdbc.execute("""
                insert into file_parse_profile_version select (jsonb_populate_record(null::file_parse_profile_version,
                    to_jsonb(v)||jsonb_build_object('id',501,'version_no',2,'content_hash',repeat('b',64)))).* from file_parse_profile_version v where id=500
                """);
        var target=new FileParseUnitPlan("root",77L,List.of(99L),501L,"handler","flow.extract","1",Map.of(),HASH,null,FileParseUnitKind.ROOT,null);
        insert(800L,target,true);
        jdbc.update("update file_parse_request set current_stage_code='BUSINESS_MATCH' where id=100");
        jdbc.update("update file_parse_stage_receipt set stage_code='BUSINESS_MATCH' where id=400");
        var source=new FileParseRepairSource(7,1,CanonicalJson.sha256Hex(JSON.readTree("{}")));
        var repair=new FileParseUnitPlan("repair",77L,List.of(99L),501L,"handler","flow.extract","1",Map.of(),HASH,"root",FileParseUnitKind.REPAIR,source);
        insert(801L,repair,false);
        var run=runs.freeze(new FileParseFlowOwner.UnitOwner(SCOPE,100L,801L,800L,FileParseFlowOwner.Purpose.REPAIR,
                "round-1",CanonicalJson.sha256Hex(JSON.valueToTree(source)),FileParseStageCode.BUSINESS_MATCH),plan(),input(),unitWindow());
        assertThat(run.definition().profileVersionId()).isEqualTo(500L);
        assertThat(units.findByUnitCode(UNIT_SCOPE,"repair").orElseThrow().plan().profileVersionId()).isEqualTo(501L);
        var waiting=units.suspendForFlow(units.findByUnitCode(UNIT_SCOPE,"repair").orElseThrow(),new FileParseFlowRunRef(SCOPE,run.id()));
        assertThat(units.resumeFlow(waiting,coordinator(run,1)).attempt()).isEqualTo(1);
        jdbc.update("update async_job set status='CANCELLED',cancellation_requested_at=? where job_id=900",at(NOW));
        assertThatThrownBy(() -> units.suspendForFlow(units.findByUnitCode(UNIT_SCOPE,"repair").orElseThrow(),new FileParseFlowRunRef(SCOPE,run.id())))
                .hasMessage("FILE_PARSE_UNIT_FLOW_SUPERVISION_STALE");
    }

    @Test void repairRoundsOwnDistinctFlowsAndKeepTheSuccessfulRootWithoutReclaimingItsLease() {
        insert(800L,root(),true);
        jdbc.update("update file_parse_request set current_stage_code='BUSINESS_MATCH' where id=100");
        jdbc.update("update file_parse_stage_receipt set stage_code='BUSINESS_MATCH' where id=400");
        var source = new FileParseRepairSource(7,1,CanonicalJson.sha256Hex(JSON.readTree("{}")));
        var refs = new java.util.ArrayList<FileParseFlowRunRef>();
        for (int round=1;round<=2;round++) {
            long id=800L+round;
            var repair = new FileParseUnitPlan("repair-"+round,77L,List.of(99L),500L,"handler","flow.extract","1",Map.of(),HASH,"root",FileParseUnitKind.REPAIR,source);
            insert(id,repair,false);
            var run = runs.freeze(new FileParseFlowOwner.UnitOwner(SCOPE,100L,id,800L,FileParseFlowOwner.Purpose.REPAIR,
                    "round-"+round,CanonicalJson.sha256Hex(JSON.valueToTree(source)),FileParseStageCode.BUSINESS_MATCH),plan(),input(),unitWindow());
            var ref = new FileParseFlowRunRef(SCOPE,run.id()); refs.add(ref);
            var suspended = units.suspendForFlow(units.findByUnitCode(UNIT_SCOPE,repair.unitCode()).orElseThrow(),ref);
            assertThat(run.owner().owningStage()).isEqualTo(FileParseStageCode.BUSINESS_MATCH);
            assertThat(run.owner().toolStage()).isEqualTo(FileParseStageCode.EXTRACT);
            assertThat(units.resumeFlow(suspended,coordinator(run,1)).attempt()).isEqualTo(1);
        }
        assertThat(refs).doesNotHaveDuplicates();
        var original = units.findByUnitCode(UNIT_SCOPE,"root").orElseThrow();
        assertThat(original.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED);
        assertThat(original.leaseUntil()).isNull();
        assertThat(original.attempt()).isEqualTo(1);
    }
    @Test void targetOwnedRepairPolicyRequiresItsExactScopedDefinitionAndCannotBorrowTheRootProfile() {
        var policy=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(FileParseStageCode.BUSINESS_MATCH,
                "business-handler.match","2","native",1,false,Map.of("repair",Map.of("rounds",List.of(Map.of("code","round-1","processorCode","flow.extract","processorVersion","1","parameters",Map.of())))));
        jdbc.update("""
                insert into file_parse_profile_version select (jsonb_populate_record(null::file_parse_profile_version,
                    to_jsonb(v)||jsonb_build_object('id',501,'version_no',2,'content_hash',repeat('b',64),'stage_config',?::jsonb))).*
                    from file_parse_profile_version v where id=500 and app_id=?
                """,JSON.writeValueAsString(List.of(policy)),SCOPE.sourceAppId());
        var target=new FileParseUnitPlan("root",77L,List.of(99L),501L,"handler","flow.extract","1",Map.of(),HASH,null,FileParseUnitKind.ROOT,null);insert(800L,target,true);
        jdbc.update("update file_parse_request set current_stage_code='BUSINESS_MATCH' where id=100");jdbc.update("update file_parse_stage_receipt set stage_code='BUSINESS_MATCH' where id=400");
        var source=new FileParseRepairSource(7,1,CanonicalJson.sha256Hex(JSON.readTree("{}")));
        insert(801L,new FileParseUnitPlan("repair",77L,List.of(99L),501L,"handler","flow.extract","1",Map.of(),HASH,"root",FileParseUnitKind.REPAIR,source),false);
        var owner=new FileParseFlowOwner.UnitOwner(SCOPE,100L,801L,800L,FileParseFlowOwner.Purpose.REPAIR,"round-1",CanonicalJson.sha256Hex(JSON.valueToTree(source)),FileParseStageCode.BUSINESS_MATCH);
        assertThatThrownBy(()->runs.freeze(owner,plan(),input(),unitWindow())).isInstanceOf(IllegalStateException.class);
        var exact=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot(
                new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,501L,null,null),input().input());
        assertThat(runs.freeze(owner,plan(),exact,unitWindow()).definition().profileVersionId()).isEqualTo(501L);
        assertThat(jdbc.queryForObject("select profile_version_id from file_parse_request where id=100",Long.class)).isEqualTo(500L);
    }
    @Test void repairPolicySelectionCannotReadATargetProfileFromAnotherApp() {
        jdbc.execute("""
                insert into file_parse_profile_version select (jsonb_populate_record(null::file_parse_profile_version,
                    to_jsonb(v)||jsonb_build_object('id',501,'app_id',20,'version_no',2,'content_hash',repeat('b',64)))).*
                    from file_parse_profile_version v where id=500
                """);
        var target=new FileParseUnitPlan("root",77L,List.of(99L),501L,"handler","flow.extract","1",Map.of(),HASH,null,FileParseUnitKind.ROOT,null);insert(800L,target,true);
        jdbc.update("update file_parse_request set current_stage_code='BUSINESS_MATCH' where id=100");jdbc.update("update file_parse_stage_receipt set stage_code='BUSINESS_MATCH' where id=400");
        var source=new FileParseRepairSource(7,1,CanonicalJson.sha256Hex(JSON.readTree("{}")));
        insert(801L,new FileParseUnitPlan("repair",77L,List.of(99L),501L,"handler","flow.extract","1",Map.of(),HASH,"root",FileParseUnitKind.REPAIR,source),false);
        var owner=new FileParseFlowOwner.UnitOwner(SCOPE,100L,801L,800L,FileParseFlowOwner.Purpose.REPAIR,"round-1",CanonicalJson.sha256Hex(JSON.valueToTree(source)),FileParseStageCode.BUSINESS_MATCH);
        assertThatThrownBy(()->runs.freeze(owner,plan(),input(),unitWindow())).isInstanceOf(IllegalStateException.class).hasMessage("FLOW_REPAIR_POLICY_TARGET_UNAVAILABLE");
    }

    @Test void realFailureRetryIncrementsTheUnitAttemptAndRejectsTheOldSupervision() {
        insert(800L,root(),false);
        var lease = units.findByUnitCode(UNIT_SCOPE,"root").orElseThrow();
        var run = runs.freeze(new FileParseFlowOwner.UnitOwner(SCOPE,100L,800L,800L,
                FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,null,FileParseStageCode.EXTRACT),plan(),input(),unitWindow());
        var ref = new FileParseFlowRunRef(SCOPE,run.id());
        assertThatThrownBy(() -> units.suspendForFlow(lease,new FileParseFlowRunRef(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,20L),run.id())))
                .hasMessage("FILE_PARSE_UNIT_FLOW_SUSPENSION_STALE");
        var waiting = units.suspendForFlow(lease,ref);
        var resumed = units.resumeFlow(waiting,coordinator(run,1));
        assertThat(units.fail(resumed,io.saasforge.fileparsing.core.flow.FileParseUnitFailure.standard("TRANSIENT",true),NOW)).isTrue();
        var retry = units.claim(UNIT_SCOPE,"root",7,NOW,DEADLINE).orElseThrow();
        assertThat(retry.attempt()).isEqualTo(2);
        assertThat(retry.flowSupervision()).isNull();
        assertThatThrownBy(() -> units.resumeFlow(waiting,coordinator(run,1))).hasMessage("FILE_PARSE_UNIT_FLOW_SUPERVISION_STALE");
    }

    @Test void unitCannotPublishSuccessBeforeItsOwnFlowHasCompleted() {
        insert(800L,root(),false);
        var lease = units.findByUnitCode(UNIT_SCOPE,"root").orElseThrow();
        runs.freeze(new FileParseFlowOwner.UnitOwner(SCOPE,100L,800L,800L,
                FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,null,FileParseStageCode.EXTRACT),plan(),input(),unitWindow());
        var output = JSON.readTree("{}");
        assertThatThrownBy(() -> units.complete(lease,output,CanonicalJson.sha256Hex(output),List.of(),NOW))
                .hasMessage("FILE_PARSE_UNIT_FLOW_INCOMPLETE");
        assertThat(units.findByUnitCode(UNIT_SCOPE,"root").orElseThrow().state()).isEqualTo(FileParseUnitSnapshot.State.RUNNING);
    }

    @Test void aWindowDecisionSuppliesTheNewUnitSupervisionWithoutChangingTheFirstPlan() {
        insert(800L,root(),false);
        var run=runs.freeze(new FileParseFlowOwner.UnitOwner(SCOPE,100L,800L,800L,FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,null,
                FileParseStageCode.EXTRACT),plan(),input(),unitWindow());
        ready(run);
        jdbc.update("update file_parse_request set version_no=8 where id=100");
        jdbc.update("update file_parse_execution_unit set generation=8,attempt=2,lease_until=? where id=800",at(DEADLINE.plusSeconds(600)));
        jdbc.update("update async_job set attempts=2,timeout_at=? where job_id=900",at(DEADLINE.plusSeconds(600)));
        jdbc.update("update file_parse_stage_receipt set request_generation=8,stage_attempt=2,job_attempt=2 where id=400");
        var window=new FileParseFlowExecutionWindow(8,900L,400L,2,DEADLINE.plusSeconds(600),8L,2,"async-job:900/attempt:2");
        var ref=new FileParseFlowRunRef(SCOPE,run.id());var adopted=runs.adoptWindow(ref,plan(),window);
        assertThat(adopted.planSnapshot()).isEqualTo(run.planSnapshot());
        assertThat(runs.currentWindow(ref)).isEqualTo(window);
        var waiting=units.suspendForFlow(units.findByUnitCode(UNIT_SCOPE,"root").orElseThrow(),ref);
        assertThat(waiting.unit().flowSupervision().generation()).isEqualTo(8);
        var authority=new FlowExecutionAuthority(8,2,900L,2,window.deadline(),900L,2,8L,2,adopted.inputDigest(),adopted.planDigest(),window.deadline());
        assertThat(units.resumeFlow(waiting,authority).attempt()).isEqualTo(2);
    }

    private static FileParseUnitPlan root() {
        return new FileParseUnitPlan("root",77L,List.of(99L),500L,"handler","flow.extract","1",Map.of(),HASH,null,FileParseUnitKind.ROOT,null);
    }
    private static FileParseFlowExecutionWindow unitWindow() {
        return new FileParseFlowExecutionWindow(7,900L,400L,1,DEADLINE,7L,1,"async-job:900");
    }
    private static FlowExecutionAuthority coordinator(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot run,int tick) {
        return new FlowExecutionAuthority(7,run.generation(),900L,1,DEADLINE,900L,tick,7L,1,run.inputDigest(),run.planDigest(),DEADLINE);
    }
    private static void insert(Long id,FileParseUnitPlan plan,boolean succeeded) {
        var frozen=JSON.valueToTree(Map.of("scope",UNIT_SCOPE,"plan",plan));
        jdbc.update("""
                insert into file_parse_execution_unit(id,tenant_id,source_app_id,request_id,unit_code,group_id,profile_version_id,business_handler_code,
                    processor_code,processor_version,input_digest,plan_digest,plan_snapshot,source_artifact_ids,state,generation,attempt,lease_until,
                    result_payload,result_digest,created_artifact_ids,retryable,requested_by_type,requested_by_id,executed_by_type,execution_ref,
                    created_at,updated_at,parent_unit_code,parent_attempt,attempt_kind,repair_source)
                values (?,7,10,100,?,77,?,'handler','flow.extract','1',?,?,?::jsonb,'[99]',?,7,1,?,?::jsonb,?,'[]',false,'SYS_USER',8,'SYSTEM','async-job:900',?,?,?,? ,?,?::jsonb)
                """,id,plan.unitCode(),plan.profileVersionId(),HASH,CanonicalJson.sha256Hex(frozen),frozen.toString(),succeeded?"SUCCEEDED":"RUNNING",succeeded?null:at(DEADLINE),
                succeeded?"{}":null,succeeded?CanonicalJson.sha256Hex(JSON.readTree("{}")):null,at(NOW),at(NOW),plan.parentUnitCode(),plan.parentUnitCode()==null?null:1,
                plan.kind().name(),plan.repairSource()==null?null:JSON.writeValueAsString(plan.repairSource()));
    }
}
