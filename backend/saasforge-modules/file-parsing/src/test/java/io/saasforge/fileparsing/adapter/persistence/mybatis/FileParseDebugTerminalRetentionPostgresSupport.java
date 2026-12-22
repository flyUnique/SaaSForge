package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugRetentionService;
import io.saasforge.fileparsing.adapter.retention.FileParseDebugRunRetentionContributor;
import io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRetentionRepository;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.ArgumentMatchers.any;

/** Shared real PostgreSQL fixture; contains no executable test methods. */
abstract class FileParseDebugTerminalRetentionPostgresSupport extends FileParseDebugStagingPostgresSupport {
    FileParseDebugRetentionService cleanup() {
        return new FileParseDebugRetentionService(new PostgresFileParseDebugRetentionRepository(jdbc),debug,stagingRepository,staging,nativeFiles,jobs,holds,new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugInflightCallLookup(aiInvocations),clock);
    }

    io.saasforge.retention.core.RetentionRunSummary cleanRuns() {
        return sweepContributor(new FileParseDebugRunRetentionContributor(new PostgresFileParseDebugRetentionRepository(jdbc),cleanup()));
    }

    io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope terminal() {
        var execution=running(); var output=outputService();
        output.publish(output.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024),CaseState.PASS,() -> {});
        assertThat(debug.finish(execution.scope(),800L,0,NOW)).isTrue();
        jdbc.update("update async_job set status='SUCCEEDED',finished_at=? where job_id=801",java.sql.Timestamp.from(NOW));
        return execution.scope();
    }

    io.saasforge.retention.core.RetentionRunSummary cleanExpected() {
        return sweepContributor(new io.saasforge.fileparsing.adapter.retention.FileParseDebugExpectedRetentionContributor(new PostgresFileParseDebugRetentionRepository(jdbc),cleanup()));
    }

    void hold(String target,Long resource) {
        jdbc.update("insert into data_retention_hold(id,app_id,tenant_id,target_code,resource_id,reason,status,created_by,created_at,version_no) values(9001,10,7,?,?,'retention fixture','ACTIVE',9,?,0)",target,resource,java.sql.Timestamp.from(NOW));
    }

    io.saasforge.fileparsing.application.debug.FileParseDebugReuseService reuse() {
        return new io.saasforge.fileparsing.application.debug.FileParseDebugReuseService(debug,jobs,outputService(),caseSource,debugFiles,debugFiles,clock,new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugInflightCallLookup(aiInvocations));
    }

    void resume(io.saasforge.fileparsing.application.debug.FileParseDebugReuseService.Prepared prepared) {
        var old=debug.findRun(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L),800L).orElseThrow();
        var run=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run(900L,old.scope(),old.mode(),io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState.PENDING,"retention-child",
                old.frozenDigest(),old.frozenDefinition(),9L,901L,800L,1,0,1,0,0,0,0,0,clock.instant(),clock.instant().plusSeconds(600),null,null,null);
        jobs.insert(io.saasforge.asynctask.core.AsyncJob.create(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(7L,10L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN","900",
                java.util.Map.of("runId","900","frozenDigest",run.frozenDigest(),"mediaIdentityContractVersion",1),3,"retention-child-job",io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10)),901L,
                new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,9L),null,clock.instant()));
        debug.insertRun(run); reuse().admit(context(10,7),prepared,900L,java.util.List.of(902L));
    }
}
