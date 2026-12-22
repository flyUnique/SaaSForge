package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecution;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugOutputService;
import io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.security.PrincipalType;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Shared real PostgreSQL fixture; contains no executable test methods. */
abstract class FileParseDebugOutputPostgresSupport extends FileParseDebugCaseLifecyclePostgresSupport {
    FileParseDebugOutputService outputService() {
        var auth=new FileParseDebugAuthorization((scope,requester) -> {
            var actor=context(scope.sourceAppId(),scope.tenantId());
            return new io.saasforge.security.SecurityContext(actor.tenantContext(),actor.appContext(),actor.actor(),
                    actor.roleCodes(),actor.permissionCodes(),actor.dataScopes(),actor.traceId());
        },requests,
                () -> new FileParseBusinessHandlerRegistry(List.of(handler,otherHandler)),() -> targets);
        var clock=Clock.fixed(NOW,ZoneOffset.UTC);
        return new FileParseDebugOutputService(debug,new FileParseDebugExecutionOwner(debug,jobs,clock,() -> auth),
                cases,caseSource,auth,debugFiles,debugFiles,tx,clock);
    }

    FileParseDebugExecution running() { return running(false); }

    FileParseDebugExecution running(boolean twoSides) { return running(twoSides,1); }

    FileParseDebugExecution running(boolean twoSides,int caseCount) { return running(twoSides,caseCount,FileParseDebugRecords.Mode.RULE_REPLAY); }

    FileParseDebugExecution running(boolean twoSides,int caseCount,FileParseDebugRecords.Mode mode) {
        var actor=context(10,7);
        var c=cases.create(actor,new FileParseDebugCaseCommands.Create("outputs","Output fixture",List.of()));
        var revision=cases.append(actor,c.caseId(),new FileParseDebugCaseCommands.Append(0,selection(),mode,
                JSON.readTree("{}"),FileParseGoldenAssertions.exact()));
        var revisions=new java.util.ArrayList<FileParseDebugRecords.Revision>(); revisions.add(revision);
        for (int order=1;order<caseCount;order++) {
            var extra=cases.create(actor,new FileParseDebugCaseCommands.Create("outputs-"+order,"Output fixture",List.of()));
            revisions.add(cases.append(actor,extra.caseId(),new FileParseDebugCaseCommands.Append(0,selection(),mode,
                    JSON.readTree("{}"),FileParseGoldenAssertions.exact())));
        }
        var plan=new FileParseDebugPlan(FileParseDebugPlan.Side.CANDIDATE,100L,revision.sourceDigest(),List.of(103L),target,JSON.createObjectNode(),List.of());
        var plans=new java.util.ArrayList<FileParseDebugPlan>(); plans.add(plan);
        if (twoSides) {
            var old=target.definition();
            var definition=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition(10L,"other","Other",1,"other-handler",
                    old.inputPolicy(),old.stages(),old.outputSchema(),old.qualityPolicy(),old.reviewPolicy(),old.retentionPolicy());
            var version=new io.saasforge.fileparsing.core.profile.FileParseProfileVersion(32L,30L,10L,"other",1,"other-handler",
                    io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.PUBLISHED,definition.inputPolicy(),definition.stages(),
                    definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
            tx.executeWithoutResult(s -> profiles.savePublishedSnapshot(new io.saasforge.fileparsing.core.profile.FileParseProfile(null,10L,"other","Other","other-handler",null,
                    io.saasforge.fileparsing.core.profile.FileParseProfile.Status.ACTIVE),version,
                    io.saasforge.fileparsing.port.FileParseProfilePublication.system(10L,"test-output-two-sides"),NOW));
            plans.add(new FileParseDebugPlan(FileParseDebugPlan.Side.BASELINE,100L,revision.sourceDigest(),List.of(103L),targets.published(actor,32L),JSON.createObjectNode(),List.of()));
        }
        var frozen=JSON.valueToTree(Map.of("cases",java.util.stream.IntStream.range(0,caseCount).mapToObj(order -> new FileParseDebugPlan.Case(order,revisions.get(order).revisionId(),plans)).toList()));
        var run=new FileParseDebugRecords.Run(800L,revision.scope(),mode,FileParseDebugRecords.RunState.PENDING,
                "output-run",CanonicalJson.sha256Hex(frozen),frozen,9L,801L,null,0,0,caseCount,0,0,0,0,0,NOW,NOW.plusSeconds(600),null,null,null);
        var job=AsyncJob.create(new SubmitAsyncJobCommand(7L,10L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN","800",
                Map.of("runId","800","frozenDigest",run.frozenDigest(),"mediaIdentityContractVersion",1),3,"output-job",
                AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10)),801L,new AsyncJobRequester(PrincipalType.SYS_USER,9L),null,NOW);
        tx.executeWithoutResult(s -> {
            jobs.insert(job); debug.insertRun(run);
            for (int order=0;order<caseCount;order++) debug.insertRunCase(new FileParseDebugRecords.RunCase(802L+order,run.scope(),800L,order,revisions.get(order).revisionId(),CaseState.PENDING,0,null,null,null,null,null,null,null,0,null,null));
            new FileParseDebugReferenceService(debug,jobs,cases,caseSource,debugFiles,Clock.fixed(NOW,ZoneOffset.UTC)).acquireAdmission(actor,800L);
        });
        assertThat(jobs.claimById(801L,NOW)).isPresent();
        var lease=debug.claimCase(run.scope(),800L,802L,0,NOW,NOW.plusSeconds(60)).orElseThrow();
        return new FileParseDebugExecution(run.scope(),800L,802L,801L,0,lease.attempt(),lease.runCase().leaseToken(), 1);
    }
}
