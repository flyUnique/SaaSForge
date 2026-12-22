package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowBudgetPostgresTest extends FileParseFlowPostgresSupport {
    @Test void aggregateCountsBelongToTheRealRequestAndDoNotDependOnRetainingEveryRunRow() {
        var run = freeze();
        assertThat(jdbc.queryForObject("select flow_persisted_bytes from file_parse_request where tenant_id=7 and source_app_id=10 and id=100",Long.class))
                .isEqualTo(run.budget().persistedBytes());
        budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(0,0,100000));
        assertThat(jdbc.queryForObject("select flow_expression_evaluation_count from file_parse_request where tenant_id=7 and source_app_id=10 and id=100",Long.class)).isEqualTo(100000);
        assertThat(jdbc.queryForObject("select flow_expression_evaluation_count from file_parse_request where tenant_id=7 and source_app_id=20 and id=200",Long.class)).isZero();
        assertThatThrownBy(() -> jdbc.update("update file_parse_request set flow_expression_evaluation_count=0 where id=100"))
                .hasMessageContaining("cannot be reset");
        // Exercise the existing run-scoped detail-deletion protocol, without relaxing its immutable facts.
        tx.executeWithoutResult(status -> {
            jdbc.queryForObject("select set_config('saasforge.file_parse_flow_retention_run',?,true)",String.class,run.id().toString());
            jdbc.update("delete from file_parse_flow_run where tenant_id=7 and source_app_id=10 and id=?",run.id());
        });
        freeze();
        assertThatThrownBy(() -> budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(0,0,1))).isInstanceOf(IllegalStateException.class);
    }
    @Test void oneHundredThousandEvaluationsAreSharedAndCrashReservationsNeverReset() {
        freeze();budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(0,0,99999));
        budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(0,0,1));
        assertThatThrownBy(() -> budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(0,0,1))).isInstanceOf(IllegalStateException.class);
        freeze();
        assertThat(jdbc.queryForObject("select expression_evaluation_count from file_parse_flow_run",Integer.class)).isEqualTo(100000);
        assertThatThrownBy(() -> budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(50000,67108864,1))).isInstanceOf(IllegalStateException.class);
    }
    @Test void concurrentReservationsCannotExceedOwnerBudget() throws Exception {
        freeze();budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(0,0,99999));
        try(var workers=Executors.newFixedThreadPool(2)) {
            Callable<Boolean> reserve=() -> {try {budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(0,0,1));return true;}catch(IllegalStateException exceeded){return false;}};
            var result=workers.invokeAll(List.of(reserve,reserve));
            assertThat(List.of(result.get(0).get(),result.get(1).get())).containsExactlyInAnyOrder(true,false);
        }
        assertThat(jdbc.queryForObject("select expression_evaluation_count from file_parse_flow_run",Integer.class)).isEqualTo(100000);
    }
    @Test void zeroReservationForAlreadyAcceptedReuseDoesNotCreateNewCharge() {
        var initial=freeze().budget().persistedBytes();budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(1,16,1));
        budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(0,0,0));
        assertThat(jdbc.queryForObject("select expression_evaluation_count from file_parse_flow_run",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select persisted_bytes from file_parse_flow_run",Long.class)).isEqualTo(initial+16L);
    }
    @Test void debugSideRootAndRoundBudgetsShareTheRealRunAndAppsStaySeparate() {
        var frozen=JSON.readTree(jdbc.queryForObject("select frozen_definition::text from file_parse_debug_run where id=700",String.class));
        var input=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot(
                new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:700",
                        io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(frozen)),input().input());
        var window=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow(3,970L,null,1,DEADLINE,3L,1,"async-job:970");
        for(var side:io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Side.values()) {
            var owner=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner(SCOPE,700L,710L,side,"root",
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,HASH,null);
            runs.freeze(owner,plan(),input,window);
            if(side==io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Side.BASELINE) budgets.reserve(owner,new FileParseFlowRuntimeRecords.Budget(0,0,100000));
            else assertThatThrownBy(() -> budgets.reserve(owner,new FileParseFlowRuntimeRecords.Budget(0,0,1))).isInstanceOf(IllegalStateException.class);
        }
        // The production request has its own owner budget in the same App and tenant.
        freeze();budgets.reserve(owner(),new FileParseFlowRuntimeRecords.Budget(0,0,100000));
        var otherOwner=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,20L),200L,io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT);
        var otherInput=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot(
                new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,600L,null,null),input().input());
        runs.freeze(otherOwner,plan(),otherInput,new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow(7,910L,500L,1,DEADLINE,null,null,"async-job:910"));
        budgets.reserve(otherOwner,new FileParseFlowRuntimeRecords.Budget(0,0,100000));
        assertThat(jdbc.queryForObject("select sum(expression_evaluation_count) from file_parse_flow_run",Long.class)).isEqualTo(300000L);
    }

    @Test void enclosingTransactionCannotReuseCachedCountsAcrossDifferentFlowRuns() {
        var frozen=JSON.readTree(jdbc.queryForObject("select frozen_definition::text from file_parse_debug_run where id=700",String.class));
        var input=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot(
                new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:700",
                        io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(frozen)),input().input());
        var window=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow(3,970L,null,1,DEADLINE,3L,1,"async-job:970");
        var owners=new java.util.ArrayList<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner>();
        for(var side:io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Side.values()) {
            var owner=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner(SCOPE,700L,710L,side,"root",
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,HASH,null);
            owners.add(owner);runs.freeze(owner,plan(),input,window);
        }
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            budgets.reserve(owners.get(0),new FileParseFlowRuntimeRecords.Budget(0,0,100000));
            budgets.reserve(owners.get(1),new FileParseFlowRuntimeRecords.Budget(0,0,1));
        })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select sum(expression_evaluation_count) from file_parse_flow_run",Long.class)).isZero();
    }

}
