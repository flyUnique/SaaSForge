package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseQualityExecutionFence;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowPureReplayBudgetPostgresTest extends FileParseFlowPostgresSupport {
    @Test void ordinaryBusinessMatchNeedsNoFlowRunAndChargesOnlyItsExactCurrentPhysicalInvocation() {
        // This fixture starts at BUSINESS_MATCH; no preceding receipt or execution history is rewritten.
        jdbc.update("update file_parse_request set current_stage_code='BUSINESS_MATCH'");
        jdbc.update("update file_parse_stage_receipt set stage_code='BUSINESS_MATCH',processor_code='business-handler.match',processor_version='2'");
        var budget = new MybatisProductionFlowPureReplayBudget(store);
        var owner = new FileParseFlowOwner.StageOwner(SCOPE,100L,FileParseStageCode.BUSINESS_MATCH);
        var fence = new FileParseQualityExecutionFence(900L,1,7,DEADLINE);
        budget.reserve(owner,400L,fence,new FileParseFlowRuntimeRecords.Budget(0,70,2));
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run",Integer.class)).isZero();
        assertThat(count(10,100)).isEqualTo(2);
        var other = new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,20L),200L,FileParseStageCode.BUSINESS_MATCH);
        budget.reserve(other,500L,new FileParseQualityExecutionFence(910L,1,7,DEADLINE),new FileParseFlowRuntimeRecords.Budget(0,20,9));
        assertThatThrownBy(() -> budget.reserve(owner,400L,fence,new FileParseFlowRuntimeRecords.Budget(1,0,0))).hasMessageContaining("DURABLE_NODES");
        assertThat(count(10,100)).isEqualTo(2); assertThat(count(20,200)).isEqualTo(9);
        assertThatThrownBy(() -> budget.reserve(new FileParseFlowOwner.StageOwner(other.scope(),100L,FileParseStageCode.BUSINESS_MATCH),400L,
                fence,new FileParseFlowRuntimeRecords.Budget(0,0,1))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("owner scope");
        jdbc.update("update async_job set attempts=2 where job_id=900");
        assertThatThrownBy(() -> budget.reserve(owner,400L,fence,new FileParseFlowRuntimeRecords.Budget(0,0,1))).hasMessageContaining("FENCE");
        var resumed = new FileParseQualityExecutionFence(900L,2,7,DEADLINE);
        budget.reserve(owner,400L,resumed,new FileParseFlowRuntimeRecords.Budget(0,0,1));
        assertThat(count(10,100)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select job_attempt from file_parse_stage_receipt where id=400",Integer.class)).isEqualTo(1);
        jdbc.update("update file_parse_stage_receipt set status='SUCCEEDED' where id=400");
        assertThatThrownBy(() -> budget.reserve(owner,400L,resumed,new FileParseFlowRuntimeRecords.Budget(0,0,1))).hasMessageContaining("FENCE");
        assertThat(count(10,100)).isEqualTo(3); assertThat(count(20,200)).isEqualTo(9);
    }
    private long count(long app,long request) {
        return jdbc.queryForObject("select flow_expression_evaluation_count from file_parse_request where tenant_id=7 and source_app_id=? and id=?",Long.class,app,request);
    }
}
