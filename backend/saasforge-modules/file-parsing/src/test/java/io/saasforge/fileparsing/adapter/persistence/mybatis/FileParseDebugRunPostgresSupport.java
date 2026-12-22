package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugRunService;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import java.util.List;
import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Shared real PostgreSQL fixture; contains no executable test methods. */
abstract class FileParseDebugRunPostgresSupport extends FileParseDebugComparePostgresSupport {
    FileParseDebugRunService service() {
        return service(clock);
    }
    FileParseDebugRunService service(java.time.Clock jobClock) {
        return new FileParseDebugRunService(debug, cases, runPlans, caseSource,
                new io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService(debug,jobs,cases,caseSource,debugFiles,clock),
                new io.saasforge.fileparsing.application.debug.FileParseDebugReuseService(debug,jobs,outputService(),caseSource,debugFiles,debugFiles,clock,new io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugInflightCallLookup(aiInvocations)),
                outputService(), new AsyncJobService(jobs, ids::incrementAndGet, jobClock, AsyncJobTrigger.scheduled()),
                new AsyncJobControlService(jobs,clock,AsyncJobTrigger.scheduled()), tx, JSON, clock, ids::incrementAndGet);
    }

    FileParseDebugRunCommands.Submit command(Fixture fixture, String key) {
        var revision=debug.pageRunCases(fixture.execution().scope(),800L,0,100).getFirst().revisionId();
        return new FileParseDebugRunCommands.Submit(key,FileParseDebugRecords.Mode.PARSE_COMPARE,List.of(
                new FileParseDebugRunCommands.CaseSelection(revision,fixture.plans().stream().map(plan -> new FileParseDebugPlanFactory.TargetChoice(
                        plan.side(),plan.target().kind(),plan.target().versionId(),plan.target().rowVersion(),plan.target().originalContentHash(),List.of())).toList())));
    }

    io.saasforge.fileparsing.adapter.asynctask.FileParseDebugAsyncJobHandler handler(Fixture fixture) {
        return new io.saasforge.fileparsing.adapter.asynctask.FileParseDebugAsyncJobHandler(
                new io.saasforge.fileparsing.application.debug.FileParseDebugRunExecutor(debug,jobs,runOwners,runReplay,fixture.compare(),outputService(),
                        new io.saasforge.fileparsing.application.debug.FileParseDebugEvaluation(new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator(),JSON),tx,JSON,clock));
    }

    AsyncJobWorker worker(Fixture fixture) {
        var handler=handler(fixture);
        return new AsyncJobWorker(jobs,List.of(handler),clock,Duration.ofSeconds(1),new io.saasforge.asynctask.core.AsyncHookDispatcher(List.of(handler)));
    }
}
