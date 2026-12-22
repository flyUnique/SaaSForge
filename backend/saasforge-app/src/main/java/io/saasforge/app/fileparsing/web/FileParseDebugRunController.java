package io.saasforge.app.fileparsing.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunService;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.List;

/** Golden/Run APIs are separate from production /requests. All returned IDs have explicit string DTOs. */
@RestController
@RequestMapping("/api/v1/file-parsing/debug")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class FileParseDebugRunController {
    static final String CASE="file-parsing:debug-case:manage";
    static final String RUN="file-parsing:debug-run:execute";
    static final String READ="file-parsing:debug-result:read";
    private final ObjectProvider<FileParseDebugCaseService> caseServices;
    private final ObjectProvider<FileParseDebugRunService> runServices;
    public FileParseDebugRunController(ObjectProvider<FileParseDebugCaseService> cases,ObjectProvider<FileParseDebugRunService> runs) {
        this.caseServices=cases; this.runServices=runs;
    }
    @PostMapping("/cases")
    @RequirePermission(permissionCode=CASE,resourceCode="file-parsing:debug-case",scope=DataScopeType.ALL)
    public WebResponse<CaseView> create(@RequestBody CreateCase body) {
        return WebResponse.success(CaseView.of(cases().create(current(),new FileParseDebugCaseCommands.Create(body.code(),body.description(),body.tags()))));
    }
    @GetMapping("/cases")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<List<CaseView>> pageCases(@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(cases().page(current(),offset,limit).stream().map(CaseView::of).toList());
    }
    @GetMapping("/cases/{caseId}")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<CaseView> getCase(@PathVariable String caseId) { return WebResponse.success(CaseView.of(cases().get(current(),id(caseId)))); }
    @PutMapping("/cases/{caseId}")
    @RequirePermission(permissionCode=CASE,resourceCode="file-parsing:debug-case",scope=DataScopeType.ALL)
    public WebResponse<CaseView> update(@PathVariable String caseId,@RequestBody UpdateCase body) {
        return WebResponse.success(CaseView.of(cases().update(current(),id(caseId),new FileParseDebugCaseCommands.Update(body.expectedVersion(),body.code(),body.description(),body.tags()))));
    }
    @PostMapping("/cases/{caseId}/archive")
    @RequirePermission(permissionCode=CASE,resourceCode="file-parsing:debug-case",scope=DataScopeType.ALL)
    public WebResponse<CaseView> archive(@PathVariable String caseId,@RequestBody Version body) {
        return WebResponse.success(CaseView.of(cases().archive(current(),id(caseId),body.expectedVersion())));
    }
    @PostMapping("/cases/{caseId}/revisions")
    @RequirePermission(permissionCode=CASE,resourceCode="file-parsing:debug-case",scope=DataScopeType.ALL)
    public WebResponse<RevisionView> append(@PathVariable String caseId,@RequestBody AppendRevision body) {
        return WebResponse.success(revision(cases().append(current(),id(caseId),new FileParseDebugCaseCommands.Append(body.expectedVersion(),body.source().toSelection(),
                body.captureMode(),body.expected(),body.assertions()))));
    }
    @GetMapping("/cases/{caseId}/revisions")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<List<RevisionView>> revisions(@PathVariable String caseId) {
        return WebResponse.success(cases().revisionDetails(current(),id(caseId)).stream().map(this::revision).toList());
    }
    @GetMapping("/revisions/{revisionId}")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<RevisionView> revision(@PathVariable String revisionId) { return WebResponse.success(revision(cases().revisionDetail(current(),id(revisionId)))); }
    @GetMapping("/revisions/{revisionId}/lifecycle")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<FileParseDebugRecords.RevisionLifecycle> lifecycle(@PathVariable String revisionId,
            jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        return WebResponse.success(cases().lifecycle(current(),id(revisionId)));
    }
    @PostMapping("/revisions/{revisionId}/retire")
    @RequirePermission(permissionCode=CASE,resourceCode="file-parsing:debug-case",scope=DataScopeType.ALL)
    public WebResponse<Boolean> retire(@PathVariable String revisionId,@RequestBody Version body) {
        cases().retire(current(),id(revisionId),body.expectedVersion()); return WebResponse.success(true);
    }
    @GetMapping("/revisions/{revisionId}/expected")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<JsonNode> expected(@PathVariable String revisionId) { return WebResponse.success(cases().readExpected(current(),id(revisionId))); }
    @PostMapping("/runs")
    @RequirePermission(permissionCode=RUN,resourceCode="file-parsing:debug-run",scope=DataScopeType.ALL)
    public WebResponse<RunView> submit(@RequestBody SubmitRun body) {
        var current=current();
        return WebResponse.success(RunView.of(runs().submit(current,new FileParseDebugRunCommands.Submit(body.idempotencyKey(),body.mode(),
                body.cases().stream().map(value -> new FileParseDebugRunCommands.CaseSelection(id(value.revisionId()),value.targets().stream().map(target -> target.choice(current)).toList())).toList()))));
    }
    @GetMapping("/runs")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<List<RunView>> pageRuns(@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(runs().page(current(),offset,limit).stream().map(RunView::of).toList());
    }
    @GetMapping("/runs/{runId}")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<RunView> run(@PathVariable String runId) { return WebResponse.success(RunView.of(runs().metadataRun(current(),id(runId)))); }
    @GetMapping("/runs/{runId}/snapshot")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<RunSnapshotView> snapshot(@PathVariable String runId,jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        var snapshot=runs().metadataSnapshot(current(),id(runId));
        return WebResponse.success(new RunSnapshotView(RunView.of(snapshot.run()),snapshot.cases().stream().map(RunCaseView::of).toList()));
    }
    @GetMapping("/runs/{runId}/cases")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<List<RunCaseView>> runCases(@PathVariable String runId) { return WebResponse.success(runs().metadataCases(current(),id(runId)).stream().map(RunCaseView::of).toList()); }
    @GetMapping("/runs/{runId}/cases/{runCaseId}/output")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<JsonNode> output(@PathVariable String runId,@PathVariable String runCaseId) { return result(runId,runCaseId,false); }
    @GetMapping("/runs/{runId}/cases/{runCaseId}/diff")
    @RequirePermission(permissionCode=READ,resourceCode="file-parsing:debug-result",scope=DataScopeType.ALL)
    public WebResponse<JsonNode> diff(@PathVariable String runId,@PathVariable String runCaseId) { return result(runId,runCaseId,true); }
    @PostMapping("/runs/{runId}/cancel")
    @RequirePermission(permissionCode=RUN,resourceCode="file-parsing:debug-run",scope=DataScopeType.ALL)
    public WebResponse<RunView> cancel(@PathVariable String runId) { return WebResponse.success(RunView.of(runs().cancel(current(),id(runId)))); }
    @PostMapping("/runs/{runId}/resume")
    @RequirePermission(permissionCode=RUN,resourceCode="file-parsing:debug-run",scope=DataScopeType.ALL)
    public WebResponse<RunView> resume(@PathVariable String runId,@RequestBody ResumeRun body) {
        return WebResponse.success(RunView.of(runs().resume(current(),id(runId),new FileParseDebugRunCommands.Resume(body.idempotencyKey()))));
    }
    private WebResponse<JsonNode> result(String runId,String caseId,boolean diff) { return WebResponse.success(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree(runs().read(current(),id(runId),id(caseId),diff))); }
    private RevisionView revision(FileParseDebugCaseService.RevisionDetail value) {
        return revision(value.revision(),value.source());
    }
    private RevisionView revision(FileParseDebugRecords.Revision value) {
        return revision(value,cases().frozen(value).selection());
    }
    private RevisionView revision(FileParseDebugRecords.Revision value,FileParseDebugSourceSelection source) {
        return new RevisionView(str(value.revisionId()),str(value.caseId()),value.revisionNo(),str(value.previousRevisionId()),
                Source.of(source),value.sourceDigest(),value.expectedDigest(),value.assertions(),value.actionAt());
    }
    private FileParseDebugCaseService cases() { return caseServices.getObject(); }
    private FileParseDebugRunService runs() { return runServices.getObject(); }
    private static SecurityContext current() { return SecurityContextHolder.requireContext(); }
    private static Long id(String value) {
        if (value==null || !value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException("DEBUG_ID_INVALID");
        return Long.valueOf(value);
    }
    private static String str(Long id) { return id==null ? null : id.toString(); }
    public record CreateCase(String code,String description,List<String> tags) { }
    public record UpdateCase(long expectedVersion,String code,String description,List<String> tags) { }
    public record Version(long expectedVersion) { }
    public record AppendRevision(long expectedVersion,Source source,FileParseDebugRecords.Mode captureMode,@tools.jackson.databind.annotation.JsonDeserialize(using=io.saasforge.common.json.StrictJsonNodeDeserializer.class) JsonNode expected,FileParseGoldenAssertions assertions) { }
    public record Source(String sourceRequestId,List<Root> roots) {
        FileParseDebugSourceSelection toSelection() { return new FileParseDebugSourceSelection(id(sourceRequestId),roots.stream().map(Root::toRoot).toList()); }
        static Source of(FileParseDebugSourceSelection source) { return new Source(str(source.sourceRequestId()),source.roots().stream().map(Root::of).toList()); }
    }
    public record Root(String groupId,String rootCode,List<String> pageArtifactIds,List<String> replayArtifactIds) {
        FileParseDebugSourceSelection.Root toRoot() { return new FileParseDebugSourceSelection.Root(groupId==null?null:id(groupId),rootCode,pageArtifactIds.stream().map(FileParseDebugRunController::id).toList(),replayArtifactIds.stream().map(FileParseDebugRunController::id).toList()); }
        static Root of(FileParseDebugSourceSelection.Root root) { return new Root(str(root.groupId()),root.rootCode(),root.pageArtifactIds().stream().map(FileParseDebugRunController::str).toList(),root.replayArtifactIds().stream().map(FileParseDebugRunController::str).toList()); }
    }
    public record Template(String useCaseCode,String templateId,String metadataScope) {
        AiModuleFileParseDebugAiDependencies.TemplateSelection selection(SecurityContext current) {
            if (!List.of("APP","TENANT").contains(metadataScope)) throw new IllegalArgumentException("DEBUG_TEMPLATE_SCOPE_REQUIRED");
            return new AiModuleFileParseDebugAiDependencies.TemplateSelection(useCaseCode,id(templateId),"TENANT".equals(metadataScope)?current.tenantId():null);
        }
    }
    public record Target(FileParseDebugPlan.Side side,FileParseDebugTarget.Kind kind,String versionId,long rowVersion,String contentHash,List<Template> templates) {
        FileParseDebugPlanFactory.TargetChoice choice(SecurityContext current) { return new FileParseDebugPlanFactory.TargetChoice(side,kind,id(versionId),rowVersion,contentHash,(templates==null?List.<Template>of():templates).stream().map(value -> value.selection(current)).toList()); }
    }
    public record RunSelection(String revisionId,List<Target> targets) { }
    public record SubmitRun(String idempotencyKey,FileParseDebugRecords.Mode mode,List<RunSelection> cases) { }
    public record ResumeRun(String idempotencyKey) { }
    public record CaseView(String caseId,String code,String description,List<String> tags,String currentRevisionId,boolean archived,long versionNo,Instant createdAt,Instant updatedAt) {
        static CaseView of(FileParseDebugRecords.CaseRecord value) { return new CaseView(str(value.caseId()),value.code(),value.description(),value.tags(),str(value.currentRevisionId()),value.archived(),value.versionNo(),value.createdAt(),value.updatedAt()); }
    }
    public record RevisionView(String revisionId,String caseId,int revisionNo,String previousRevisionId,Source source,String sourceDigest,String expectedDigest,FileParseGoldenAssertions assertions,Instant actionAt) { }
    public record FrozenTarget(FileParseDebugPlan.Side side,FileParseDebugTarget.Kind kind,String profileId,String versionId,long rowVersion,String contentHash,String planDigest) {
        static FrozenTarget of(FileParseDebugPlan plan) { var target=plan.target(); return new FrozenTarget(plan.side(),target.kind(),str(target.profileId()),str(target.versionId()),target.rowVersion(),target.originalContentHash(),plan.digest()); }
    }
    public record FrozenSelection(int caseOrder,String revisionId,String sourceRequestId,List<FrozenTarget> targets) {
        static FrozenSelection of(FileParseDebugPlan.Case value) { return new FrozenSelection(value.caseOrder(),str(value.revisionId()),str(value.plans().getFirst().sourceRequestId()),value.plans().stream().map(FrozenTarget::of).toList()); }
    }
    public record RunView(String runId,String asyncJobId,FileParseDebugRecords.Mode mode,FileParseDebugRecords.RunState state,String frozenDigest,
            String resumeFromRunId,int reuseDepth,int caseCount,int passCount,int failCount,int errorCount,int cancelledCount,long outputBytes,
            Instant createdAt,Instant deadline,Instant completedAt,List<FrozenSelection> selections) {
        private static final JsonMapper MAPPER = new JsonMapper();
        static RunView of(FileParseDebugRecords.Run run) {
            var selections=new java.util.ArrayList<FrozenSelection>();
            for(var value:run.frozenDefinition().path("cases")) selections.add(FrozenSelection.of(MAPPER.treeToValue(value,FileParseDebugPlan.Case.class)));
            return new RunView(str(run.runId()),str(run.asyncJobId()),run.mode(),run.state(),run.frozenDigest(),str(run.resumeFromRunId()),run.reuseDepth(),run.caseCount(),run.passCount(),run.failCount(),run.errorCount(),run.cancelledCount(),run.outputBytes(),run.createdAt(),run.deadline(),run.completedAt(),List.copyOf(selections));
        }
    }
    public record RunSnapshotView(RunView run,List<RunCaseView> cases) { }
    public record RunCaseView(String runCaseId,String revisionId,int caseOrder,FileParseDebugRecords.CaseState state,int attempt,
            Instant nextRunAt,String reusedFromRunCaseId,long outputBytes,boolean resultAvailable,String errorCode) {
        static RunCaseView of(FileParseDebugRecords.RunCase value) {
            // The byte budget also counts technical staging files, including failed Flow output.
            boolean resultAvailable = List.of(FileParseDebugRecords.CaseState.PASS, FileParseDebugRecords.CaseState.FAIL,
                    FileParseDebugRecords.CaseState.ERROR).contains(value.state())
                    && value.outputFileCode() != null && value.outputDigest() != null
                    && value.diffFileCode() != null && value.diffDigest() != null;
            return new RunCaseView(str(value.runCaseId()),str(value.revisionId()),value.caseOrder(),value.state(),value.attempt(),value.nextRunAt(),str(value.reusedFromRunCaseId()),value.outputBytes(),resultAvailable,value.errorCode());
        }
    }
}
