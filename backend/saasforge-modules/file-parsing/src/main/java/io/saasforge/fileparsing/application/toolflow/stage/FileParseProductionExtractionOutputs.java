package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageOutputPort;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

/** Standard native UNIT export, reconstructed from the actual collector proof rather than Tool business JSON. */
public final class FileParseProductionExtractionOutputs implements FileParseFlowStageOutputPort {
    private final FileParseExecutionUnitRepository units;
    private final FileParseFlowRunRepository runs;
    private final FileParseFlowProofVerifier proofs;
    private final FileParseToolRegistry tools;
    private final FileParseFlowStageSchemas schemas;
    public FileParseProductionExtractionOutputs(FileParseExecutionUnitRepository units,FileParseFlowRunRepository runs,FileParseFlowProofVerifier proofs,FileParseToolRegistry tools,FileParseFlowStageSchemas schemas) {
        this.units=Objects.requireNonNull(units);this.runs=Objects.requireNonNull(runs);this.proofs=Objects.requireNonNull(proofs);this.tools=Objects.requireNonNull(tools);this.schemas=Objects.requireNonNull(schemas);
    }
    @Override public FileParseProcessorResult accept(FileParseProcessorContext context,FileParseFlowProof proof,FileParseToolResult output) {
        require(context.stageCode()==FileParseStageCode.EXTRACT && proof.owner() instanceof FileParseFlowOwner.UnitOwner);
        var owner=(FileParseFlowOwner.UnitOwner)proof.owner();
        require(owner.scope().tenantId().equals(context.tenantId()) && owner.scope().sourceAppId().equals(context.sourceAppId()) && owner.requestId().equals(context.requestId())
                && owner.unitId().toString().equals(context.safeInputs().get("_fileParseUnitId")) && output.failure()==null && proof.outputDigest().equals(CanonicalJson.sha256Hex(output.value())));
        var scope=new FileParseExecutionScope(context.tenantId(),context.sourceAppId(),context.requestId());
        var unit=units.findById(scope,owner.unitId()).orElseThrow(FileParseProductionExtractionOutputs::invalid);
        require(scope.equals(unit.scope()) && owner.unitId().equals(unit.unitId()) && unit.plan().usesFlowHost() && unit.state()==FileParseUnitSnapshot.State.RUNNING
                && Long.toString(unit.generation()).equals(context.safeInputs().get("_fileParseUnitGeneration")) && Objects.equals(unit.attempt(),context.safeInputs().get("_fileParseUnitAttempt"))
                && CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(unit.plan())).equals(context.safeInputs().get("_fileParseUnitPlanDigest")));
        var ref=new FileParseFlowRunRef(owner.scope(),proof.flowRunId());var run=runs.find(ref).orElseThrow(FileParseProductionExtractionOutputs::invalid);var window=runs.currentWindow(ref);
        require(owner.equals(run.owner()) && proof.planDigest().equals(run.planDigest()) && proof.inputDigest().equals(run.inputDigest())
                && run.ownerGeneration()==unit.generation() && window.ownerGeneration()==unit.generation() && window.number()==run.executionWindowNo()
                && run.parentJobId().equals(window.parentJobId()) && run.parentJobId().toString().equals(context.safeInputs().get("asyncJobId"))
                && Objects.equals(run.activeReceiptId(),context.stageReceiptId()) && Objects.equals(window.activeReceiptId(),context.stageReceiptId())
                && Objects.equals(window.supervisionGeneration(),unit.generation()) && Objects.equals(window.supervisionAttempt(),unit.attempt()));
        var verified=proofs.verify(owner,proof);require(output.equals(verified.result()));
        var collector=tools.require(FileParseFlowCollectionProofs.CODE,FileParseFlowCollectionProofs.VERSION).descriptor();String digest=FileParseFlowCompiler.descriptorDigest(collector);
        require(FileParseFlowCollectionProofs.PROVENANCE.equals(collector.provenanceContract()) && proof.nodes().stream().anyMatch(node->node.outputDigest().equals(proof.outputDigest()) && node.toolDigest().equals(digest)));
        schemas.require(FileParseStageCode.EXTRACT).output().validateValue(output.value());
        var pages=verified.input().path("pages");require(pages.isArray() && pages.size()==unit.plan().artifactIds().size());
        var ids=new ArrayList<Long>();for(var page:pages)ids.add(id(page.path("source").path("artifactId")));
        require(ids.equals(unit.plan().artifactIds()));var exported=new ArrayList<Long>();for(var value:output.value().path("sourceArtifactIds"))exported.add(id(value));
        require(new HashSet<>(exported).size()==exported.size() && new HashSet<>(exported).equals(new HashSet<>(ids)));
        // Every attempted native effect stays on the owning UNIT for retention; only the proven collector candidate is exported.
        var payload=Map.<String,Object>of("extractedCandidate",output.value().path("extractedCandidate"),"sourceArtifactIds",exported.stream().map(Object::toString).toList());
        var issues=verified.result().issues().stream().map(issue->context.requireWorkspaceWriter().addIssue(issue)).toList();
        return new FileParseProcessorResult(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED,payload,issues).withCreatedArtifactIds(verified.result().createdArtifactIds());
    }
    private static Long id(JsonNode value) {require(value.isString());return InternalIdStrings.requirePositive(value.asString());}
    private static void require(boolean valid) {if(!valid)throw invalid();}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("FLOW_NATIVE_EXTRACTION_EXPORT_INVALID");}
}
