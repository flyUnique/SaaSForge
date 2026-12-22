package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual scoped groups share a real Stage receipt, but cannot replace another group's immutable input. */
class FileParseFlowGroupStagePostgresTest extends FileParseFlowPostgresSupport {
    @Test void differentActualGroupsHaveIndependentDurableSlotsUnderTheSameNativeStageReceipt() {
        jdbc.execute("truncate file_parse_group_item,file_parse_group");
        for(long[] facts:List.of(new long[]{7,10,100,500,900},new long[]{7,20,200,600,910},new long[]{8,10,300,650,920})) {
            long tenant=facts[0],app=facts[1],request=facts[2],profile=facts[3],job=facts[4];
            var scope=new FileParseFlowScope(tenant,app);
            jdbc.update("update file_parse_request set current_stage_code='CLEAN' where id=?",request);
            jdbc.update("update file_parse_stage_receipt set stage_code='CLEAN',processor_code='flow.clean' where request_id=?",request);
            long firstGroup=2000+request,secondGroup=3000+request;
            for(long group:List.of(firstGroup,secondGroup)) {
                jdbc.update("insert into file_parse_group(group_id,tenant_id,source_app_id,request_id,group_code,group_type,group_order,state,safe_summary,version_no,created_by_type,created_by_id,created_at,updated_by_type,updated_by_id,updated_at) values (?,?,?,?,?,'DOCUMENT',?,'CONFIRMED','{}',0,'SYS_USER',8,?,'SYS_USER',8,?)",group,tenant,app,request,"group-"+group,group==firstGroup?0:1,at(NOW),at(NOW));
            }
            var base=plan();var plan=new FileParseFlowPlan(base.compilerVersion(),base.definition(),FileParseStageCode.CLEAN,base.inputSchema(),base.nodeSchemas(),base.expressions(),base.tools(),base.limits(),base.cost(),base.digest());
            var window=new FileParseFlowExecutionWindow(7,job,request+300,1,DEADLINE,null,null,"actual-parent");
            var input=new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,profile,null,null),input().input());
            var firstOwner=new FileParseFlowOwner.StageOwner(scope,request,FileParseStageCode.CLEAN,firstGroup);
            var secondOwner=new FileParseFlowOwner.StageOwner(scope,request,FileParseStageCode.CLEAN,secondGroup);
            var first=runs.freeze(firstOwner,plan,input,window);var second=runs.freeze(secondOwner,plan,input,window);
            assertThat(first.id()).isNotEqualTo(second.id());
            assertThat(runs.find(new FileParseFlowRunRef(scope,first.id())).orElseThrow().owner()).isEqualTo(firstOwner);
            assertThat(runs.findOwned(secondOwner).orElseThrow().id()).isEqualTo(second.id());
            assertThat(runs.freeze(firstOwner,plan,input,window).id()).isEqualTo(first.id());
            budgets.reserve(firstOwner,new FileParseFlowRuntimeRecords.Budget(1,100,0));
            budgets.reserve(secondOwner,new FileParseFlowRuntimeRecords.Budget(1,100,0));
            assertThat(jdbc.queryForObject("select flow_dynamic_node_count from file_parse_request where tenant_id=? and source_app_id=? and id=?",Integer.class,tenant,app,request)).isEqualTo(2);
            assertThatThrownBy(()->jdbc.update("update file_parse_flow_run set projection_group_id=?,flow_slot=? where id=?",9999L,"stage/CLEAN/group/9999",first.id()))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class).hasMessageContaining("flow first plan input and owner are immutable");
            assertThat(runs.find(new FileParseFlowRunRef(scope,first.id())).orElseThrow().owner()).isEqualTo(firstOwner);
            if(tenant==8)assertThatThrownBy(()->runs.freeze(new FileParseFlowOwner.StageOwner(scope,request,FileParseStageCode.CLEAN,2100L),plan,input,window)).isInstanceOf(IllegalArgumentException.class);

            assertThatThrownBy(()->runs.freeze(new FileParseFlowOwner.StageOwner(scope,request,FileParseStageCode.CLEAN,9999L),plan,input,window)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(()->runs.freeze(new FileParseFlowOwner.StageOwner(scope,request,FileParseStageCode.CLEAN,scope.sourceAppId()==10?2200L:2100L),plan,input,window)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
