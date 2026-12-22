package io.saasforge.fileparsing.application.quality;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyResults;
import io.saasforge.fileparsing.core.quality.PostQualityConfiguration;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Completes native ROOT/REPAIR source proof before quality projection or machine-candidate acceptance. */
public final class FileParseFlowUnitProofVerifier {
    private final FileParseFlowPublicationAdmission admission;
    private final FileParseFlowProofVerifier proofs;
    private final FileParseToolRegistry tools;
    private final ObjectMapper mapper;
    public FileParseFlowUnitProofVerifier(FileParseFlowPublicationAdmission admission, FileParseFlowProofVerifier proofs,
            FileParseToolRegistry tools, ObjectMapper mapper) {
        this.admission = Objects.requireNonNull(admission); this.proofs = Objects.requireNonNull(proofs);
        this.tools = Objects.requireNonNull(tools); this.mapper = Objects.requireNonNull(mapper);
    }
    public void verifyRoot(FileParseExecutionScope scope, FileParseUnitSnapshot root, FileParseProfileVersion target, long maximumGeneration) {
        require(scope.sourceAppId().equals(target.appId()) && root.plan().kind() == FileParseUnitKind.ROOT
                && root.plan().profileVersionId().equals(target.profileVersionId()) && root.plan().businessHandlerCode().equals(target.businessHandlerCode()));
        var stages = target.stageConfig().stream().filter(stage -> !stage.skipped() && stage.stageCode() == FileParseStageCode.EXTRACT).toList();
        require(stages.size() == 1 && FileParseFlowHosts.isHost(stages.getFirst()));
        var owner = new FileParseFlowOwner.UnitOwner(flowScope(scope), scope.requestId(), root.unitId(), root.unitId(),
                FileParseFlowOwner.Purpose.INITIAL_EXTRACT, null, null, FileParseStageCode.EXTRACT);
        verify(scope, root, owner, admission.retainedStagePlan(target, stages.getFirst()), maximumGeneration);
    }
    public void verifyRepair(FileParseExecutionScope scope, FileParseUnitSnapshot root, FileParseUnitSnapshot repair,
            FileParseProfileVersion policySource, PostQualityConfiguration.Round round, long maximumGeneration) {
        var source = repair.plan().repairSource();
        require(scope.equals(root.scope()) && scope.sourceAppId().equals(policySource.appId()) && round.usesFlowHost()
                && root.state() == FileParseUnitSnapshot.State.SUCCEEDED && root.plan().kind() == FileParseUnitKind.ROOT
                && root.attempt() > 0 && root.generation() <= repair.generation() && root.resultDigest().equals(CanonicalJson.sha256Hex(root.result()))
                && repair.plan().kind() == FileParseUnitKind.REPAIR
                && root.plan().unitCode().equals(repair.plan().parentUnitCode()) && source != null
                && root.plan().groupId().equals(repair.plan().groupId()) && root.plan().profileVersionId().equals(repair.plan().profileVersionId())
                && source.parentGeneration() == root.generation() && source.parentAttempt() == root.attempt()
                && source.parentResultDigest().equals(root.resultDigest()) && Objects.equals(repair.parentAttempt(), root.attempt()));
        var owner = new FileParseFlowOwner.UnitOwner(flowScope(scope), scope.requestId(), repair.unitId(), root.unitId(), FileParseFlowOwner.Purpose.REPAIR,
                round.code(), CanonicalJson.sha256Hex(mapper.valueToTree(source)), FileParseStageCode.BUSINESS_MATCH);
        verify(scope, repair, owner, admission.retainedRepairPlan(policySource, round), maximumGeneration);
    }
    private void verify(FileParseExecutionScope scope, FileParseUnitSnapshot unit, FileParseFlowOwner.UnitOwner owner, FileParseFlowPlan plan, long maximumGeneration) {
        require(scope.equals(unit.scope()) && unit.plan().usesFlowHost() && unit.state() == FileParseUnitSnapshot.State.SUCCEEDED
                && unit.attempt() > 0 && unit.generation() <= maximumGeneration && unit.resultDigest().equals(CanonicalJson.sha256Hex(unit.result())));
        var envelope = unit.result().path(FileParseStageProofPayloads.FLOW_PROOF); require(envelope.isObject());
        var proof = JsonContractSupport.readContract(envelope, FileParseFlowProof.class);
        require(proof != null && owner.equals(proof.owner()) && plan.digest().equals(proof.planDigest()));
        var verified = proofs.verify(owner, proof);
        var collector = tools.require("candidate.collect-pages", "1").descriptor();
        String collectorDigest = FileParseFlowCompiler.descriptorDigest(collector);
        require(proof.nodes().stream().anyMatch(node -> node.outputDigest().equals(proof.outputDigest()) && node.toolDigest().equals(collectorDigest))
                && "frozen-manifest-collection/v1".equals(collector.provenanceContract()));
        var result = verified.result().value();
        require(result.path("extractedCandidate").isObject()
                && CanonicalJson.sha256Hex(result.path("extractedCandidate")).equals(CanonicalJson.sha256Hex(ExtractionStrategyResults.candidate(unit.result(), unit.plan().groupId())))
                && ids(result.path("sourceArtifactIds")).equals(new HashSet<>(unit.plan().artifactIds()))
                && ids(unit.result().path("sourceArtifactIds")).equals(ids(result.path("sourceArtifactIds")))
                && new HashSet<>(unit.createdArtifactIds()).containsAll(verified.result().createdArtifactIds()));
    }
    private static Set<Long> ids(JsonNode values) {
        require(values.isArray() && !values.isEmpty() && values.size() <= 10000); var ids = new HashSet<Long>();
        for (var value : values) ids.add(LongValueContract.positiveString(value.isString() ? value.asString() : null, "Flow extraction source artifact"));
        return Set.copyOf(ids);
    }
    private static FileParseFlowScope flowScope(FileParseExecutionScope scope) { return new FileParseFlowScope(scope.tenantId(), scope.sourceAppId()); }
    private static void require(boolean condition) { if (!condition) throw new IllegalArgumentException("FLOW_UNIT_SOURCE_OR_EXPORT_PROOF_INVALID"); }
}
