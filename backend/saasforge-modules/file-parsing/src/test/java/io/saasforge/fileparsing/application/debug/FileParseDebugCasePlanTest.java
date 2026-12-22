package io.saasforge.fileparsing.application.debug;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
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
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDebugCasePlanTest {
    static final JsonMapper JSON = new JsonMapper();
    static final Instant NOW = Instant.parse("2026-10-27T15:00:00Z");
    static final FileParseDebugRecords.Scope SCOPE = new FileParseDebugRecords.Scope(7L,10L);
    static final String HASH = "a".repeat(64);
    static final FileParseDebugPlan.Route ROUTE = new FileParseDebugPlan.Route("ocr","provider-a","profile");
    static final FileParseProfileVersion PROFILE = new FileParseProfileVersion(31L,30L,10L,"profile",1,"target",FileParseProfileVersion.Status.PUBLISHED,
            new FileParseProfileDefinition.InputPolicy(Set.of("image/png"),1000,2,1000),List.of(),JSON.createObjectNode(),
            new FileParseProfileDefinition.QualityPolicy(0),new FileParseProfileDefinition.ReviewPolicy(false),new FileParseProfileDefinition.RetentionPolicy(1),HASH);
    final FileParseDebugRepository repository = mock(FileParseDebugRepository.class);
    final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
    final FileParseDebugExecution execution = new FileParseDebugExecution(SCOPE,100L,101L,200L,0,1,"token", 1);
    final FileParseDebugExecutionOwner owner = new FileParseDebugExecutionOwner(repository,jobs,Clock.fixed(NOW,ZoneOffset.UTC),() -> mock(FileParseDebugAuthorization.class));
    final FileParseDebugPlan first = new FileParseDebugPlan(FileParseDebugPlan.Side.CANDIDATE,400L,HASH,List.of(99L),target(PROFILE),JSON.createObjectNode(),List.of(ROUTE));
    final FileParseDebugPlan second = new FileParseDebugPlan(FileParseDebugPlan.Side.CANDIDATE,500L,HASH,List.of(199L),target(PROFILE),JSON.createObjectNode(),List.of(new FileParseDebugPlan.Route("ocr","provider-b","profile")));

    @Test void providerPlanMustBelongToActualCaseRevisionAndSideNotRunUnion() {
        setup();
        assertThat(owner.requireProvider(execution,first.selection(),ROUTE).plan()).isEqualTo(first);
        assertThatThrownBy(() -> owner.requireProvider(execution,second.selection(),second.routes().getFirst())).hasMessageContaining("DEBUG_PLAN");
        assertThatThrownBy(() -> owner.requireProvider(execution,new FileParseDebugPlan.Selection(FileParseDebugPlan.Side.BASELINE,first.digest()),ROUTE)).hasMessageContaining("DEBUG_PLAN");
        assertThatThrownBy(() -> owner.requireProvider(execution,first.selection(),second.routes().getFirst())).hasMessageContaining("DEBUG_PLAN");
        when(repository.findRevision(SCOPE,300L)).thenReturn(Optional.of(revision(300L,500L)));
        assertThatThrownBy(() -> owner.requireProvider(execution,first.selection(),ROUTE)).hasMessageContaining("DEBUG_PLAN");
    }
    @Test void anotherCasesPinnedArtifactCannotBecomeThisCasesMedia() {
        setup();
        var accepted = owner.requireProvider(execution,first.selection(),ROUTE);
        assertThat(accepted.plan().artifactIds()).containsExactly(99L);
        assertThatThrownBy(() -> owner.requireSourceArtifacts(execution,first.selection(),500L,List.of(199L)))
                .hasMessageContaining("DEBUG_PLAN");
        owner.requireSourceArtifacts(execution,first.selection(),400L,List.of(99L));
    }
    @Test void resumedRunUsesTheExactSnapshotDespiteNewRuntimeIds() {
        setup();
        var original = repository.findRun(SCOPE,100L).orElseThrow();
        var resumed = new FileParseDebugRecords.Run(600L,SCOPE,FileParseDebugRecords.Mode.PARSE_COMPARE,
                FileParseDebugRecords.RunState.RUNNING,"resumed-key",original.frozenDigest(),original.frozenDefinition(),
                9L,700L,100L,0,0,2,0,0,0,0,0,NOW.minusSeconds(1),NOW.plusSeconds(30),null,null,null);
        when(repository.findRun(SCOPE,600L)).thenReturn(Optional.of(resumed));
        when(repository.pageRunCases(SCOPE,600L,0,100)).thenReturn(List.of(new FileParseDebugRecords.RunCase(
                601L,SCOPE,600L,0,300L,FileParseDebugRecords.CaseState.RUNNING,1,"new-token",NOW.plusSeconds(20),
                null,null,null,null,null,0,null,null)));
        var retained = repository.pinnedDependencies(SCOPE,FileParseDebugRecords.OwnerType.RUN,100L);
        when(repository.pinnedDependencies(SCOPE,FileParseDebugRecords.OwnerType.RUN,600L)).thenReturn(retained);
        var job = AsyncJob.create(new SubmitAsyncJobCommand(7L,10L,FileParseDebugExecutionOwner.JOB_TYPE,
                FileParseDebugExecutionOwner.BIZ_TYPE,"600",Map.of("runId","600","frozenDigest",original.frozenDigest(),
                "mediaIdentityContractVersion",1),3,"resumed-job",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(1)),
                700L,new AsyncJobRequester(PrincipalType.SYS_USER,9L),null,NOW.minusSeconds(1));
        job.markRunning(NOW); when(jobs.findById(7L,10L,700L)).thenReturn(Optional.of(job));
        var accepted = owner.requireProvider(new FileParseDebugExecution(SCOPE,600L,601L,700L,0,1,"new-token", 1),
                first.selection(),ROUTE);
        assertThat(accepted.run().frozenDefinition()).isEqualTo(original.frozenDefinition());
        assertThat(accepted.run().frozenDigest()).isEqualTo(original.frozenDigest());
        assertThat(accepted.plan().digest()).isEqualTo(first.digest());
    }
    @Test void planDigestCanonicalizesTheProfilesUnorderedContentTypeSet() {
        var profile = new FileParseProfileVersion(31L,30L,10L,"profile",1,"target",FileParseProfileVersion.Status.PUBLISHED,
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png","application/pdf","image/jpeg","image/webp"),1000,2,1000),List.of(),JSON.createObjectNode(),
                PROFILE.qualityPolicy(),PROFILE.reviewPolicy(),PROFILE.retentionPolicy(),HASH);
        var plan = new FileParseDebugPlan(first.side(),first.sourceRequestId(),HASH,first.artifactIds(),target(profile),first.evaluationDefinition(),first.routes());
        var canonical = (tools.jackson.databind.node.ObjectNode) JSON.valueToTree(plan);
        var input = (tools.jackson.databind.node.ObjectNode) canonical.path("target").path("definition").path("inputPolicy");
        input.set("allowedContentTypes",JSON.valueToTree(profile.inputPolicy().allowedContentTypes().stream().sorted().toList()));
        assertThat(plan.digest()).isEqualTo(CanonicalJson.sha256Hex(canonical));
    }

    @Test void unorderedRouteAndSideSetsHaveOneStableFrozenIdentity() {
        var routeB = new FileParseDebugPlan.Route("ocr","provider-b","profile");
        var planA = new FileParseDebugPlan(first.side(),first.sourceRequestId(),HASH,first.artifactIds(),first.target(),first.evaluationDefinition(),List.of(ROUTE,routeB));
        var planB = new FileParseDebugPlan(first.side(),first.sourceRequestId(),HASH,first.artifactIds(),first.target(),first.evaluationDefinition(),List.of(routeB,ROUTE));
        assertThat(planA.digest()).isEqualTo(planB.digest());
        var baseline = new FileParseDebugPlan(FileParseDebugPlan.Side.BASELINE,first.sourceRequestId(),HASH,first.artifactIds(),first.target(),first.evaluationDefinition(),List.of(ROUTE));
        assertThat((tools.jackson.databind.JsonNode) JSON.valueToTree(new FileParseDebugPlan.Case(0,300L,List.of(first,baseline))))
                .isEqualTo(JSON.valueToTree(new FileParseDebugPlan.Case(0,300L,List.of(baseline,first))));
    }

    static FileParseDebugTarget target(FileParseProfileVersion profile) {
        return new FileParseDebugTarget(FileParseDebugTarget.Kind.PUBLISHED, profile.profileId(), profile.profileVersionId(),0,null,profile.contentHash(),
                new FileParseProfileDefinition(profile.appId(),profile.profileCode(),"Profile",profile.versionNo(),profile.businessHandlerCode(),
                profile.inputPolicy(),profile.stageConfig(),profile.outputSchema(),profile.qualityPolicy(),profile.reviewPolicy(),profile.retentionPolicy()));
    }

    void setup() {
        var definition = JSON.valueToTree(Map.of("cases",List.of(new FileParseDebugPlan.Case(0,300L,List.of(first)),new FileParseDebugPlan.Case(1,301L,List.of(second)))));
        var digest = CanonicalJson.sha256Hex(definition);
        var run = new FileParseDebugRecords.Run(100L,SCOPE,FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.RunState.RUNNING,"key",digest,definition,9L,200L,null,0,0,2,0,0,0,0,0,NOW.minusSeconds(30),NOW.plusSeconds(30),null,null,null);
        when(repository.findRun(SCOPE,100L)).thenReturn(Optional.of(run));
        when(repository.pageRunCases(SCOPE,100L,0,100)).thenReturn(List.of(new FileParseDebugRecords.RunCase(101L,SCOPE,100L,0,300L,FileParseDebugRecords.CaseState.RUNNING,1,"token",NOW.plusSeconds(20),null,null,null,null,null,0,null,null)));
        when(repository.findRevision(SCOPE,300L)).thenReturn(Optional.of(revision(300L,400L)));
        when(repository.pinnedDependencies(SCOPE,FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.of(
                new FileParseDebugRecords.Dependency(400L,null,null,FileParseDebugRecords.DependencyKind.ARTIFACT,99L,HASH,"file-a",null),
                new FileParseDebugRecords.Dependency(500L,null,null,FileParseDebugRecords.DependencyKind.ARTIFACT,199L,HASH,"file-b",null)));
        var job = AsyncJob.create(new SubmitAsyncJobCommand(7L,10L,FileParseDebugExecutionOwner.JOB_TYPE,FileParseDebugExecutionOwner.BIZ_TYPE,"100",
                Map.of("runId","100","frozenDigest",digest,"mediaIdentityContractVersion",1),3,"job",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(1)),200L,new AsyncJobRequester(PrincipalType.SYS_USER,9L),null,NOW.minusSeconds(30));
        job.markRunning(NOW.minusSeconds(1)); when(jobs.findById(7L,10L,200L)).thenReturn(Optional.of(job));
    }
    private FileParseDebugRecords.Revision revision(long id,long request) {
        return new FileParseDebugRecords.Revision(id,SCOPE,20L,1,null,request,JSON.createObjectNode(),HASH,"expected",HASH,FileParseGoldenAssertions.exact(),9L,NOW.minusSeconds(31));
    }
}
