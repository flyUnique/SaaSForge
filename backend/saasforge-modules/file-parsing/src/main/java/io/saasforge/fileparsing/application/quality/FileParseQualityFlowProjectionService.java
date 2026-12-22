package io.saasforge.fileparsing.application.quality;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseProjectionFlowReplayer;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.PostQualityProjection;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseQualityExecutionFence;
import io.saasforge.fileparsing.core.toolflow.proof.ProjectionFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.TreeMap;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Scoped quality projection generation and independent final verification, backed by actual native facts. */
public final class FileParseQualityFlowProjectionService {
    public static final String PROOFS = "_fileParseProjectionFlowProofs";
    private final ObjectMapper mapper;
    private final PostQualityProjection projection;
    private final FileParseProjectionTransformRegistry transforms;
    private final FileParseFlowPublicationAdmission admission;
    private final FileParseProjectionFlowReplayer replayer;
    private final FileParseArtifactRepository artifacts;
    private final FileParseExecutionUnitRepository units;
    private final FileParseStageReceiptRepository receipts;
    private final AsyncJobRepository jobs;
    private final FileParseInitialFlowProjectionReader initial;
    private final io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner;
    public FileParseQualityFlowProjectionService(ObjectMapper mapper, FileParseProjectionTransformRegistry transforms,
            FileParseFlowPublicationAdmission admission, FileParseProjectionFlowReplayer replayer, FileParseFlowProofVerifier verifier,
            FileParseArtifactRepository artifacts, FileParseExecutionUnitRepository units, FileParseStageReceiptRepository receipts, AsyncJobRepository jobs) {
        this(mapper, transforms, admission, replayer, verifier, artifacts, units, receipts, jobs, null);
    }
    public FileParseQualityFlowProjectionService(ObjectMapper mapper, FileParseProjectionTransformRegistry transforms,
            FileParseFlowPublicationAdmission admission, FileParseProjectionFlowReplayer replayer, FileParseFlowProofVerifier verifier,
            FileParseArtifactRepository artifacts, FileParseExecutionUnitRepository units, FileParseStageReceiptRepository receipts, AsyncJobRepository jobs,
            io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner planner) {
        this.planner = planner;
        this.mapper = Objects.requireNonNull(mapper); this.transforms = Objects.requireNonNull(transforms);
        this.admission = Objects.requireNonNull(admission); this.replayer = Objects.requireNonNull(replayer);
        this.artifacts = Objects.requireNonNull(artifacts); this.units = Objects.requireNonNull(units);
        this.receipts = Objects.requireNonNull(receipts); this.jobs = Objects.requireNonNull(jobs);
        projection = new PostQualityProjection(mapper, transforms);
        initial = new FileParseInitialFlowProjectionReader(receipts, Objects.requireNonNull(verifier), mapper);
    }
    public PostQualityProjection.Result generate(FileParseProcessorContext context, FileParseProfileVersion root,
            Map<Long, FileParseProfileVersion> targets, Map<String, FileParseUnitSnapshot> roots, Map<String, FileParseUnitSnapshot> selected) {
        var scope = new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId());
        var request = context.requireWorkspace().request();
        require(context.stageCode() == FileParseStageCode.BUSINESS_MATCH && context.stageReceiptId() != null);
        var matching = receipts.findByRequestId(scope.tenantId(), scope.sourceAppId(), scope.requestId()).stream()
                .filter(value -> context.stageReceiptId().equals(value.receiptId())).toList();
        require(matching.size() == 1); var receipt = matching.getFirst();
        require(List.of(FileParseStageReceiptStatus.PREPARED, FileParseStageReceiptStatus.DEFERRED,
                FileParseStageReceiptStatus.WAITING_NODES).contains(receipt.status()));
        require(receipt.requestGeneration() == request.versionNo());
        var job = jobs.findById(scope.tenantId(), scope.sourceAppId(), receipt.asyncJobId()).orElseThrow(FileParseQualityFlowProjectionService::invalid);
        var capturedJob = LongValueContract.positiveString(Objects.toString(context.safeInputs().get("asyncJobId"), null), "quality async Job");
        Object capturedAttempt = context.safeInputs().get("stageAttempt");
        require(capturedAttempt instanceof Number && ((Number) capturedAttempt).doubleValue() == job.attempts()
                && capturedJob.equals(job.jobId()) && job.jobId().equals(receipt.asyncJobId()) && job.jobId().equals(request.asyncJobId())
                && io.saasforge.fileparsing.application.scheduling.FileParseExecutionDeadline.matches(request, job)
                && job.status() == AsyncJobStatus.RUNNING && job.cancellationRequestedAt() == null && job.timeoutAt() != null);
        var fence = new FileParseQualityExecutionFence(job.jobId(), job.attempts(), receipt.requestGeneration(), job.timeoutAt());
        return project(scope, request, receipt, root, targets, roots, selected, fence, null);
    }
    public PostQualityProjection.Result verify(FileParseExecutionScope scope, FileParseRequestSnapshot request, FileParseStageReceiptSnapshot receipt,
            FileParseProfileVersion root, Map<Long, FileParseProfileVersion> targets, Map<String, FileParseUnitSnapshot> roots,
            Map<String, FileParseUnitSnapshot> selected, JsonNode proofs) {
        require(receipt.status() == FileParseStageReceiptStatus.SUCCEEDED);
        require(proofs.isArray() && proofs.size() <= 600);
        return project(scope, request, receipt, root, targets, roots, selected, null, proofs);
    }
    /** Ordinary pipelines without repair still prove their initial Flow stages, without fabricating BUSINESS_MATCH ownership. */
    public PostQualityProjection.Result verifyInitial(FileParseExecutionScope scope, FileParseRequestSnapshot request, FileParseProfileVersion root,
            Map<Long, FileParseProfileVersion> targets, Map<String, FileParseUnitSnapshot> selected) {
        require(scope.equals(new FileParseExecutionScope(request.tenantId(), request.sourceAppId(), request.requestId()))
                && scope.sourceAppId().equals(root.appId()) && root.profileVersionId().equals(request.profileVersionId()));
        for (var entry : selected.entrySet()) {
            require(entry.getValue().plan().kind() == FileParseUnitKind.ROOT && entry.getKey().equals(entry.getValue().plan().unitCode()));
            persisted(scope, entry.getValue(), request.versionNo());
        }
        var originalFlows = initial.session(scope, request, root);
        return projection.projectInitial(root, targets, selected, input -> {
            var target = targets.get(input.groupId());
            admission.verifyStage(target.stageConfig().contains(input.stage()) ? target : root, input.stage());
            var accepted = originalFlows.read(input.stage().stageCode(), frame(scope, input));
            return new FileParseQualityFlowProjection.Output(accepted.frame(), mapper.valueToTree(Map.of("version", 1, "purpose", "DURABLE_FLOW",
                    "groupId", input.groupId().toString(), "stage", input.stage().stageCode().name(), "proof", accepted.reference())));
        }, new FileParseInitialNormalizationSources(scope,request,root,originalFlows,input -> frame(scope,input),mapper));
    }
    public Standalone verifyStandalone(FileParseExecutionScope scope, FileParseRequestSnapshot request, FileParseProfileVersion root,
            FileParseProfileVersion target, io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition stage,
            Long groupId, JsonNode incoming, List<JsonNode> retainedExecutions) {
        require(groupId != null && scope.sourceAppId().equals(target.appId()));
        admission.verifyStage(target.stageConfig().contains(stage) ? target : root, stage);
        var verified = initial.readVerified(scope, request, root, stage.stageCode(), groupId);
        var input = FileParseInitialFlowProjectionReader.group(verified.input(), groupId.toString());
        var output = FileParseInitialFlowProjectionReader.group(verified.result().value(), groupId.toString());
        var schema = new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(
                io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema.projection());
        schema.validateValue(input); schema.validateValue(output);
        String rootCode = "group-" + groupId;
        require(input.path("source").path("rootCodes").size() == 1 && rootCode.equals(input.path("source").path("rootCodes").get(0).asString())
                && input.path("candidates").size() == 1 && rootCode.equals(input.path("candidates").get(0).path("rootCode").asString())
                && digest(input.path("source")).equals(digest(output.path("source"))) && output.path("candidates").size() == 1
                && rootCode.equals(output.path("candidates").get(0).path("rootCode").asString()));
        if (incoming != null) require(digest(incoming).equals(digest(input.path("candidates").get(0).path("value"))));
        var sourceRefs = sourceReferences(scope,input.path("source"));
        Set<String> originalRefs = null;
        for (var frame : List.of(input, output)) {
            var candidateRefs = new LinkedHashSet<String>();
            for (var ref : frame.path("candidates").get(0).path("sourceRefs")) require(candidateRefs.add(ref.asString()) && sourceRefs.contains(ref.asString()));
            require(!candidateRefs.isEmpty());
            if (originalRefs == null) originalRefs = candidateRefs; else require(originalRefs.equals(candidateRefs));
            for (var problem : frame.path("retainedProblems")) {
                var typed = JsonContractSupport.readContract(problem, io.saasforge.fileparsing.core.transform.FileParseTransformEngine.Problem.class);
                require(!typed.blocking() && typed.repair() == null);
            }
        }
        for (String field : List.of("retainedProblems", "transformations", "executions")) {
            require(input.path(field).size() <= output.path(field).size());
            for (int index = 0; index < input.path(field).size(); index++) require(digest(input.path(field).get(index)).equals(digest(output.path(field).get(index))));
        }
        require(input.path("executions").size() == retainedExecutions.size());
        for (int index = 0; index < retainedExecutions.size(); index++) require(digest(retainedExecutions.get(index)).equals(digest(input.path("executions").get(index))));
        require(output.path("executions").size() >= retainedExecutions.size());
        var executions = new ArrayList<JsonNode>();
        for (int index = 0; index < output.path("executions").size(); index++) {
            var fact = output.path("executions").get(index);
            require(fact.path("roots").isArray() && fact.path("roots").size() == 1 && rootCode.equals(fact.path("roots").get(0).asString()));
            if (index < retainedExecutions.size()) require(digest(retainedExecutions.get(index)).equals(digest(fact)));
            executions.add(fact.deepCopy());
        }
        return new Standalone(output.path("candidates").get(0).path("value"), executions);
    }
    public Standalone verifyStandaloneNormalization(FileParseExecutionScope scope,FileParseRequestSnapshot request,FileParseProfileVersion root,
            FileParseProfileVersion target,io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition stage,
            Long groupId,JsonNode incoming,List<JsonNode> retainedExecutions) {
        require(groupId!=null && scope.sourceAppId().equals(target.appId()) && stage.stageCode()==FileParseStageCode.NORMALIZE
                && stage.frozenFlow()!=null && io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(stage));
        admission.verifyStage(target.stageConfig().contains(stage)?target:root,stage);
        var verified=initial.readVerified(scope,request,root,FileParseStageCode.NORMALIZE,groupId);
        require(verified.proof().planDigest().equals(stage.frozenFlow().plan().digest()));
        var input=FileParseInitialFlowProjectionReader.group(verified.input(),groupId.toString());
        var output=FileParseInitialFlowProjectionReader.group(verified.result().value(),groupId.toString());
        var values=io.saasforge.fileparsing.core.quality.FileParseNormalizationFrames.values(input,output,mapper);String code="group-"+groupId;
        require(values.size()==1 && values.getFirst().rootCode().equals(code) && input.at("/source/rootCodes").size()==1
                && input.at("/source/rootCodes/0").asString().equals(code) && incoming!=null
                && digest(incoming).equals(digest(input.at("/candidates/0/value"))));
        var refs=sourceReferences(scope,input.path("source"));
        require(!values.getFirst().sourceRefs().isEmpty() && new java.util.HashSet<>(values.getFirst().sourceRefs()).size()==values.getFirst().sourceRefs().size()
                && refs.containsAll(values.getFirst().sourceRefs()));
        // Original Stage facts stay in the ordinary receipt payload, outside the normalization candidate frame.
        require(input.path("retainedProblems").isEmpty() && input.path("transformations").isEmpty() && input.path("executions").isEmpty());
        return new Standalone(values.getFirst().value(),retainedExecutions);
    }
    private Set<String> sourceReferences(FileParseExecutionScope scope,JsonNode source) {
        var sourceRefs=new LinkedHashSet<String>();
        for(var ref:source.path("artifacts")) {
            var id=LongValueContract.positiveString(ref.path("artifactId").asString(),"projection source artifact");
            var actual=artifacts.findById(scope.tenantId(),scope.sourceAppId(),scope.requestId(),id).orElseThrow(FileParseQualityFlowProjectionService::invalid);
            require(scope.tenantId().equals(actual.tenantId()) && scope.sourceAppId().equals(actual.sourceAppId()) && scope.requestId().equals(actual.requestId())
                    && id.equals(actual.artifactId()) && actual.checksumSha256().equals(ref.path("checksumSha256").asString()) && sourceRefs.add("artifact:"+id));
        }
        require(!sourceRefs.isEmpty());return Set.copyOf(sourceRefs);
    }
    public record Standalone(JsonNode candidate, List<JsonNode> executions) {
        public Standalone { candidate = candidate.deepCopy(); executions = executions.stream().map(JsonNode::deepCopy).toList(); }
        @Override public JsonNode candidate() { return candidate.deepCopy(); }
        @Override public List<JsonNode> executions() { return executions.stream().map(JsonNode::deepCopy).toList(); }
    }
    private PostQualityProjection.Result project(FileParseExecutionScope scope, FileParseRequestSnapshot request, FileParseStageReceiptSnapshot receipt,
            FileParseProfileVersion root, Map<Long, FileParseProfileVersion> targets, Map<String, FileParseUnitSnapshot> roots,
            Map<String, FileParseUnitSnapshot> selected, FileParseQualityExecutionFence fence, JsonNode accepted) {
        require(scope.equals(new FileParseExecutionScope(request.tenantId(), request.sourceAppId(), request.requestId()))
                && scope.tenantId().equals(receipt.tenantId()) && scope.sourceAppId().equals(receipt.sourceAppId())
                && scope.requestId().equals(receipt.requestId()) && scope.sourceAppId().equals(root.appId())
                && root.profileVersionId().equals(request.profileVersionId()) && receipt.requestGeneration() <= request.versionNo()
                && receipt.stageCode() == FileParseStageCode.BUSINESS_MATCH && receipt.executionTarget() == FileParseExecutionTarget.IN_PROCESS
                && roots.keySet().equals(selected.keySet()) && !roots.isEmpty());
        var owner = new FileParseFlowOwner.StageOwner(new FileParseFlowScope(scope.tenantId(), scope.sourceAppId()), scope.requestId(), FileParseStageCode.BUSINESS_MATCH);
        var selections = new LinkedHashMap<String, ProjectionFlowProof.Selection>();
        var rounds = new LinkedHashMap<String, Integer>();
        for (var entry : new TreeMap<>(selected).entrySet()) {
            var original = roots.get(entry.getKey()); var actual = entry.getValue();
            require(original.plan().kind() == FileParseUnitKind.ROOT && original.plan().unitCode().equals(entry.getKey()));
            persisted(scope, original, receipt.requestGeneration()); persisted(scope, actual, receipt.requestGeneration());
            var target = targets.get(original.plan().groupId());
            require(target != null && scope.sourceAppId().equals(target.appId()) && target.profileVersionId().equals(actual.plan().profileVersionId())
                    && target.businessHandlerCode().equals(actual.plan().businessHandlerCode()));
            int round = -1;
            if (!actual.unitId().equals(original.unitId())) {
                require(actual.plan().kind() == FileParseUnitKind.REPAIR && entry.getKey().equals(actual.plan().parentUnitCode())
                        && actual.plan().groupId().equals(original.plan().groupId()) && actual.plan().profileVersionId().equals(original.plan().profileVersionId())
                        && actual.plan().repairSource().parentGeneration() == original.generation() && actual.parentAttempt() != null
                        && actual.parentAttempt() == original.attempt() && actual.plan().repairSource().parentAttempt() == original.attempt()
                        && actual.plan().repairSource().parentResultDigest().equals(original.resultDigest()));
                var policies = PostQualityConfiguration.parse(PostQualityConfiguration.matchParameters(target, root), mapper);
                for (int index = 0; index < policies.size(); index++) {
                    var policy = policies.get(index);
                    var base = io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.originalRepair(original, policy, mapper);
                    if (!base.unitCode().equals(actual.plan().unitCode())) continue;
                    require(policy.inputRecipe() == null || planner != null);
                    var expected = planner == null ? base : planner.repair(original, policy, null);
                    if (digest(mapper.valueToTree(expected)).equals(digest(mapper.valueToTree(actual.plan())))) { round = index; break; }
                }
                require(round >= 0);
            } else require(actual.plan().kind() == FileParseUnitKind.ROOT && actual.plan().equals(original.plan()));
            selections.put(entry.getKey(), new ProjectionFlowProof.Selection(original.unitId(), actual.unitId(), actual.generation(), actual.attempt(), actual.resultDigest()));
            rounds.put(entry.getKey(), round);
        }
        var expectedProofs = new LinkedHashMap<String, JsonNode>();
        if (accepted != null) for (var proof : accepted) {
            keys(proof, Set.of("version", "purpose", "groupId", "stage", "proof"));
            require(proof.path("version").isIntegralNumber() && proof.path("version").bigIntegerValue().equals(java.math.BigInteger.ONE));
            String key = proof.path("groupId").asString() + ":" + proof.path("stage").asString();
            require(expectedProofs.putIfAbsent(key, proof) == null);
        }
        var originalFlows = initial.session(scope, request, root);
        var result = projection.projectWithRoots(root, targets, selected, roots, input -> {
            var profile = targets.get(input.groupId());
            // The complete effective target stage is recompiled against current trusted dependencies.
            var source = profile.stageConfig().contains(input.stage()) ? profile : root;
            var plan = admission.verifyStage(source, input.stage());
            var frame = frame(scope, input);
            int round = input.selected().keySet().stream().mapToInt(rounds::get).max().orElse(-1);
            var saved = expectedProofs.remove(input.groupId() + ":" + input.stage().stageCode().name());
            if (accepted != null) require(saved != null);
            JsonNode proof; JsonNode output; String purpose;
            if (round < 0) {
                purpose = "DURABLE_FLOW";
                var original = originalFlows.read(input.stage().stageCode(), frame);
                output = original.frame(); proof = original.reference();
            } else {
                purpose = "PURE_REPLAY";
                var policy = PostQualityConfiguration.parse(PostQualityConfiguration.matchParameters(profile, root), mapper).get(round);
                var references = input.selected().keySet().stream().sorted().map(selections::get).toList();
                var selection = new VerifiedQualitySelection(owner, receipt.receiptId(), policy.code(), references,
                        mapper.createObjectNode().set("projection", frame), fence);
                ProjectionFlowProof projected;
                if (saved == null) projected = replayer.replay(selection, List.of(plan));
                else {
                    require(purpose.equals(saved.path("purpose").asString()));
                    projected = replayer.verify(selection, List.of(plan), JsonContractSupport.readContract(saved.path("proof"), ProjectionFlowProof.class));
                }
                proof = mapper.valueToTree(projected); output = projected.value().path("projection");
            }
            var envelope = mapper.valueToTree(Map.of("version", 1, "purpose", purpose, "groupId", input.groupId().toString(),
                    "stage", input.stage().stageCode().name(), "proof", proof));
            if (saved != null) require(digest(envelope).equals(digest(saved)));
            return new FileParseQualityFlowProjection.Output(output, envelope);
        });
        require(expectedProofs.isEmpty());
        return result;
    }
    private JsonNode frame(FileParseExecutionScope scope, FileParseQualityFlowProjection.Input input) {
        return new io.saasforge.fileparsing.application.toolflow.stage.FileParseProjectionFrames(mapper,artifacts).build(scope,input);
    }
    private void persisted(FileParseExecutionScope scope, FileParseUnitSnapshot supplied, long generation) {
        var actual = units.findByUnitCode(scope, supplied.plan().unitCode()).orElseThrow(FileParseQualityFlowProjectionService::invalid);
        require(scope.equals(supplied.scope()) && digest(mapper.valueToTree(actual)).equals(digest(mapper.valueToTree(supplied))) && supplied.state() == FileParseUnitSnapshot.State.SUCCEEDED
                && supplied.generation() <= generation && supplied.attempt() > 0 && supplied.resultDigest().equals(digest(supplied.result())));
    }
    private static void keys(JsonNode value, Set<String> expected) { require(value.isObject() && new java.util.HashSet<>(value.propertyNames()).equals(expected)); }
    public static boolean requiredInitial(FileParseProfileVersion root,Map<Long,FileParseProfileVersion> targets,FileParseProjectionTransformRegistry transforms) {
        return root.stageConfig().stream().anyMatch(stage->!stage.skipped() && stage.stageCode()==FileParseStageCode.NORMALIZE) || required(root,targets,transforms);
    }
    public static boolean required(FileParseProfileVersion root, Map<Long, FileParseProfileVersion> targets,
            FileParseProjectionTransformRegistry transforms) {
        return root.stageConfig().stream().filter(stage -> !stage.skipped() && FileParseProjectionTransformRegistry.STAGES.contains(stage.stageCode()))
                .anyMatch(stage -> targets.values().stream().anyMatch(target ->
                        io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts.isHost(transforms.effectiveStage(stage, target))));
    }
    private static String digest(JsonNode value) { return CanonicalJson.sha256Hex(value); }
    private static void require(boolean condition) { if (!condition) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FLOW_QUALITY_SELECTION_OR_PROOF_INVALID"); }
}
