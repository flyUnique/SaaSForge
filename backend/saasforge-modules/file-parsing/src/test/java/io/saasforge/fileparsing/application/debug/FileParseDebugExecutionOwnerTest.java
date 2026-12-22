package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDebugExecutionOwnerTest {
    static final Instant NOW = Instant.parse("2026-10-27T15:00:00Z");
    static final Scope SCOPE = new Scope(7L, 10L);
    static final io.saasforge.fileparsing.core.debug.FileParseDebugPlan PLAN = new io.saasforge.fileparsing.core.debug.FileParseDebugPlan(
            io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE,400L,"a".repeat(64),List.of(401L),FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE),
            new JsonMapper().createObjectNode(),List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Route("ocr","provider","profile")));
    static final tools.jackson.databind.JsonNode DEFINITION = new JsonMapper().valueToTree(Map.of("cases",List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Case(0,300L,List.of(PLAN)))));
    static final String DIGEST = io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(DEFINITION);
    final FileParseDebugRepository repository = mock(FileParseDebugRepository.class);
    final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
    final FileParseDebugExecutionOwner owners = new FileParseDebugExecutionOwner(repository, jobs, Clock.fixed(NOW, ZoneOffset.UTC), () -> mock(FileParseDebugAuthorization.class));
    final FileParseDebugExecution execution = new FileParseDebugExecution(SCOPE, 100L, 101L, 200L, 0, 1, "case-token", 1);

    @Test void acceptedDebugOwnerUsesRealJobCaseLeaseAndFixedRunDeadline() {
        setup(RunState.RUNNING, NOW.plusSeconds(25), "case-token", true);
        assertThat(owners.requireActive(execution).deadline()).isEqualTo(NOW.plusSeconds(25));
        var resource = execution.resourceContext("candidate:ocr:page:1");
        assertThat(resource.requestId()).isNull();
        assertThat(resource.ownerType().name()).isEqualTo("DEBUG_RUN");
        assertThat(resource.ownerId()).isEqualTo(100L);
        assertThat(resource.callIdentity()).isEqualTo("case:101:candidate:ocr:page:1");
        assertThatThrownBy(() -> owners.requireActive(new FileParseDebugExecution(new Scope(7L,20L),100L,101L,200L,0,1,"case-token", 1)))
                .hasMessageContaining("DEBUG_OWNER");
    }
    @Test void parentTicksRetainTheCapturedPhysicalAttemptAndAllowAWaitingCase() {
        var captured=setup(RunState.WAITING_NODES,NOW.plusSeconds(25),"case-token",true);
        assertThat(owners.requireParent(captured).state()).isEqualTo(RunState.WAITING_NODES);
        var next=setup(RunState.WAITING_NODES,NOW.plusSeconds(25),"case-token",true);
        next.markRunning(NOW.plusSeconds(1));
        assertThatThrownBy(() -> owners.requireParent(captured)).hasMessage("DEBUG_NATIVE_JOB_FENCE_CHANGED");
        assertThat(owners.requireParent(next).asyncJobId()).isEqualTo(next.jobId());
        assertThatThrownBy(() -> owners.requireActive(execution)).hasMessageContaining("DEBUG_OWNER");
    }
    @Test void cancelledExpiredStaleLeaseAndMissingAcceptanceCannotDispatch() {
        setup(RunState.CANCELLED, NOW.plusSeconds(25), "case-token", true);
        assertThatThrownBy(() -> owners.requireActive(execution)).hasMessageContaining("DEBUG_OWNER");
        setup(RunState.RUNNING, NOW, "case-token", true);
        assertThatThrownBy(() -> owners.requireActive(execution)).hasMessageContaining("DEBUG_OWNER");
        setup(RunState.RUNNING, NOW.plusSeconds(25), "replaced-token", true);
        assertThatThrownBy(() -> owners.requireActive(execution)).hasMessageContaining("DEBUG_OWNER");
        setup(RunState.RUNNING, NOW.plusSeconds(25), "case-token", false);
        assertThatThrownBy(() -> owners.requireActive(execution)).hasMessageContaining("MEDIA_IDENTITY_RECONCILIATION_REQUIRED");
    }
    @Test void cancelledJobAndMismatchedRequesterCannotDispatch() {
        var job = setup(RunState.RUNNING, NOW.plusSeconds(25), "case-token", true);
        job.requestCancellation(NOW);
        assertThatThrownBy(() -> owners.requireActive(execution)).hasMessageContaining("DEBUG_OWNER");
    }
    @Test void resourceBridgeUsesDebugDeadlineAndNeverLoadsSourceAsExecutionOwner() {
        setup(RunState.RUNNING, NOW.plusSeconds(25), "case-token", true);
        var admission = mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        when(admission.tryAcquireOwner(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any())).thenCallRealMethod();
        when(admission.tryAcquire(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    assertThat((Instant) invocation.getArgument(2)).isEqualTo(NOW.plusSeconds(25));
                    var context = (io.saasforge.fileparsing.application.scheduling.FileParseResourceContext) invocation.getArgument(0);
                    assertThat(context.requestId()).isNull();
                    return new io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit(1L,2L,context,"permit",NOW.plusSeconds(25),NOW.plusSeconds(30));
                });
        var requests = mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class);
        try (var calls = new io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls(admission, requests,
                new io.saasforge.fileparsing.config.FileParsingProperties(), Clock.fixed(NOW,ZoneOffset.UTC),List.of(),owners)) {
            assertThat(calls.executeDebug(execution,PLAN.selection(),"candidate:ocr","ocr","provider","profile",Duration.ofSeconds(60),() -> "result", ignored -> true)).isEqualTo("result");
        }
        org.mockito.Mockito.verifyNoInteractions(requests);
    }

    @Test void validReplayOwnerCannotDispatchAnyProvider() {
        setup(RunState.RUNNING, NOW.plusSeconds(25), "case-token", true);
        var original = repository.findRun(SCOPE,100L).orElseThrow();
        var replay = new Run(original.runId(),SCOPE,Mode.RULE_REPLAY,original.state(),original.idempotencyKey(),DIGEST,
                original.frozenDefinition(),original.requestedBy(),original.asyncJobId(),null,0,0,1,0,0,0,0,0,
                original.createdAt(),original.deadline(),null,null,null);
        when(repository.findRun(SCOPE,100L)).thenReturn(Optional.of(replay));
        assertThat(owners.requireActive(execution)).isEqualTo(replay);
        var admission = mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        var count = new java.util.concurrent.atomic.AtomicInteger();
        try (var calls = new io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls(admission,
                mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class),new io.saasforge.fileparsing.config.FileParsingProperties(),
                Clock.fixed(NOW,ZoneOffset.UTC),List.of(),owners)) {
            assertThatThrownBy(() -> calls.executeDebug(execution,PLAN.selection(),"ocr","ocr","provider","profile",Duration.ofSeconds(30),count::incrementAndGet,ignored -> true))
                    .hasMessage("RULE_REPLAY forbids provider calls");
        }
        assertThat(count).hasValue(0);
        org.mockito.Mockito.verifyNoInteractions(admission);
        var media = new io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance(
                mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class),jobs,owners);
        assertThatThrownBy(() -> media.requireAcceptedDebug(execution,PLAN.selection(),null)).hasMessage("RULE_REPLAY forbids provider calls");
    }

    @Test void acceptedDigestMustMatchActualImmutableRunDefinition() {
        setup(RunState.RUNNING, NOW.plusSeconds(25), "case-token", true);
        var original = repository.findRun(SCOPE,100L).orElseThrow();
        when(repository.findRun(SCOPE,100L)).thenReturn(Optional.of(new Run(100L,SCOPE,Mode.PARSE_COMPARE,RunState.RUNNING,"key",DIGEST,
                new JsonMapper().readTree("{\"changed\":true}"),9L,200L,null,0,0,1,0,0,0,0,0,
                original.createdAt(),original.deadline(),null,null,null)));
        assertThatThrownBy(() -> owners.requireActive(execution)).hasMessageContaining("DEBUG_OWNER");
    }

    @Test void perCallAuthorizationNeverTreatsTheSideArtifactUnionAsArbitrarySubsetAuthority() {
        setup(RunState.RUNNING,NOW.plusSeconds(25),"case-token",true);
        var stage=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition(
                io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,"document.ocr-extract","1","route",1,false,Map.of());
        var route=PLAN.routes().getFirst();
        var first=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Call("extract:page:0",List.of(401L),stage,null,new JsonMapper().createObjectNode(),List.of(route));
        var second=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Call("extract:page:1",List.of(402L),stage,null,new JsonMapper().createObjectNode(),List.of(route));
        var technical=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan(1,Mode.PARSE_COMPARE,PLAN.sourceDigest(),PLAN.target().digest(),"b".repeat(64),
                io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor.Limits.DEFAULT,new JsonMapper().createObjectNode(),List.of(),
                List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.Root("root",21L,22L,List.of(401L,402L),List.of(),List.of(),List.of(first,second))));
        var evaluation=new JsonMapper().createObjectNode().set(io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.KEY,new JsonMapper().valueToTree(technical));
        var plan=new io.saasforge.fileparsing.core.debug.FileParseDebugPlan(PLAN.side(),PLAN.sourceRequestId(),PLAN.sourceDigest(),List.of(401L,402L),PLAN.target(),evaluation,List.of(route));
        var frozen=new JsonMapper().valueToTree(Map.of("cases",List.of(new io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Case(0,300L,List.of(plan)))));
        var digest=io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(frozen);
        var run=new Run(100L,SCOPE,Mode.PARSE_COMPARE,RunState.RUNNING,"key",digest,frozen,9L,200L,null,0,0,1,0,0,0,0,0,NOW.minusSeconds(30),NOW.plusSeconds(25),null,null,null);
        when(repository.findRun(SCOPE,100L)).thenReturn(Optional.of(run));
        var job=AsyncJob.create(new SubmitAsyncJobCommand(7L,10L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN","100",
                Map.of("runId","100","frozenDigest",digest,"mediaIdentityContractVersion",1),3,"job",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10)),200L,
                new AsyncJobRequester(PrincipalType.SYS_USER,9L),null,NOW.minusSeconds(30));
        job.markRunning(NOW.minusSeconds(10)); when(jobs.findById(7L,10L,200L)).thenReturn(Optional.of(job));
        when(repository.pinnedDependencies(SCOPE,FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.of(
                new FileParseDebugRecords.Dependency(400L,null,null,FileParseDebugRecords.DependencyKind.ARTIFACT,401L,"a".repeat(64),"first",0),
                new FileParseDebugRecords.Dependency(400L,null,null,FileParseDebugRecords.DependencyKind.ARTIFACT,402L,"b".repeat(64),"second",1)));
        var selected=new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.CallSelection(plan.selection(),"root",first.location(),first.digest());
        assertThat(owners.requireSourceCall(execution,selected,400L,List.of(401L),route).location()).isEqualTo("extract:page:0");
        for (var wrong:List.of(List.of(402L),List.of(401L,402L)))
            assertThatThrownBy(() -> owners.requireSourceCall(execution,selected,400L,wrong,route)).hasMessageContaining("PLAN_MISMATCH");
        assertThatThrownBy(() -> owners.requireSourceArtifacts(execution,plan.selection(),400L,List.of(401L))).hasMessageContaining("PLAN_MISMATCH");
        assertThatThrownBy(() -> owners.requireSourceCall(execution,new io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan.CallSelection(
                plan.selection(),"different-root",first.location(),first.digest()),400L,List.of(401L),route)).hasMessageContaining("TECHNICAL_PLAN_INVALID");
    }

    @Test void nativeJobReclaimFencesTheStillUnexpiredCaseLease() {
        var job = setup(RunState.RUNNING, NOW.plusSeconds(25), "case-token", true);
        job.markRunning(NOW);
        assertThatThrownBy(() -> owners.requireActive(execution)).hasMessageContaining("DEBUG_OWNER");
    }

    @Test void expiredNativeJobCannotUseStillLiveRunAndCaseLease() {
        setup(RunState.RUNNING,NOW.plusSeconds(25),"case-token",true);
        var expired=AsyncJob.create(new SubmitAsyncJobCommand(7L,10L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN","100",
                Map.of("runId","100","frozenDigest",DIGEST,"mediaIdentityContractVersion",1),3,"expired",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofSeconds(1)),
                200L,new AsyncJobRequester(PrincipalType.SYS_USER,9L),null,NOW.minusSeconds(30));
        expired.markRunning(NOW.minusSeconds(10));
        when(jobs.findById(7L,10L,200L)).thenReturn(Optional.of(expired));
        assertThatThrownBy(() -> owners.requireActive(execution)).hasMessageContaining("DEBUG_OWNER");
    }
    private AsyncJob setup(RunState state, Instant deadline, String token, boolean accepted) {
        var run = new Run(100L,SCOPE,Mode.PARSE_COMPARE,state,"key",DIGEST,DEFINITION,9L,200L,null,0,0,1,0,0,0,0,0,
                NOW.minusSeconds(30),deadline,null,null,null);
        when(repository.findRun(SCOPE,100L)).thenReturn(Optional.of(run));
        when(repository.findRevision(SCOPE,300L)).thenReturn(Optional.of(new FileParseDebugRecords.Revision(300L,SCOPE,20L,1,null,400L,
                new JsonMapper().createObjectNode(),"a".repeat(64),"expected","a".repeat(64),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact(),9L,NOW)));
        when(repository.pinnedDependencies(SCOPE, FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.of(
                new FileParseDebugRecords.Dependency(400L, null, null, FileParseDebugRecords.DependencyKind.INPUT,401L,DIGEST,"input",null)));
        when(repository.pageRunCases(SCOPE,100L,0,100)).thenReturn(List.of(new RunCase(101L,SCOPE,100L,0,300L,CaseState.RUNNING,1,token,NOW.plusSeconds(20),null,null,null,null,null,0,null,null)));
        var payload = accepted ? Map.<String,Object>of("runId","100","frozenDigest",DIGEST,"mediaIdentityContractVersion",1) : Map.<String,Object>of("runId","100","frozenDigest",DIGEST);
        var job = AsyncJob.create(new SubmitAsyncJobCommand(7L,10L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN","100",payload,3,"job",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(10)),200L,new AsyncJobRequester(PrincipalType.SYS_USER,9L),null,NOW.minusSeconds(30));
        job.markRunning(NOW.minusSeconds(10));
        when(jobs.findById(7L,10L,200L)).thenReturn(Optional.of(job));
        return job;
    }
}
