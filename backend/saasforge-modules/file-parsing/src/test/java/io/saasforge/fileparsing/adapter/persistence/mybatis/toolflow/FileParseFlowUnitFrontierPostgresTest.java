package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseExecutionUnitMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParseStageReceiptMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.FileParsingEntityConverter;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseExecutionUnitRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.MybatisFileParseStageReceiptRepository;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseFlowReceiptFence;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual native frontier, completed Flow anchor and same-receipt recovery; no supplier or business output acceptance. */
class FileParseFlowUnitFrontierPostgresTest extends FileParseFlowPostgresSupport {
    private FileParseExecutionUnitRepository units;
    @BeforeEach void repositories() {
        jdbc.execute("truncate file_parse_group_item,file_parse_group,file_parse_artifact");
        jdbc.execute("update file_parse_stage_receipt set input_artifact_refs='{}'::jsonb,output_artifact_refs='{}'::jsonb");
        if(!sql.getConfiguration().hasMapper(FileParseStageReceiptMapper.class))sql.getConfiguration().addMapper(FileParseStageReceiptMapper.class);
        var proxy=new ProxyFactory(new MybatisFileParseExecutionUnitRepository(sql.getMapper(FileParseExecutionUnitMapper.class),JSON,IDS::incrementAndGet,CLOCK));
        proxy.addAdvice(new TransactionInterceptor(tx.getTransactionManager(),new AnnotationTransactionAttributeSource()));units=(FileParseExecutionUnitRepository)proxy.getProxy();
    }
    @Test void completedActualRootAnchorsTheSameReceiptWhileTheNextNativeRootRemainsUnclaimedInBothApps() {
        for(long[] facts:List.of(new long[]{10,100,500,900},new long[]{20,200,600,910})) {
            long app=facts[0],request=facts[1],profile=facts[2],job=facts[3],receipt=request+300;
            var scope=new FileParseExecutionScope(7L,app,request);var flowScope=new FileParseFlowScope(7L,app);
            long group=2000+request,artifact=1000+request;
            jdbc.update("insert into file_parse_group(group_id,tenant_id,source_app_id,request_id,group_code,group_type,group_order,state,safe_summary,version_no,created_by_type,created_by_id,created_at,updated_by_type,updated_by_id,updated_at) values (?,7,?,?,'actual-group','DOCUMENT',0,'CONFIRMED','{}',0,'SYS_USER',8,?,'SYS_USER',8,?)",group,app,request,at(NOW),at(NOW));
            jdbc.update("insert into file_parse_artifact(artifact_id,tenant_id,source_app_id,request_id,artifact_role,file_code,content_type,size_bytes,checksum_sha256,page_index,groupable,restricted,safe_summary,produced_by_type,produced_by_ref,created_at) values (?,7,?,?,'NATIVE_TEXT',?,'text/plain',1,?,0,true,false,'{}','SYSTEM','actual-preprocess',?)",artifact,app,request,"source-"+request,HASH,at(NOW));
            jdbc.update("insert into file_parse_group_item(group_item_id,tenant_id,source_app_id,request_id,group_id,artifact_id,item_order,role_in_group,bound_by_type,bound_by_id,bound_at) values (?,7,?,?,?,?,0,'PAGE','SYS_USER',8,?)",3000+request,app,request,group,artifact,at(NOW));
            var plans=List.of(root("root-1",profile,group,artifact),root("root-2",profile,group,artifact));units.freezeBatch(scope,plans,7,NOW);
            var first=units.claim(scope,"root-1",7,NOW,DEADLINE).orElseThrow();
            var owner=new FileParseFlowOwner.UnitOwner(flowScope,request,first.unitId(),first.unitId(),FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,null,FileParseStageCode.EXTRACT);
            var input=new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,profile,null,null),input().input());
            var run=runs.freeze(owner,plan(),input,new FileParseFlowExecutionWindow(7,job,receipt,1,DEADLINE,7L,1,"actual-parent"));var ref=new FileParseFlowRunRef(flowScope,run.id());
            var authority=new FlowExecutionAuthority(7,1,job,1,DEADLINE,job,1,7L,1,run.inputDigest(),run.planDigest(),DEADLINE);
            var runtime=new MybatisFileParseFlowRuntimeRepository(store,(saved,node)->{throw new AssertionError("frontier must not create a Tool Job");},(saved,node,value)->List.of(),(saved,node,result)->{throw new AssertionError("no quality gate");});
            var loaded=runtime.load(ref,authority);var output=JSON.createObjectNode();
            assertThat(runtime.commit(ref,authority,loaded.facts().versionNo(),new FlowDelta(List.of(),List.of(),List.of(),List.of(),List.of(),FlowDelta.Status.COMPLETE,
                    new FileParseFlowRuntimeRecords.Payload(output,262144),null,false,null,null))).isTrue();
            assertThat(units.complete(first,output,CanonicalJson.sha256Hex(output),List.of(),NOW)).isTrue();
            var receipts=new MybatisFileParseStageReceiptRepository(sql.getMapper(FileParseStageReceiptMapper.class),new FileParsingEntityConverter(JSON));
            var original=receipts.findById(7L,app,receipt).orElseThrow();
            boolean recorded=Boolean.TRUE.equals(tx.execute(status->receipts.deferFlowNodes(new FileParseFlowReceiptFence(original,1),List.of(ref),NOW.plusSeconds(1),"UNIT_FLOW_FRONTIER",NOW)));
            assertThat(recorded).isTrue();
            var recovered=new MybatisFileParseStageReceiptRepository(sql.getMapper(FileParseStageReceiptMapper.class),new FileParsingEntityConverter(JSON)).findOpenFlow(7L,app,request,job,FileParseStageCode.EXTRACT).orElseThrow();
            assertThat(recovered.receipt().receiptId()).isEqualTo(receipt);assertThat(recovered.receipt().status()).isEqualTo(FileParseStageReceiptStatus.WAITING_NODES);
            assertThat(recovered.receipt().requestGeneration()).isEqualTo(7);assertThat(recovered.flows()).containsExactly(ref);
            jdbc.update("update async_job set attempts=2 where job_id=?",job);
            assertThat(receipts.deferFlowNodes(new FileParseFlowReceiptFence(recovered.receipt(),1),List.of(ref),NOW.plusSeconds(2),"UNIT_FLOW_FRONTIER",NOW)).isFalse();
            assertThat(receipts.deferFlowNodes(new FileParseFlowReceiptFence(recovered.receipt(),2),List.of(ref),NOW.plusSeconds(2),"UNIT_FLOW_FRONTIER",NOW)).isTrue();
            assertThat(runs.find(ref).orElseThrow().generation()).isEqualTo(1);
            var completed=units.findByUnitCode(scope,"root-1").orElseThrow();assertThat(completed.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED);assertThat(completed.leaseUntil()).isNull();
            var unstarted=units.findByUnitCode(scope,"root-2").orElseThrow();assertThat(unstarted.state()).isEqualTo(FileParseUnitSnapshot.State.PENDING);assertThat(unstarted.attempt()).isZero();
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run where tenant_id=7 and source_app_id=? and production_request_id=?",Integer.class,app,request)).isEqualTo(1);
            long otherApp=app==10?20:10;long otherReceipt=app==10?500:400;var foreign=receipts.findById(7L,otherApp,otherReceipt).orElseThrow();
            assertThatThrownBy(()->receipts.deferFlowNodes(new FileParseFlowReceiptFence(foreign,1),List.of(ref),NOW.plusSeconds(1),"UNIT_FLOW_FRONTIER",NOW)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    private static FileParseUnitPlan root(String code,long profile,long group,long artifact) {return new FileParseUnitPlan(code,group,List.of(artifact),profile,"handler","flow.extract","1",Map.of(),HASH,null,FileParseUnitKind.ROOT,null);}
}
