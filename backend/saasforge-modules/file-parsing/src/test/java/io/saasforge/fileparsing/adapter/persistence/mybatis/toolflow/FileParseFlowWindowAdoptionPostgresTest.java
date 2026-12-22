package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowWindowAdoptionPostgresTest extends FileParseFlowPostgresSupport {
    @Test void aNewAuthorizedWindowPreservesTheFirstSnapshotsAndTheOldAttemptDeadline() {
        var run=freeze();var node=ready(run);var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        var created=jdbc.queryForObject("select created_at from file_parse_request where id=100",java.sql.Timestamp.class);
        var window=authorizeWindow();
        var adopted=runs.adoptWindow(new FileParseFlowRunRef(SCOPE,run.id()),plan(),window);
        assertThat(adopted.generation()).isEqualTo(2);
        assertThat(adopted.executionWindowNo()).isEqualTo(2);
        assertThat(adopted.deadline()).isEqualTo(window.deadline());
        assertThat(adopted.planSnapshot()).isEqualTo(run.planSnapshot());
        assertThat(adopted.inputPayload()).isEqualTo(run.inputPayload());
        assertThat(adopted.createdAt()).isEqualTo(run.createdAt());
        assertThat(jdbc.queryForObject("select created_at from file_parse_request where id=100",java.sql.Timestamp.class)).isEqualTo(created);
        assertThat(attempts.find(node.run(),lease.attemptId()).orElseThrow().deadline()).isEqualTo(DEADLINE);
        assertThat(attempts.accept(lease,FileParseToolResult.success(object(1))).accepted()).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision where decision_type='EXECUTION_WINDOW'",Integer.class)).isEqualTo(1);
        assertThat(runs.adoptWindow(node.run(),plan(),window).generation()).isEqualTo(2);
    }

    @Test void anUnresolvedNativeEffectSurvivesWindowAdoption() {
        var run=freeze();var node=ready(run);var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        jdbc.update("update file_parse_flow_attempt set native_ref_kind='OCR_RECOGNITION',native_ref_id=808,native_use='DISPATCH',native_slot='recognition:1',target_binding_digest=? where id=?",HASH,lease.attemptId());
        var failure=new FileParseToolResult(null,List.of(),List.of(),new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN,"NATIVE_UNCONFIRMED",Set.of(),List.of()));
        assertThat(attempts.accept(lease,failure).accepted()).isTrue();
        var adopted=runs.adoptWindow(node.run(),plan(),authorizeWindow());
        assertThat(adopted.state().name()).isEqualTo("BLOCKED_UNKNOWN");
        assertThat(nodes.find(node).orElseThrow().state().name()).isEqualTo("BLOCKED_UNKNOWN");
        assertThat(attempts.find(node.run(),lease.attemptId()).orElseThrow().outcome().name()).isEqualTo("UNKNOWN");
        assertThat(jdbc.queryForObject("select native_ref_id from file_parse_flow_attempt where id=?",Long.class,lease.attemptId())).isEqualTo(808L);
    }

    @Test void anUnchangedOwnerGenerationCannotExtendTheCurrentWindow() {
        var run=freeze();ready(run);
        jdbc.update("update async_job set timeout_at=? where job_id=900",at(DEADLINE.plusSeconds(600)));
        var invented=new FileParseFlowExecutionWindow(7,900L,400L,2,DEADLINE.plusSeconds(600),null,null,"async-job:900/attempt:2");
        assertThatThrownBy(() -> runs.adoptWindow(new FileParseFlowRunRef(SCOPE,run.id()),plan(),invented)).isInstanceOf(IllegalStateException.class);
        assertThat(runs.find(new FileParseFlowRunRef(SCOPE,run.id())).orElseThrow().deadline()).isEqualTo(DEADLINE);
    }

    @Test void aCoordinatorSchedulesAReopenedNodeInsideTheNewWindow() {
        var run=freeze();var ref=new FileParseFlowRunRef(SCOPE,run.id());
        var root=nodes.activate(ref,"body",io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity.key(plan().digest(),"body",java.util.Map.of()),
                null,null,null,plan().definition().body().kind(),901L,"async-job:900");
        var node=new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(ref,root.id());nodes.claim(node,authority(),CLOCK).orElseThrow();
        var window=authorizeWindow();var adopted=runs.adoptWindow(node.run(),plan(),window);
        var runtime=new MybatisFileParseFlowRuntimeRepository(store,(saved,target) -> {
            job(999,7,10,"PENDING",0);jdbc.update("update async_job set timeout_at=? where job_id=999",at(saved.deadline()));return 999L;
        },(saved,target,input) -> {throw new AssertionError("no manifest expected");},(saved,attempt,result) -> null);
        var authority=new io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority(8,adopted.generation(),900L,2,window.deadline(),900L,2,
                null,null,adopted.inputDigest(),adopted.planDigest(),window.deadline());
        var loaded=runtime.load(node.run(),authority);
        var delta=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer().advance(adopted,plan(),loaded.facts());
        assertThat(runtime.commit(node.run(),authority,loaded.facts().versionNo(),delta)).isTrue();
        assertThat(nodes.find(node).orElseThrow().currentJobId()).isEqualTo(999L);
    }

    @Test void anAuthorizedRetryCanReuseACompletedAuxiliaryFlowBeforeTheStageMandatoryActions() {
        var run=freeze();var node=ready(run);var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        var result=FileParseToolResult.success(object(1));assertThat(attempts.accept(lease,result).accepted()).isTrue();
        jdbc.update("update file_parse_flow_run set state='SUCCEEDED',result_digest=? where id=?",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(result.value()),run.id());
        var adopted=runs.adoptWindow(node.run(),plan(),authorizeWindow());
        assertThat(adopted.generation()).isEqualTo(2);
        assertThat(nodes.find(node).orElseThrow().acceptedAttemptId()).isEqualTo(lease.attemptId());
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt",Integer.class)).isEqualTo(1);
    }

    @Test void anotherAppsFlowCannotBeReadOrAdoptedThroughThisWindow() {
        var run=freeze();ready(run);
        var otherScope=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,20L);
        var otherOwner=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner(otherScope,200L,
                io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT);
        var otherInput=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DefinitionReference(
                        io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,600L,null,null),input().input());
        var other=runs.freeze(otherOwner,plan(),otherInput,new FileParseFlowExecutionWindow(7,910L,500L,1,DEADLINE,null,null,"async-job:910"));
        var window=authorizeWindow();
        assertThatThrownBy(() -> runs.adoptWindow(new FileParseFlowRunRef(otherScope,run.id()),plan(),window)).isInstanceOf(IllegalArgumentException.class);
        runs.adoptWindow(new FileParseFlowRunRef(SCOPE,run.id()),plan(),window);
        assertThat(runs.find(new FileParseFlowRunRef(otherScope,other.id())).orElseThrow().generation()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select version_no from file_parse_request where id=200 and source_app_id=20",Long.class)).isEqualTo(7);
    }

    private FileParseFlowExecutionWindow authorizeWindow() {
        jdbc.update("update file_parse_request set version_no=8 where id=100");
        jdbc.update("update async_job set timeout_at=?,attempts=2 where job_id=900",at(DEADLINE.plusSeconds(600)));
        jdbc.update("""
                insert into file_parse_stage_receipt select (jsonb_populate_record(null::file_parse_stage_receipt,
                    to_jsonb(s)||jsonb_build_object('id',401,'request_generation',8,'stage_attempt',2,'job_attempt',2,'stage_idempotency_key',?))).*
                from file_parse_stage_receipt s where id=400
                ""","b".repeat(64));
        return new FileParseFlowExecutionWindow(8,900L,401L,2,DEADLINE.plusSeconds(600),null,null,"async-job:900/attempt:2");
    }
}
