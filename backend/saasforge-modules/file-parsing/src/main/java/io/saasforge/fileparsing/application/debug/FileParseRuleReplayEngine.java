package io.saasforge.fileparsing.application.debug;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Draft202012;
import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection;
import io.saasforge.fileparsing.core.profile.FileParseSchemaValueNormalizer;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.transform.FileParseBuiltinNormalization;
import io.saasforge.fileparsing.core.transform.FileParseProjectionBounds;
import io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import io.saasforge.fileparsing.core.transform.TransformRules;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.ocr.domain.OcrProviderResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Internal bounded pure evaluation. Authorized worker use is exclusively through FileParseRuleReplayService. */
public final class FileParseRuleReplayEngine {
    private final FileParseProjectionTransformRegistry transforms;
    private final ObjectMapper json;
    public FileParseRuleReplayEngine(FileParseProjectionTransformRegistry transforms, ObjectMapper json) {
        this.transforms = transforms; this.json = io.saasforge.common.json.JsonContractSupport.strictCopy(json);
    }
    public static String implementationDigest() {
        return io.saasforge.common.crypto.Sha256Digests.framed(FileParseSavedOcrProjection.implementationDigest(),
                io.saasforge.fileparsing.core.transform.FileParseImplementationDigests.of(io.saasforge.fileparsing.core.layout.FileParseLayoutContentPolicy.class,
                        io.saasforge.fileparsing.core.quality.ExtractionQualityPolicy.class,io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.class),
                io.saasforge.fileparsing.core.transform.FileParseImplementationDigests.of(FileParseRuleReplayEngine.class,
                        io.saasforge.fileparsing.adapter.capability.FileParseNativeContent.class,
                        FileParseSchemaValueNormalizer.class, io.saasforge.common.json.JsonContractSupport.class));
    }
    public FileParseDebugOutcome evaluate(FileParseDebugTechnicalPlan plan, FileParseVerifiedDebugSource source,
            Function<Long, FileParseArtifactContent> authorizedReader) {
        return evaluate(plan,source,authorizedReader,true);
    }
    public FileParseDebugOutcome extract(FileParseDebugTechnicalPlan plan,FileParseVerifiedDebugSource source,Function<Long,FileParseArtifactContent> authorizedReader) {
        return evaluate(plan,source,authorizedReader,false);
    }
    private FileParseDebugOutcome evaluate(FileParseDebugTechnicalPlan plan,FileParseVerifiedDebugSource source,Function<Long,FileParseArtifactContent> authorizedReader,boolean project) {
        if (plan.mode() != Mode.RULE_REPLAY || !plan.sourceDigest().equals(source.sourceDigest())
                || !plan.implementationDigest().equals(implementationDigest())) throw invalid("PLAN_CHANGED");
        var saved = new FileParseSavedOcrProjection(json, new io.saasforge.fileparsing.core.layout.LayoutDiagnostics.Session());
        var candidates = new ArrayList<FileParseDebugOutcome.Candidate>();
        var diagnosticEvidence = new ArrayList<JsonNode>();
        var decisions = new ArrayList<FileParseDebugOutcome.Decision>();
        var issues = new ArrayList<FileParseDebugOutcome.Issue>();
        var traces = new ArrayList<FileParseTransformEngine.Trace>();
        long[] bytes = {0};
        var cache = new LinkedHashMap<Long,JsonNode>();
        Function<Long,JsonNode> read = id -> {
            if (cache.containsKey(id)) return cache.get(id).deepCopy();
            var artifact = artifact(source,id);
            if (artifact.sizeBytes() > plan.limits().maximumBytes() - bytes[0]) throw invalid("INPUT_BUDGET_EXCEEDED");
            var content = authorizedReader.apply(id);
            if (content == null || !content.fileCode().equals(artifact.fileCode()) || !content.checksumSha256().equals(artifact.checksumSha256())
                    || content.bytes().length != artifact.sizeBytes()
                    || !io.saasforge.common.crypto.Sha256Digests.bytes(content.bytes()).equals(artifact.checksumSha256())) throw invalid("SOURCE_BYTES_CHANGED");
            bytes[0] = Math.addExact(bytes[0],content.bytes().length);
            if (bytes[0] > plan.limits().maximumBytes()) throw invalid("INPUT_BUDGET_EXCEEDED");
            var value = artifact.artifactRole() == FileParseArtifactRole.NATIVE_TEXT
                    ? io.saasforge.fileparsing.adapter.capability.FileParseNativeContent.candidate(artifact.contentType(),content.bytes())
                    : json.readTree(content.bytes());
            FileParseProjectionBounds.requireContent(value,plan.limits()); cache.put(id,value); return value.deepCopy();
        };
        for (var root : plan.roots()) {
            var sourceRoot = source.roots().stream().filter(value -> value.unitId().equals(root.sourceUnitId())
                    && value.selection().rootCode().equals(root.rootCode())).findFirst().orElseThrow(() -> invalid("ROOT_CHANGED"));
            if (!root.pageArtifactIds().equals(sourceRoot.selection().pageArtifactIds()) || root.replayInputs().isEmpty()) throw invalid("ROOT_CHANGED");
            boolean selected = false;
            for (var call : root.calls()) {
                var callIssues = new ArrayList<FileParseDebugOutcome.Issue>();
                var contentProblems = new ArrayList<io.saasforge.fileparsing.core.quality.FileParseContentProblem>();
                boolean hardFailure = false;
                String extract = call.extraction().processorCode();
                boolean layout = extract.equals("document.layout-extract");
                var pages = new ArrayList<JsonNode>();
                var evidence = json.createArrayNode();
                var inputs = root.replayInputs().stream().filter(input -> eligible(sourceRoot,input,extract)).toList();
                if (inputs.isEmpty() || root.pageArtifactIds().stream().anyMatch(id -> inputs.stream().noneMatch(input ->
                        input.artifactId().equals(id) || input.sourceArtifactIds().contains(id)))) throw invalid("REPLAY_CALL_INPUT_MISSING");
                var refs = inputs.stream().flatMap(input -> input.sourceArtifactIds().stream()).distinct().map(id -> "artifact:" + id).toList();
                for (var input : inputs) {
                    if (sourceRoot.replayInputs().stream().noneMatch(value -> value.artifactId().equals(input.artifactId())
                            && java.util.Objects.equals(value.producerUnitId(),input.producerUnitId()) && value.sourceArtifactIds().equals(input.sourceArtifactIds()))
                            || artifact(source,input.artifactId()).artifactRole() != input.role()) throw invalid("INPUT_CHANGED");
                    var value = read.apply(input.artifactId());
                    if (input.role() == FileParseArtifactRole.OCR_RAW) {
                        if (!layout && !extract.equals("document.ocr-extract")) throw invalid("REPLAY_EXTRACT_INPUT_INCOMPATIBLE");
                        Long direct;
                        try { direct=Long.valueOf(java.util.Objects.toString(artifact(source,input.artifactId()).safeSummary().get("sourceArtifactId"),"")); }
                        catch (NumberFormatException invalid) { throw invalid("OCR_SOURCE_COVERAGE"); }
                        if (!input.sourceArtifactIds().contains(direct)) throw invalid("OCR_SOURCE_COVERAGE");
                        var raw = json.treeToValue(value,OcrProviderResult.class);
                        var page = artifact(source,direct);
                        if (layout) {
                            var result = saved.layout(raw,page,input.artifactId(),json.valueToTree(call.extraction().safeParameters()).path("layoutRules"));
                            pages.add(result.value()); result.evidence().forEach(item -> evidence.add(json.valueToTree(item)));
                            var diagnostic = json.valueToTree(result.diagnostics());
                            ((tools.jackson.databind.node.ObjectNode)diagnostic).put("rootCode",root.rootCode()).put("location",call.location());
                            diagnosticEvidence.add(diagnostic);
                            if (result.issues().stream().anyMatch(io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.Issue::blocking)) {
                                var classified = io.saasforge.fileparsing.core.layout.FileParseLayoutContentPolicy.classify(raw,result.issues(),json);
                                if (classified.isEmpty()) hardFailure = true;
                                else contentProblems.addAll(classified.get());
                            }
                            result.issues().forEach(issue -> callIssues.add(new FileParseDebugOutcome.Issue(root.rootCode(),issue.code(),issue.target(),issue.message(),issue.blocking())));
                        } else pages.add(saved.nativePage(raw,page,input.artifactId()));
                    } else if (Set.of(FileParseArtifactRole.AI_RAW,FileParseArtifactRole.EXTRACTED_JSON).contains(input.role())) {
                        if (layout || extract.equals("document.ocr-extract")) throw invalid("REPLAY_RAW_REQUIRED");
                        String producer = producer(sourceRoot,input);
                        if (!Set.of("builtin.document-multimodal-ai-extract-v1","builtin.native-extract","structured-text.ai-extract")
                                .contains(producer)) throw invalid("SAVED_EXTRACT_UNSUPPORTED");
                        if (!extract.equals(producer)) throw invalid("REPLAY_EXTRACT_INPUT_INCOMPATIBLE");
                        if (inputs.size() != 1) throw invalid("STRUCTURED_REPLAY_REQUIRES_ONE_SNAPSHOT");
                        JsonNode structured = input.role() == FileParseArtifactRole.AI_RAW ? value.path("output") : value;
                        if (!structured.isObject()) throw invalid("STRUCTURED_SOURCE_INVALID");
                        if (!producer.equals("builtin.native-extract"))
                            structured = FileParseSchemaValueNormalizer.normalize(structured,call.outputSchema());
                        pages.add(structured);
                        evidence.addObject().put("artifactId",input.artifactId().toString()).put("producerUnitId",input.producerUnitId().toString())
                                .set("sourceRefs",json.valueToTree(input.sourceArtifactIds()));
                    } else if (input.role() == FileParseArtifactRole.NATIVE_TEXT && extract.equals("builtin.native-extract")) {
                        var document = (tools.jackson.databind.node.ObjectNode) value.deepCopy();
                        document.putArray("sourceReferences").addObject().put("artifactId",input.artifactId().toString())
                                .put("checksumSha256",artifact(source,input.artifactId()).checksumSha256());
                        pages.add(document);
                        evidence.addObject().put("artifactId",input.artifactId().toString()).set("sourceRefs",json.valueToTree(input.sourceArtifactIds()));
                    } else throw invalid("REPLAY_DATA_UNSUPPORTED");
                }
                JsonNode grouped;
                if (inputs.stream().allMatch(input -> input.role()==FileParseArtifactRole.NATIVE_TEXT) && pages.size()>1)
                    grouped=json.createObjectNode().set("documents",json.valueToTree(pages));
                else grouped=saved.group(pages,layout);
                var candidate = new FileParseDebugOutcome.Candidate(root.rootCode(),root.sourceGroupId(),refs,grouped,evidence);
                if (call.strategy() != null) {
                    if (callIssues.stream().anyMatch(FileParseDebugOutcome.Issue::blocking)) {
                        if (!hardFailure && !contentProblems.isEmpty() && contentProblems.stream().allMatch(problem -> call.strategy().onContentFailure().contains(problem.reason()))) {
                            decisions.add(new FileParseDebugOutcome.Decision(root.rootCode(),call.location(),List.of(call.location()),call.strategy().code(),"CONTENT_FAILURE",blockingCode(callIssues)));
                            issues.add(new FileParseDebugOutcome.Issue(root.rootCode(),"STRATEGY_CONTENT_FALLBACK",call.location(),
                                    json.writeValueAsString(contentProblems),false));
                            continue;
                        }
                        decisions.add(new FileParseDebugOutcome.Decision(root.rootCode(),call.location(),List.of(call.location()),call.strategy().code(),"HARD_ERROR",blockingCode(callIssues)));
                        issues.addAll(callIssues);
                        break;
                    }
                    var decision = call.strategy().quality().evaluate(grouped);
                    if (!decision.accepted()) {
                        decisions.add(new FileParseDebugOutcome.Decision(root.rootCode(),call.location(),List.of(call.location()),call.strategy().code(),"LOW_QUALITY","STRATEGY_QUALITY_REJECTED"));
                        issues.add(new FileParseDebugOutcome.Issue(root.rootCode(),"STRATEGY_QUALITY_REJECTED",call.location(),
                                String.join(",",decision.reasons()),false));
                        continue;
                    }
                }
                issues.addAll(callIssues);
                candidates.add(candidate);
                decisions.add(new FileParseDebugOutcome.Decision(root.rootCode(),call.location(),List.of(call.location()),call.strategy()==null?null:call.strategy().code(),
                        callIssues.stream().anyMatch(FileParseDebugOutcome.Issue::blocking)?"HARD_ERROR":"SELECTED",blockingCode(callIssues)));
                selected = true;
                budget(candidates,issues,traces,plan.limits());
                break;
            }
            if (!selected && issues.stream().noneMatch(issue -> issue.rootCode().equals(root.rootCode()) && issue.blocking()))
                issues.add(new FileParseDebugOutcome.Issue(root.rootCode(),"EXTRACTION_QUALITY_REJECTED","","No saved strategy satisfied the frozen policy",true));
        }
        var extracted=new FileParseDebugOutcome(source.completeness(),candidates,issues,List.of(),new FileParseGoldenComparator.Counts(
                (int)plan.roots().stream().flatMap(root->root.pageArtifactIds().stream()).distinct().count(),candidates.size()));
        var outcome=(project?project(plan,source.completeness(),candidates,issues):extracted).withDiagnostics(diagnosticEvidence,decisions);
        FileParseProjectionBounds.requireEnvelope(outcome.toJson(),plan.limits()); return outcome;
    }
    /** Shared bounded pure post-extraction pipeline. Does not authorize execution or publish artifacts. */
    public FileParseDebugOutcome project(FileParseDebugTechnicalPlan plan, String completeness,
            List<FileParseDebugOutcome.Candidate> extracted, List<FileParseDebugOutcome.Issue> extractionIssues) {
        return projectStages(plan,completeness,extracted,extractionIssues,plan.stages(),true);
    }
    /** A bounded ordered subset of the actual frozen pure stages; Flow stages require their own proven frontier. */
    public FileParseDebugOutcome projectStages(FileParseDebugTechnicalPlan plan,String completeness,List<FileParseDebugOutcome.Candidate> extracted,
            List<FileParseDebugOutcome.Issue> extractionIssues,List<io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition> stages,boolean validateOutput) {
        int last=-1;
        for(var stage:stages) {
            int selected=-1;
            for(int index=last+1;index<plan.stages().size();index++)if(CanonicalJson.sha256Hex(json.valueToTree(plan.stages().get(index))).equals(CanonicalJson.sha256Hex(json.valueToTree(stage)))) {selected=index;break;}
            if(selected<0 || stage.frozenFlow()!=null || !FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode()) && stage.stageCode()!=FileParseStageCode.NORMALIZE)
                throw invalid("PURE_STAGE_FRONTIER_CHANGED");
            last=selected;
        }
        var candidates = new ArrayList<>(extracted);
        var issues = new ArrayList<>(extractionIssues);
        var traces = new ArrayList<FileParseTransformEngine.Trace>();
        budget(candidates,issues,traces,plan.limits());
        for (var stage : stages) {
            var next = new ArrayList<FileParseDebugOutcome.Candidate>();
            if (stage.stageCode() == FileParseStageCode.NORMALIZE) {
                for (var candidate : candidates) next.add(new FileParseDebugOutcome.Candidate(candidate.rootCode(),candidate.sourceGroupId(),
                        candidate.sourceRefs(),FileParseBuiltinNormalization.normalize(candidate.value()),candidate.evidence()));
            } else if (stage.stageCode() == FileParseStageCode.AGGREGATE) {
                var groups = new LinkedHashMap<Long,List<FileParseDebugOutcome.Candidate>>();
                candidates.forEach(candidate -> groups.computeIfAbsent(candidate.sourceGroupId(),key -> new ArrayList<>()).add(candidate));
                for (var group : groups.entrySet()) {
                    var values = group.getValue().stream().sorted(java.util.Comparator.comparing(FileParseDebugOutcome.Candidate::rootCode)).toList();
                    var inputs = new ArrayList<FileParseProjectionInput.Candidate>();
                    var rules = json.valueToTree(stage.safeParameters()).path("rules");
                    var allEvidence = json.createArrayNode();
                    for (var candidate : values) {
                        JsonNode value = candidate.value();
                        if (rules.has("collectAt")) {
                            var wrapper = json.createObjectNode();
                            TransformRules.set(wrapper,rules.path("collectAt").asText(),json.createArrayNode().add(value)); value = wrapper;
                        }
                        inputs.add(new FileParseProjectionInput.Candidate(candidate.rootCode(),candidate.sourceRefs(),value));
                        candidate.evidence().forEach(allEvidence::add);
                    }
                    var result = transforms.execute(stage,new FileParseProjectionInput(inputs,json.valueToTree(stage.safeParameters()),List.of()));
                    String root = "group:" + group.getKey();
                    addResult(root,result,issues,traces);
                    next.add(new FileParseDebugOutcome.Candidate(root,group.getKey(),values.stream().flatMap(value -> value.sourceRefs().stream()).distinct().toList(),result.value(),allEvidence));
                }
            } else {
                for (var candidate : candidates) {
                    var input = new FileParseProjectionInput(List.of(new FileParseProjectionInput.Candidate(candidate.rootCode(),candidate.sourceRefs(),candidate.value())),
                            json.valueToTree(stage.safeParameters()),List.of());
                    var result = transforms.execute(stage,input); addResult(candidate.rootCode(),result,issues,traces);
                    next.add(new FileParseDebugOutcome.Candidate(candidate.rootCode(),candidate.sourceGroupId(),candidate.sourceRefs(),result.value(),candidate.evidence()));
                }
            }
            candidates = next; budget(candidates,issues,traces,plan.limits());
        }
        var schema = SchemaRegistry.withDialect(Draft202012.getInstance()).getSchema(plan.outputSchema());
        if(validateOutput)for (var candidate : candidates) for (var error : schema.validate(candidate.value())) {
            issues.add(new FileParseDebugOutcome.Issue(candidate.rootCode(),"OUTPUT_SCHEMA_INVALID","",error.toString(),true));
            budget(candidates,issues,traces,plan.limits());
        }
        int pages = (int) plan.roots().stream().flatMap(root -> root.pageArtifactIds().stream()).distinct().count();
        var outcome = new FileParseDebugOutcome(completeness,candidates,issues,traces,new FileParseGoldenComparator.Counts(pages,candidates.size()));
        FileParseProjectionBounds.requireEnvelope(outcome.toJson(),plan.limits()); return outcome;
    }
    private boolean eligible(FileParseVerifiedDebugSource.Root source,FileParseDebugTechnicalPlan.Input input,String extract) {
        if (input.role() == FileParseArtifactRole.OCR_RAW) return extract.equals("document.ocr-extract") || extract.equals("document.layout-extract");
        if (input.role() == FileParseArtifactRole.NATIVE_TEXT) return extract.equals("builtin.native-extract");
        if (input.role() == FileParseArtifactRole.EXTRACTED_JSON || input.role() == FileParseArtifactRole.AI_RAW) {
            if (extract.equals("document.ocr-extract") || extract.equals("document.layout-extract")) return false;
            return producer(source,input).equals(extract);
        }
        return false;
    }
    private String producer(FileParseVerifiedDebugSource.Root root,FileParseDebugTechnicalPlan.Input input) {
        var actual = root.replayInputs().stream().filter(value -> value.artifactId().equals(input.artifactId())).findFirst().orElseThrow();
        var producer = actual.producerPlan();
        if (producer == null) {
            if (!java.util.Objects.equals(actual.producerUnitId(),root.unitId())) throw invalid("SAVED_PRODUCER_PLAN_REQUIRED");
            producer = root.plan();
        }
        if (producer.kind() == io.saasforge.fileparsing.core.flow.FileParseUnitKind.STRATEGY) {
            if (!java.util.Objects.equals(producer.parentUnitCode(),root.plan().unitCode())
                    || !producer.processorCode().equals(io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.ATTEMPT_PROCESSOR)
                    || !producer.processorVersion().equals("1")) throw invalid("SAVED_PRODUCER_PLAN_INVALID");
            var delegate = json.valueToTree(producer.parameters()).path("delegate");
            if (!delegate.path("processorVersion").asText().equals("1")) throw invalid("SAVED_EXTRACT_UNSUPPORTED");
            return delegate.path("processorCode").asText();
        }
        if (producer.kind() == io.saasforge.fileparsing.core.flow.FileParseUnitKind.REPAIR
                && (!java.util.Objects.equals(producer.parentUnitCode(),root.plan().unitCode()) || producer.repairSource() == null))
            throw invalid("SAVED_PRODUCER_PLAN_INVALID");
        if (!Set.of(io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT,
                io.saasforge.fileparsing.core.flow.FileParseUnitKind.REPAIR).contains(producer.kind()) || !producer.processorVersion().equals("1"))
            throw invalid("SAVED_EXTRACT_UNSUPPORTED");
        return producer.processorCode();
    }
    private void budget(List<FileParseDebugOutcome.Candidate> candidates, List<FileParseDebugOutcome.Issue> issues, List<FileParseTransformEngine.Trace> traces, FileParseProjectionDescriptor.Limits limits) {
        if (issues.size() > 10_000 || traces.size() > 10_000) throw invalid("EVIDENCE_BUDGET_EXCEEDED");
        FileParseProjectionBounds.requireEnvelope(json.valueToTree(List.of(candidates,issues,traces)),limits);
    }
    private static void addResult(String root,FileParseTransformEngine.Result result,List<FileParseDebugOutcome.Issue> issues,List<FileParseTransformEngine.Trace> traces) {
        traces.addAll(result.transformations()); result.problems().forEach(problem -> issues.add(new FileParseDebugOutcome.Issue(root,problem.code(),problem.path(),problem.message(),problem.blocking())));
    }
    private static FileParseArtifact artifact(FileParseVerifiedDebugSource source,Long id) {
        return source.artifacts().stream().filter(value -> value.artifactId().equals(id)).findFirst().orElseThrow(() -> invalid("ARTIFACT_MISSING"));
    }
    private static IllegalArgumentException invalid(String reason) { return new IllegalArgumentException("FILE_PARSE_DEBUG_" + reason); }
    private static String blockingCode(List<FileParseDebugOutcome.Issue> issues) {
        return issues.stream().filter(FileParseDebugOutcome.Issue::blocking).map(FileParseDebugOutcome.Issue::code).findFirst().orElse(null);
    }

}
