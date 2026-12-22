package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Current native Golden stage binding. Ordinary pure segments retain the same frozen side and native sources. */
public final class FileParseDebugFlowPipeline {
    private static final Set<FileParseStageCode> PROJECTIONS=Set.of(FileParseStageCode.CLEAN,FileParseStageCode.NORMALIZE,FileParseStageCode.MAP,FileParseStageCode.AGGREGATE);
    private final FileParseDebugExecutionOwner owners;
    private final FileParseDebugRepository repository;
    private final DebugFlowSourceAccess sources;
    private final FileParseDebugPlanFactory plans;
    private final FileParseDebugCompareService compare;
    private final FileParseRuleReplayService replay;
    private final FileParseRuleReplayEngine pure;
    private final FileParseFlowProofVerifier proofs;
    private final DebugFlowRetainedFileProof retained;
    private record Current(FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item,DebugFlowSourceAccess.SourceMetadata metadata,FileParseDebugTechnicalPlan technical) { }
    private record State(FileParseDebugOutcome outcome,JsonNode problems,FileParseStageCode after) { }
    public FileParseDebugFlowPipeline(FileParseDebugExecutionOwner owners,FileParseDebugRepository repository,DebugFlowSourceAccess sources,
            FileParseDebugPlanFactory plans,FileParseDebugCompareService compare,FileParseRuleReplayService replay,FileParseRuleReplayEngine pure,FileParseFlowProofVerifier proofs,DebugFlowRetainedFileProof retained) {
        this.owners=Objects.requireNonNull(owners);this.repository=Objects.requireNonNull(repository);this.sources=Objects.requireNonNull(sources);this.plans=Objects.requireNonNull(plans);
        this.compare=Objects.requireNonNull(compare);this.replay=Objects.requireNonNull(replay);this.pure=Objects.requireNonNull(pure);this.proofs=Objects.requireNonNull(proofs);this.retained=Objects.requireNonNull(retained);
    }
    public JsonNode prepare(FileParseDebugExecution execution,FileParseDebugPlan side,FileParseDebugTechnicalPlan.Root root,StageDefinition stage,List<VerifiedFlowResult> previous) {
        var current=current(execution,side);require(current.technical().roots().stream().anyMatch(value->digest(JsonContractSupport.strictMapper().valueToTree(value)).equals(digest(JsonContractSupport.strictMapper().valueToTree(root)))) && stage.frozenFlow()!=null);
        var checked=checked(execution,side,previous);var owner=owner(execution,side,root,stage.stageCode());
        JsonNode input;
        if(stage.stageCode()==FileParseStageCode.EXTRACT)input=pages(owner,side,root,current,checked);
        else if(PROJECTIONS.contains(stage.stageCode())) {
            var state=state(execution,side,current,checked);var projected=ordinary(current,state,stage.stageCode(),false);
            var grouped=FileParseDebugProjectionFrames.roots(owner,side,current.metadata().source());
            var selected=projected.candidates().stream().filter(candidate->stage.stageCode()==FileParseStageCode.AGGREGATE
                    ?grouped.stream().anyMatch(item->item.rootCode().equals(candidate.rootCode())):root.rootCode().equals(candidate.rootCode())).toList();
            var frame=(ObjectNode)FileParseDebugProjectionFrames.build(owner,side,current.metadata().source(),selected);
            frame.set("retainedProblems",problems(state.problems(),projected.issues()));
            var traces=frame.putArray("transformations");
            for(var trace:projected.transformations()) {ObjectNode value=JsonContractSupport.strictMapper().valueToTree(trace);value.put("rootCode",root.rootCode());traces.add(value);}
            input=JsonContractSupport.strictMapper().createObjectNode().set("projection",frame);
        } else {
            var value=JsonContractSupport.strictMapper().createObjectNode();var values=value.putArray("sources");value.putArray("groups");
            for(Long id:root.pageArtifactIds()) {
                var artifact=artifact(current,id);var row=values.addObject().put("itemKey","artifact:"+id).put("order",values.size()-1);
                row.set("source",reference(artifact));row.put("contentType",artifact.contentType()).put("sizeBytes",Long.toString(artifact.sizeBytes()));
                var media=current.metadata().source().media().stream().filter(item->item.artifactId().equals(id)).findFirst().orElse(null);
                if(media!=null && media.width()!=null)row.put("width",media.width());if(media!=null && media.height()!=null)row.put("height",media.height());
            }
            input=value;
        }
        stage.frozenFlow().plan().inputSchema().validateValue(input);owners.requireActive(execution);return input;
    }
    public Map<FileParseDebugPlan.Side,FileParseDebugOutcome> resolve(FileParseDebugExecution execution,FileParseDebugPlan.Case selected,Map<FileParseDebugPlan.Side,List<VerifiedFlowResult>> graphs) {
        var result=new EnumMap<FileParseDebugPlan.Side,FileParseDebugOutcome>(FileParseDebugPlan.Side.class);
        for(var side:selected.plans()) {
            var current=current(execution,side);var history=checked(execution,side,graphs.getOrDefault(side.side(),List.of()));
            if(history.isEmpty())result.put(side.side(),current.run().mode()==FileParseDebugRecords.Mode.RULE_REPLAY?replay.execute(execution,side.selection()):compare.execute(execution,side.selection()));
            else result.put(side.side(),ordinary(current,state(execution,side,current,history),null,true));
        }
        owners.requireActive(execution);return Map.copyOf(result);
    }
    private Current current(FileParseDebugExecution execution,FileParseDebugPlan side) {
        var run=owners.requireActive(execution);var items=repository.pageRunCases(run.scope(),run.runId(),0,100).stream().filter(item->item.runCaseId().equals(execution.runCaseId())).toList();require(items.size()==1);
        var metadata=sources.sourceMetadata(run,items.getFirst(),execution.executionReference());
        var selected=FileParseDebugPlan.frozenCase(run,items.getFirst(),metadata.revision());require(selected.plans().stream().anyMatch(value->value.digest().equals(side.digest()) && value.selection().equals(side.selection())));
        var technical=plans.verifyTechnical(metadata.source(),side);return new Current(run,items.getFirst(),metadata,technical);
    }
    private List<VerifiedFlowResult> checked(FileParseDebugExecution execution,FileParseDebugPlan side,List<VerifiedFlowResult> supplied) {
        var values=new ArrayList<VerifiedFlowResult>();var slots=new java.util.HashSet<String>();
        for(var original:supplied) {
            require(original.proof().owner() instanceof FileParseFlowOwner.DebugOwner);var owner=(FileParseFlowOwner.DebugOwner)original.proof().owner();
            require(owner.scope().tenantId().equals(execution.scope().tenantId()) && owner.scope().sourceAppId().equals(execution.scope().sourceAppId())
                    && owner.runId().equals(execution.runId()) && owner.runCaseId().equals(execution.runCaseId()) && owner.side().name().equals(side.side().name())
                    && owner.sidePlanDigest().equals(side.digest()) && slots.add(owner.slot()));
            values.add(proofs.verify(owner,original.proof()));
        }
        return List.copyOf(values);
    }
    private JsonNode pages(FileParseFlowOwner.DebugOwner owner,FileParseDebugPlan side,FileParseDebugTechnicalPlan.Root root,Current current,List<VerifiedFlowResult> previous) {
        var preprocess=previous.stream().filter(value->value.plan().stageCode()==FileParseStageCode.PREPROCESS
                && ((FileParseFlowOwner.DebugOwner)value.proof().owner()).rootCode().equals(root.rootCode())).toList();
        require(preprocess.size()<=1);
        if(!preprocess.isEmpty())return preprocessPages(owner,side,root,current,preprocess.getFirst());
        var json=JsonContractSupport.strictMapper();var input=json.createObjectNode();var target=json.valueToTree(Map.of("debugRunId",owner.runId().toString(),"runCaseId",owner.runCaseId().toString(),
                "side",owner.side().name(),"rootCode",root.rootCode(),"targetDigest",side.target().digest()));input.set("target",target);var pages=input.putArray("pages");
        for(Long id:root.pageArtifactIds()) {
            var source=artifact(current,id);int page=source.pageIndex()==null?0:source.pageIndex();var row=pages.addObject().put("itemKey","artifact:"+id+"/page:"+page).put("order",pages.size()-1).put("pageIndex",page);
            row.set("source",reference(source));row.set("target",target);
            var text=root.replayInputs().stream().filter(value->value.role()==FileParseArtifactRole.NATIVE_TEXT && value.sourceArtifactIds().contains(id)).toList();
            FileParseArtifact nativeText=text.size()==1?artifact(current,text.getFirst().artifactId()):Set.of("text/plain","text/csv","application/json").contains(source.contentType())?source:null;
            if(nativeText!=null) {row.set("nativeText",reference(nativeText));var length=nativeText.safeSummary().get("textLength");if(length instanceof Number number)row.put("nativeTextLength",new java.math.BigDecimal(number.toString()).intValueExact());}
        }
        return input;
    }
    private JsonNode preprocessPages(FileParseFlowOwner.DebugOwner owner,FileParseDebugPlan side,FileParseDebugTechnicalPlan.Root root,Current current,VerifiedFlowResult graph) {
        var pins=repository.pinnedDependencies(current.run().scope(),FileParseDebugRecords.OwnerType.RUN,current.run().runId());
        var frames=new LinkedHashMap<Long,FileParseDebugFlowPages.NativeFrame>();
        java.util.function.Function<Long,FileParseDebugFlowPages.NativeFrame> nativeFrames=id->frames.computeIfAbsent(id,key->{
            var file=FileParseDebugRetainedTechnicalFiles.find(repository,current.run(),current.item(),key,side.sourceRequestId(),pins).orElseThrow(FileParseDebugFlowPipeline::invalid);
            require(file.scope().equals(current.run().scope()) && file.side()==side.side() && file.planDigest().equals(side.digest()) && file.rootCode().equals(root.rootCode())
                    && root.pageArtifactIds().contains(file.sourceArtifactId()) && pins.containsAll(file.dependencies()));
            return new FileParseDebugFlowPages.NativeFrame(file,retained.original(file).metadata());
        });
        var selected=new ArrayList<io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source>();
        for(var reference:io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowTypedExports.read(graph.plan(),graph.result(),graph.proof())) {
            if(reference.kind().equals("DEBUG_TECHNICAL_FILE")) {
                var file=nativeFrames.apply(reference.referenceId()).file();require(file.digest().equals(reference.digest()));var original=artifact(current,file.sourceArtifactId());
                selected.add(new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source(original,file,file.media().width(),file.media().height(),file.geometry()));
            } else {
                require(reference.kind().equals("ARTIFACT"));var original=artifact(current,reference.referenceId());require(original.checksumSha256().equals(reference.digest()));
                selected.add(new io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source(original,null,original.width(),original.height(),null));
            }
        }
        return FileParseDebugFlowPages.build(owner,side.target().digest(),root,selected,nativeFrames);
    }
    private State state(FileParseDebugExecution execution,FileParseDebugPlan side,Current current,List<VerifiedFlowResult> history) {
        var latest=history.stream().filter(value->PROJECTIONS.contains(value.plan().stageCode())).map(value->value.plan().stageCode()).max(Comparator.naturalOrder());
        if(latest.isPresent()) {
            var candidates=new LinkedHashMap<String,FileParseDebugOutcome.Candidate>();var issues=new LinkedHashMap<String,FileParseDebugOutcome.Issue>();
            var traces=new LinkedHashMap<String,FileParseTransformEngine.Trace>();var problems=JsonContractSupport.strictMapper().createArrayNode();
            for(var graph:history.stream().filter(value->value.plan().stageCode()==latest.orElseThrow()).toList()) {
                var owner=(FileParseFlowOwner.DebugOwner)graph.proof().owner();var frame=graph.result().value().path("projection");
                FileParseDebugProjectionFrames.verify(owner,side,current.metadata().source(),frame,id->artifact(current,id));
                for(var row:frame.path("candidates")) {
                    String code=row.path("rootCode").asString();var root=current.technical().roots().stream().filter(value->value.rootCode().equals(code)).findFirst().orElseThrow(FileParseDebugFlowPipeline::invalid);
                    var refs=JsonContractSupport.strictMapper().convertValue(row.path("sourceRefs"),new tools.jackson.core.type.TypeReference<List<String>>(){});
                    var evidence=JsonContractSupport.strictMapper().valueToTree(List.of(Map.of("flowRunId",graph.proof().flowRunId().toString(),"proofDigest",digest(JsonContractSupport.strictMapper().valueToTree(graph.proof())))));
                    var candidate=new FileParseDebugOutcome.Candidate(code,root.sourceGroupId(),refs,row.path("value"),evidence);
                    var before=candidates.putIfAbsent(code,candidate);require(before==null || sameCandidate(before,candidate));
                }
                for(var problem:frame.path("retainedProblems")) {
                    var issue=new FileParseDebugOutcome.Issue(owner.rootCode(),problem.path("code").asString(),problem.path("path").asString(),problem.path("message").asString(),problem.path("blocking").asBoolean());
                    issues.putIfAbsent(digest(problem),issue);if(java.util.stream.StreamSupport.stream(problems.spliterator(),false).noneMatch(value->digest(value).equals(digest(problem))))problems.add(problem);
                }
                for(var trace:frame.path("transformations")) {ObjectNode value=(ObjectNode)trace.deepCopy();value.remove("rootCode");traces.putIfAbsent(digest(value),JsonContractSupport.readContract(value,FileParseTransformEngine.Trace.class));}
            }
            return new State(new FileParseDebugOutcome(current.metadata().source().completeness(),List.copyOf(candidates.values()),List.copyOf(issues.values()),List.copyOf(traces.values()),
                    new FileParseGoldenComparator.Counts(pageCount(current),candidates.size())),problems,latest.orElseThrow());
        }
        var extracted=history.stream().filter(value->value.plan().stageCode()==FileParseStageCode.EXTRACT).toList();
        if(extracted.isEmpty())return new State(current.run().mode()==FileParseDebugRecords.Mode.RULE_REPLAY?replay.extract(execution,side.selection()):compare.extract(execution,side.selection(),preparedInputs(execution,side,current,history)),JsonContractSupport.strictMapper().createArrayNode(),FileParseStageCode.EXTRACT);
        var candidates=new ArrayList<FileParseDebugOutcome.Candidate>();
        require(extracted.size()==current.technical().roots().size());
        for(var graph:extracted) {
            var owner=(FileParseFlowOwner.DebugOwner)graph.proof().owner();var root=current.technical().roots().stream().filter(value->value.rootCode().equals(owner.rootCode())).findFirst().orElseThrow(FileParseDebugFlowPipeline::invalid);
            var value=graph.result().value();require(value.path("extractedCandidate").isObject());
            var ids=JsonContractSupport.strictMapper().convertValue(value.path("sourceArtifactIds"),new tools.jackson.core.type.TypeReference<List<String>>(){});
            require(new java.util.HashSet<>(ids).equals(root.pageArtifactIds().stream().map(Object::toString).collect(java.util.stream.Collectors.toSet())));
            candidates.add(new FileParseDebugOutcome.Candidate(root.rootCode(),root.sourceGroupId(),ids.stream().map(id->"artifact:"+id).toList(),value.path("extractedCandidate"),
                    JsonContractSupport.strictMapper().valueToTree(List.of(Map.of("flowRunId",graph.proof().flowRunId().toString(),"proofDigest",digest(JsonContractSupport.strictMapper().valueToTree(graph.proof())))))));
        }
        return new State(new FileParseDebugOutcome(current.metadata().source().completeness(),candidates,List.of(),List.of(),new FileParseGoldenComparator.Counts(pageCount(current),candidates.size())),
                JsonContractSupport.strictMapper().createArrayNode(),FileParseStageCode.EXTRACT);
    }
    private Map<FileParseDebugTechnicalPlan.CallSelection,List<FileParseDebugPreparedFlowInput>> preparedInputs(FileParseDebugExecution execution,FileParseDebugPlan side,Current current,List<VerifiedFlowResult> history) {
        var result=new LinkedHashMap<FileParseDebugTechnicalPlan.CallSelection,List<FileParseDebugPreparedFlowInput>>();
        for(var graph:history.stream().filter(value->value.plan().stageCode()==FileParseStageCode.PREPROCESS).toList()) {
            var producer=(FileParseFlowOwner.DebugOwner)graph.proof().owner();
            var root=current.technical().roots().stream().filter(value->value.rootCode().equals(producer.rootCode())).findFirst().orElseThrow(FileParseDebugFlowPipeline::invalid);
            var pages=preprocessPages(owner(execution,side,root,FileParseStageCode.EXTRACT),side,root,current,graph).path("pages");
            for(var call:root.calls()) {
                var choice=new FileParseDebugTechnicalPlan.CallSelection(side.selection(),root.rootCode(),call.location(),call.digest());
                var inputs=new ArrayList<FileParseDebugPreparedFlowInput>();
                for(var page:pages) {
                    var anchor=page.has("sourceAnchor")?page.path("sourceAnchor"):page.path("source");
                    Long sourceId=io.saasforge.common.id.InternalIdStrings.requirePositive(anchor.path("artifactId").asString());
                    if(!call.inputArtifactIds().contains(sourceId) || call.pageIndex()!=null && call.pageIndex()!=page.path("pageIndex").intValue())continue;
                    var reference=(Set.of("builtin.native-extract","structured-text.ai-extract").contains(call.extraction().processorCode()) && page.has("nativeText"))?page.path("nativeText"):page.path("source");
                    io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile file=null;
                    if(reference.has("debugTechnicalFileId")) {
                        Long id=io.saasforge.common.id.InternalIdStrings.requirePositive(reference.path("debugTechnicalFileId").asString());
                        file=repository.findTechnicalFile(current.run().scope(),current.run().runId(),current.item().runCaseId(),id).orElseThrow(FileParseDebugFlowPipeline::invalid);
                        require(file.digest().equals(reference.path("checksumSha256").asString()));
                    } else require(sourceId.toString().equals(reference.path("artifactId").asString()));
                    inputs.add(FileParseDebugPreparedFlowInput.select(execution,choice,artifact(current,sourceId),file,graph,proofs,retained));
                }
                require(result.putIfAbsent(choice,List.copyOf(inputs))==null);
            }
        }
        return Map.copyOf(result);
    }
    private FileParseDebugOutcome ordinary(Current current,State state,FileParseStageCode before,boolean finalSchema) {
        var stages=current.technical().stages().stream().filter(stage->stage.stageCode().ordinal()>state.after().ordinal() && (before==null || stage.stageCode().ordinal()<before.ordinal())).toList();
        var result=pure.projectStages(current.technical(),state.outcome().completeness(),state.outcome().candidates(),state.outcome().issues(),stages,finalSchema);
        var traces=new ArrayList<>(state.outcome().transformations());traces.addAll(result.transformations());
        return new FileParseDebugOutcome(result.completeness(),result.candidates(),result.issues(),traces,new FileParseGoldenComparator.Counts(pageCount(current),result.candidates().size()),state.outcome().diagnostics(),state.outcome().decisions());
    }
    private static JsonNode problems(JsonNode retained,List<FileParseDebugOutcome.Issue> issues) {
        var json=JsonContractSupport.strictMapper();var values=json.createArrayNode();retained.forEach(values::add);
        for(var issue:issues)if(java.util.stream.StreamSupport.stream(values.spliterator(),false).noneMatch(value->value.path("code").asString().equals(issue.code()) && value.path("path").asString().equals(issue.path())))
            values.add(json.valueToTree(Map.of("code",issue.code(),"path",issue.path(),"message",issue.message(),"blocking",issue.blocking())));
        return values;
    }
    private static int pageCount(Current current) {return Math.toIntExact(current.technical().roots().stream().flatMap(root->root.pageArtifactIds().stream()).distinct().mapToLong(id->current.metadata().source().media().stream().filter(value->value.artifactId().equals(id))
            .mapToLong(value->value.frames()==null?1:value.frames()).findFirst().orElse(1)).sum());}
    private static FileParseArtifact artifact(Current current,Long id) {return current.metadata().source().artifacts().stream().filter(value->value.artifactId().equals(id)).findFirst().orElseThrow(FileParseDebugFlowPipeline::invalid);}
    private static FileParseFlowOwner.DebugOwner owner(FileParseDebugExecution execution,FileParseDebugPlan side,FileParseDebugTechnicalPlan.Root root,FileParseStageCode stage) {
        return new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(execution.scope().tenantId(),execution.scope().sourceAppId()),execution.runId(),execution.runCaseId(),FileParseFlowOwner.Side.valueOf(side.side().name()),root.rootCode(),stage,
                FileParseDebugFlowHistory.purpose(FileParseDebugTechnicalPlan.parse(side).mode(),stage),null,side.digest(),null);
    }
    private static JsonNode reference(FileParseArtifact value) {return JsonContractSupport.strictMapper().valueToTree(Map.of("artifactId",value.artifactId().toString(),"checksumSha256",value.checksumSha256()));}
    private static boolean sameCandidate(FileParseDebugOutcome.Candidate left,FileParseDebugOutcome.Candidate right) {return Objects.equals(left.sourceGroupId(),right.sourceGroupId()) && left.sourceRefs().equals(right.sourceRefs()) && digest(left.value()).equals(digest(right.value()));}
    private static String digest(JsonNode value) {return CanonicalJson.sha256Hex(value);}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("DEBUG_FLOW_PIPELINE_CHANGED");}
}
