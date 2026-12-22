package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies;
import io.saasforge.fileparsing.core.debug.FileParseDebugAiDependencies;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugTarget;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.security.SecurityContext;
import tools.jackson.databind.ObjectMapper;
import java.util.List;

/** Server admission preparation; callers select identities, never supply frozen configuration or source facts. */
public final class FileParseDebugPlanFactory {
    private final FileParseDebugSourceService sources;
    private final FileParseDebugTargetService targets;
    private final AiModuleFileParseDebugAiDependencies ai;
    private final FileParseDebugTechnicalPlanner planner;
    private final ObjectMapper json;
    private final FileParseDebugCaseService cases;
    public FileParseDebugPlanFactory(FileParseDebugSourceService sources, FileParseDebugTargetService targets,
            AiModuleFileParseDebugAiDependencies ai, FileParseDebugTechnicalPlanner planner, ObjectMapper json) {
        this(sources,targets,ai,planner,json,null);
    }
    public FileParseDebugPlanFactory(FileParseDebugSourceService sources, FileParseDebugTargetService targets,
            AiModuleFileParseDebugAiDependencies ai, FileParseDebugTechnicalPlanner planner, ObjectMapper json, FileParseDebugCaseService cases) {
        this.sources=sources; this.targets=targets; this.ai=ai; this.planner=planner; this.json=json; this.cases=cases;
    }
    public record TargetChoice(FileParseDebugPlan.Side side, FileParseDebugTarget.Kind kind, Long versionId,
            long rowVersion, String contentHash, List<AiModuleFileParseDebugAiDependencies.TemplateSelection> templates) {
        public TargetChoice { java.util.Objects.requireNonNull(side); java.util.Objects.requireNonNull(kind); templates=List.copyOf(templates); }
    }
    public record Prepared(FileParseVerifiedDebugSource source, List<FileParseDebugPlan> plans) {
        public Prepared { plans=List.copyOf(plans); }
    }
    public Prepared prepareHttp(SecurityContext current, FileParseDebugSourceSelection selection, Mode mode, List<TargetChoice> choices) {
        return prepare(current, mode, choices, resolved -> sources.prepareHttp(current,selection,mode,resolved));
    }
    /** Revision lookup is scoped and authorized. Capture mode is preserved independently of this Run's mode. */
    public Prepared prepareRevisionHttp(SecurityContext current, Long revisionId, Mode mode, List<TargetChoice> choices) {
        if (cases==null) throw new IllegalStateException("debug Case service required");
        var frozen=cases.frozen(cases.revision(current,revisionId));
        return prepare(current,mode,choices,resolved -> sources.revalidateHttp(current,frozen,resolved));
    }
    private Prepared prepare(SecurityContext current, Mode mode, List<TargetChoice> choices,
            java.util.function.Function<List<FileParseDebugTarget>,FileParseVerifiedDebugSource> sourceLoader) {
        if (choices.isEmpty() || choices.size()>2 || choices.stream().map(TargetChoice::side).distinct().count()!=choices.size())
            throw new IllegalArgumentException("distinct bounded debug sides required");
        var resolved = choices.stream().map(choice -> choice.kind()==FileParseDebugTarget.Kind.PUBLISHED
                ? targets.published(current,choice.versionId()) : targets.draft(current,choice.versionId(),choice.rowVersion(),choice.contentHash())).toList();
        var source=sourceLoader.apply(resolved);
        var plans=new java.util.ArrayList<FileParseDebugPlan>();
        for (int i=0;i<choices.size();i++) {
            var choice=choices.get(i); var target=resolved.get(i);
            if (mode==Mode.RULE_REPLAY && !choice.templates().isEmpty()) throw new IllegalArgumentException("RULE_REPLAY forbids AI template selections");
            var proof=mode==Mode.PARSE_COMPARE ? ai.freeze(source.scope(),target,mode,choice.templates()) : null;
            var technical=planner.prepare(source,target,mode,proof);
            var evaluation=json.createObjectNode();
            evaluation.set(FileParseDebugTechnicalPlan.KEY,json.valueToTree(technical));
            if (proof!=null) evaluation.set(FileParseDebugAiDependencies.KEY,proof.canonicalSnapshot());
            var routes=java.util.stream.Stream.concat(technical.roots().stream().flatMap(root -> root.calls().stream()).flatMap(call -> call.routes().stream()),
                    proof==null ? java.util.stream.Stream.empty() : proof.routes().stream()).distinct().toList();
            var ids=source.selection().roots().stream().flatMap(root -> root.pageArtifactIds().stream()).distinct().toList();
            plans.add(new FileParseDebugPlan(choice.side(),source.selection().sourceRequestId(),source.sourceDigest(),ids,target,evaluation,routes));
        }
        return new Prepared(source,plans);
    }
    /** Call in final Run admission alongside existing source metadata/owner/File lock protocol. No writes here. */
    public void revalidatePrepared(SecurityContext current, Prepared prepared) {
        var selected=prepared.plans().stream().map(FileParseDebugPlan::target).toList();
        selected.forEach(target -> targets.revalidatePrepared(current,target));
        sources.requireMetadataFreshInTransaction(current,prepared.source(),selected);
        prepared.plans().forEach(plan -> verifyTechnical(prepared.source(),plan));
    }
    public FileParseDebugTechnicalPlan verifyTechnical(FileParseVerifiedDebugSource source, FileParseDebugPlan plan) {
        return verifyTechnical(source,plan,false);
    }

    public FileParseDebugTechnicalPlan verifyTechnicalForOcrReuse(FileParseVerifiedDebugSource source, FileParseDebugPlan plan) {
        return verifyTechnical(source,plan,true);
    }

    private FileParseDebugTechnicalPlan verifyTechnical(FileParseVerifiedDebugSource source, FileParseDebugPlan plan, boolean reuseOcrRoutes) {
        var frozen=FileParseDebugTechnicalPlan.parse(plan);
        var proof=frozen.mode()==Mode.PARSE_COMPARE ? FileParseDebugAiDependencies.parse(plan.evaluationDefinition()) : null;
        if (proof!=null) ai.revalidate(source.scope(),plan.target(),proof);
        if (frozen.mode()==Mode.RULE_REPLAY && (!plan.routes().isEmpty() || plan.evaluationDefinition().has(FileParseDebugAiDependencies.KEY)))
            throw new IllegalArgumentException("RULE_REPLAY forbids provider bindings");
        var expected=planner.prepare(source,plan.target(),frozen.mode(),proof,reuseOcrRoutes?frozen:null);
        if (!expected.digest().equals(frozen.digest()) || !plan.artifactIds().equals(source.selection().roots().stream()
                .flatMap(root -> root.pageArtifactIds().stream()).distinct().toList())) throw new IllegalArgumentException("FILE_PARSE_DEBUG_TECHNICAL_PLAN_CHANGED");
        return frozen;
    }
}
