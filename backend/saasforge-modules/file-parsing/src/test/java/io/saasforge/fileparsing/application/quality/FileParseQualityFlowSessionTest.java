package io.saasforge.fileparsing.application.quality;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseProjectionFlowReplayer;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.support.FileParsePureFlowFixtures;
import io.saasforge.security.ExecutionScope;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

class FileParseQualityFlowSessionTest {
    @Test void standaloneNormalizeFlowCannotBorrowItsReceiptForValuesOutsideTheActualGroupProof() {
        var f=new FileParseQualityProofVerifierTest.Fixture();
        try(var installed=new FileParsePureFlowFixtures()) {
            var extract=FileParseQualityProofVerifierTest.Fixture.stage(FileParseStageCode.EXTRACT,"document.ocr-extract","1",Map.of());
            var normalize=installed.stage(FileParseStageCode.NORMALIZE,Map.of(),1L,"profile");f.target=f.profile(List.of(extract,normalize));
            when(f.profiles.resolve(f.scope,null,31L)).thenReturn(f.target);when(f.profiles.resolve(f.scope,21L,31L)).thenReturn(f.target);when(f.units.findByRequest(f.scope)).thenReturn(List.of());
            var before=f.mapper.readTree("{\"raw\":\" 12.50 \"}");var previous=f.persistStage(extract,Map.of("extractedCandidateGroups",List.of(Map.of("groupId","21","candidate",before))),1,"actual-input");
            var frame=f.mapper.createObjectNode();frame.set("source",f.mapper.valueToTree(Map.of("groupId","21","rootCodes",List.of("group-21"),"artifacts",List.of(Map.of("artifactId","101","checksumSha256","a".repeat(64))))));
            frame.set("candidates",f.mapper.valueToTree(List.of(Map.of("rootCode","group-21","sourceRefs",List.of("artifact:101"),"value",before))));frame.putArray("retainedProblems");frame.putArray("transformations");frame.putArray("executions");
            var output=installed.tools.require("candidate.normalize","1").execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("projection",frame),Map.of(),List.of()),new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
            var input=f.mapper.createObjectNode().set("projection",frame);var owner=new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L,1L),9L,FileParseStageCode.NORMALIZE,21L);
            var proof=new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1,owner,901L,normalize.frozenFlow().plan().digest(),CanonicalJson.sha256Hex(input),CanonicalJson.sha256Hex(output.value()),List.of(),List.of(),List.of());
            var nativeProofs=mock(FileParseFlowProofVerifier.class);when(nativeProofs.verify(owner,proof)).thenReturn(new io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult(proof,normalize.frozenFlow().plan(),output,input));
            var payload=Map.<String,Object>of("normalizedCandidateGroups",List.of(Map.of("groupId","21","candidate",output.value().at("/projection/candidates/0/value"))),
                    io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOFS,List.of(Map.of("groupId","21","proof",proof)));
            var retained=f.persistStage(normalize,payload,2,previous.outputDigest());var artifacts=mock(FileParseArtifactRepository.class);
            when(artifacts.findById(7L,1L,9L,101L)).thenReturn(Optional.of(new FileParseArtifact(101L,7L,1L,9L,null,null,FileParseArtifactRole.INPUT,"source","image/png",8,"a".repeat(64),0,null,2,2,false,true,Map.of(),"SYSTEM",null,"actual-source",f.now)));
            var replay=mock(FileParseProjectionFlowReplayer.class);var flows=new FileParseQualityFlowProjectionService(f.mapper,installed.transforms,installed.admission(FileParseStageCode.NORMALIZE),replay,nativeProofs,artifacts,f.units,f.receipts,mock(AsyncJobRepository.class));
            var gate=new FileParseQualityProofVerifier(()->f.receipts,()->f.units,f.profiles,f.mapper,new FileParseStrategyProofVerifier(()->f.units,()->artifacts,f.mapper),installed.transforms,flows);
            gate.verifyForAdoption(f.scope,f.request,21L,f.target);
            ((ObjectNode)f.payload.at("/normalizedCandidateGroups/0/candidate")).put("raw","900.00");var wrong=f.rewriteStage(retained,f.payload,previous.outputDigest());
            when(f.receipts.findByRequestId(7L,1L,9L)).thenReturn(List.of(previous,wrong));
            assertThatThrownBy(()->gate.verifyForAdoption(f.scope,f.request,21L,f.target)).isInstanceOf(IllegalStateException.class);verifyNoInteractions(replay);
        }
    }
    @Test void ordinaryFlowAfterNormalizeUsesTheActualReceiptChainRatherThanThePreNormalizeCandidate() {
        var f = new FileParseQualityProofVerifierTest.Fixture();
        try (var installed = new FileParsePureFlowFixtures()) {
            var map = installed.stage(FileParseStageCode.MAP, Map.of("rules", Map.of("version", "1", "fields", List.of(
                    Map.of("source", "/raw", "target", "/amount", "type", "decimal")))), 1L, "profile");
            var clean = installed.transforms.freeze(FileParseQualityProofVerifierTest.Fixture.stage(FileParseStageCode.CLEAN, "builtin.clean", "1", Map.of()));
            var normalize = FileParseQualityProofVerifierTest.Fixture.stage(FileParseStageCode.NORMALIZE, "builtin.normalize", "1", Map.of());
            f.target = f.profile(List.of(clean, normalize, map));
            when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(f.target); when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);
            when(f.units.findByRequest(f.scope)).thenReturn(List.of());
            var nativeInput = new io.saasforge.fileparsing.core.transform.FileParseProjectionInput(List.of(
                    new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate("group-21", List.of("artifact:101"),
                            f.mapper.valueToTree(Map.of("raw", " 12.50 ")))), f.mapper.createObjectNode(), List.of());
            var cleaned = installed.transforms.execute(clean, nativeInput);
            var facts = List.of(installed.transforms.evidence(clean, nativeInput, cleaned));
            var cleanReceipt = f.persistStage(clean, Map.of("normalizedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", cleaned.value())),
                    "_fileParseTransformExecutions", facts), 1, "initial-input");
            // This immutable output is the authority for a legitimate overall NORMALIZE change.
            var normalized = f.mapper.valueToTree(Map.of("raw", "23.50"));
            var normalReceipt = f.persistStage(normalize, Map.of("normalizedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", normalized)),
                    "_fileParseTransformExecutions", facts), 2, cleanReceipt.outputDigest());
            var frame = f.mapper.createObjectNode(); frame.set("source", f.mapper.valueToTree(Map.of("groupId", "21", "rootCodes", List.of("group-21"),
                    "artifacts", List.of(Map.of("artifactId", "101", "checksumSha256", "a".repeat(64))))));
            frame.set("candidates", f.mapper.valueToTree(List.of(Map.of("rootCode", "group-21", "sourceRefs", List.of("artifact:101"), "value", normalized))));
            frame.putArray("retainedProblems").addObject().put("code", "SOURCE_WARNING").put("path", "/raw").put("message", "retained warning")
                    .put("blocking", false).putNull("repair");
            frame.putArray("transformations"); frame.set("executions", f.mapper.valueToTree(facts));
            var input = f.mapper.createObjectNode().set("projection", frame);
            var output = installed.tools.require("projection.map", "1").execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(
                    Map.of("projection", frame), Map.of("rules", Map.of("version", "1", "fields", List.of(
                    Map.of("source", "/raw", "target", "/amount", "type", "decimal")))), List.of()), new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
            var owner = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner(
                    new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L, 1L), 9L, FileParseStageCode.MAP, 21L);
            var proof = new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1, owner, 901L, map.frozenFlow().plan().digest(),
                    CanonicalJson.sha256Hex(input), CanonicalJson.sha256Hex(output.value()), List.of(), List.of(), List.of());
            var nativeProofs = mock(FileParseFlowProofVerifier.class); when(nativeProofs.verify(owner, proof)).thenReturn(
                    new io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult(proof, map.frozenFlow().plan(), output, input));
            var candidate = output.value().at("/projection/candidates/0/value");
            f.persistStage(map, Map.of("normalizedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", candidate)),
                    "_fileParseTransformExecutions", output.value().at("/projection/executions"),
                    io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOFS, List.of(Map.of("groupId", "21", "proof", proof))), 3, normalReceipt.outputDigest());
            var artifacts = mock(FileParseArtifactRepository.class);
            when(artifacts.findById(7L, 1L, 9L, 101L)).thenReturn(Optional.of(new FileParseArtifact(101L, 7L, 1L, 9L, null, null,
                    FileParseArtifactRole.INPUT, "source", "image/png", 8, "a".repeat(64), 0, null, 2, 2, true, false, Map.of(), "SYSTEM", null, "test:source", f.now)));
            var replay = mock(FileParseProjectionFlowReplayer.class);
            var flows = new FileParseQualityFlowProjectionService(f.mapper, installed.transforms, installed.admission(FileParseStageCode.MAP), replay,
                    nativeProofs, artifacts, f.units, f.receipts, mock(AsyncJobRepository.class));
            var gate = new FileParseQualityProofVerifier(() -> f.receipts, () -> f.units, f.profiles, f.mapper,
                    new FileParseStrategyProofVerifier(() -> f.units, () -> artifacts, f.mapper), installed.transforms, flows);
            var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(f.request);
            var context = new FileParseProcessorContext(7L, 1L, 9L, FileParseStageCode.BUILD_CANDIDATE, Map.of(), workspace, null);
            gate.verifyForBuild(context, 21L, candidate, f.target); gate.verifyForAdoption(f.scope, f.request, 21L, f.target);
            assertThat(candidate.path("amount").decimalValue()).isEqualByComparingTo("23.50");
            assertThatThrownBy(() -> gate.verifyForBuild(context, 21L, f.mapper.valueToTree(Map.of("amount", 12.50)), f.target)).isInstanceOf(IllegalStateException.class);
            var dropped = (ObjectNode) output.value(); ((tools.jackson.databind.node.ArrayNode) dropped.at("/projection/retainedProblems")).removeAll();
            var changedProof = new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1, owner, 901L, proof.planDigest(), proof.inputDigest(),
                    CanonicalJson.sha256Hex(dropped), List.of(), List.of(), List.of());
            when(nativeProofs.verify(owner, changedProof)).thenReturn(new io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult(changedProof,
                    map.frozenFlow().plan(), io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(dropped), input));
            ((ObjectNode) f.payload).set(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOFS, f.mapper.valueToTree(List.of(Map.of("groupId", "21", "proof", changedProof))));
            var replaced = f.rewriteStage(f.chain.getLast(), f.payload, normalReceipt.outputDigest());
            when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(List.of(cleanReceipt, normalReceipt, replaced));
            assertThatThrownBy(() -> gate.verifyForAdoption(f.scope, f.request, 21L, f.target)).isInstanceOf(IllegalStateException.class);
            when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(f.chain.stream().filter(receipt -> receipt.stageCode() != FileParseStageCode.NORMALIZE).toList());
            assertThatThrownBy(() -> gate.verifyForAdoption(f.scope, f.request, 21L, f.target)).isInstanceOf(IllegalStateException.class);
            verifyNoInteractions(replay);
        }
    }
    @Test void originalRootProjectionReadsTheOriginalAuthoritativeFlowAndRejectsAChangedInputOrReceiptScope() {
        var f = new FileParseQualityProofVerifierTest.Fixture();
        try (var installed = new FileParsePureFlowFixtures()) {
            var stage = installed.stage(FileParseStageCode.CLEAN, Map.of(), 1L, "profile");
            var rootProfile = f.profile(List.of(stage));
            var frame = f.mapper.createObjectNode();
            frame.set("source", f.mapper.valueToTree(Map.of("groupId", "21", "rootCodes", List.of("p1"),
                    "artifacts", List.of(Map.of("artifactId", "101", "checksumSha256", "a".repeat(64))))));
            frame.set("candidates", f.mapper.valueToTree(List.of(Map.of("rootCode", "p1", "sourceRefs", List.of("artifact:101"), "value", f.candidate))));
            frame.putArray("retainedProblems"); frame.putArray("transformations"); frame.putArray("executions");
            var input = f.mapper.createObjectNode().set("projection", frame);
            var output = installed.tools.require("projection.clean", "1").execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(
                    Map.of("projection", frame), Map.of(), List.of()), new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
            var owner = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.StageOwner(
                    new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L, 1L), 9L, FileParseStageCode.CLEAN, 21L);
            var proof = new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1, owner, 901L, stage.frozenFlow().plan().digest(),
                    CanonicalJson.sha256Hex(input), CanonicalJson.sha256Hex(output.value()), List.of(), List.of(), List.of());
            var verified = new io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult(proof, stage.frozenFlow().plan(), output, input);
            var verifier = mock(FileParseFlowProofVerifier.class); when(verifier.verify(owner, proof)).thenReturn(verified);
            var receipt = f.persistStage(stage, Map.of(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOFS, List.of(Map.of("groupId", "21", "proof", proof))), 1, "source-input");
            var reader = new FileParseInitialFlowProjectionReader(f.receipts, verifier, f.mapper);
            var accepted = reader.read(f.scope, f.request, rootProfile, FileParseStageCode.CLEAN, frame);
            assertThat(accepted.frame()).isEqualTo(output.value().path("projection"));
            assertThat(accepted.reference().path("flowRunId").asString()).isEqualTo("901"); verify(verifier).verify(owner, proof);
            var originalPayload = f.payload.deepCopy();
            for (var invalid : List.of(List.of(Map.of("groupId", "21", "proof", proof), Map.of("groupId", "21", "proof", proof)),
                    List.of(Map.of("groupId", "22", "proof", proof)), List.of())) {
                var corrupted = originalPayload.deepCopy();
                corrupted.set(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOFS, f.mapper.valueToTree(invalid));
                var rewritten = f.rewriteStage(receipt, corrupted, receipt.inputDigest());
                when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(List.of(rewritten));
                assertThatThrownBy(() -> reader.read(f.scope, f.request, rootProfile, FileParseStageCode.CLEAN, frame)).isInstanceOf(IllegalArgumentException.class);
            }
            when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(List.of(receipt));
            when(f.units.findByUnitCode(f.scope, "p1")).thenReturn(Optional.of(f.root));
            var artifacts = mock(FileParseArtifactRepository.class);
            when(artifacts.findById(7L, 1L, 9L, 101L)).thenReturn(Optional.of(new FileParseArtifact(101L, 7L, 1L, 9L, null, null,
                    FileParseArtifactRole.INPUT, "source", "image/png", 8, "a".repeat(64), 0, null, 2, 2, true, false,
                    Map.of(), "SYSTEM", null, "test:source", f.now)));
            var replay = mock(FileParseProjectionFlowReplayer.class);
            var service = new FileParseQualityFlowProjectionService(f.mapper, installed.transforms, installed.admission(FileParseStageCode.CLEAN), replay,
                    verifier, artifacts, f.units, f.receipts, mock(AsyncJobRepository.class));
            var initial = service.verifyInitial(f.scope, f.request, rootProfile, Map.of(21L, rootProfile), Map.of("p1", f.root));
            assertThat(CanonicalJson.sha256Hex(initial.candidates().get(21L))).isEqualTo(CanonicalJson.sha256Hex(f.candidate)); verifyNoInteractions(replay);
            var changed = frame.deepCopy(); ((ObjectNode) changed.at("/candidates/0/value")).put("amount", 99);
            assertThatThrownBy(() -> reader.read(f.scope, f.request, rootProfile, FileParseStageCode.CLEAN, changed)).isInstanceOf(IllegalArgumentException.class);
            var alteredTrace = frame.deepCopy();
            ((tools.jackson.databind.node.ArrayNode) alteredTrace.path("transformations")).addObject().put("targetView", "tampered");
            assertThatThrownBy(() -> reader.read(f.scope, f.request, rootProfile, FileParseStageCode.CLEAN, alteredTrace))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_INITIAL_PROJECTION_AUTHORITY_INVALID");
            var otherApp = new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L, 2L, 9L);
            when(f.receipts.findByRequestId(7L, 2L, 9L)).thenReturn(List.of(receipt));
            assertThatThrownBy(() -> reader.read(otherApp, f.request, rootProfile, FileParseStageCode.CLEAN, frame)).isInstanceOf(IllegalArgumentException.class);
            var laterFailure = f.receipt(receipt, 1L, stage.processorCode(), FileParseStageReceiptStatus.FAILED, 2, receipt.outputPayloadDigest());
            // An unsuccessful later attempt is not replaced by an earlier successful receipt.
            laterFailure = new io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot(laterFailure.receiptId(), 7L, 1L, 9L, 101L,
                    FileParseStageCode.CLEAN, 1, stage.processorCode(), stage.processorVersion(), 2, 2, "retry", receipt.executionTarget(), null,
                    FileParseStageReceiptStatus.FAILED, "input", null, Map.of(), Map.of(), Map.of(), "FAILED", false, null,
                    f.now, f.now, f.now, 1, 8, null, null, null, Map.of(), null);
            when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(List.of(receipt, laterFailure));
            assertThatThrownBy(() -> reader.read(f.scope, f.request, rootProfile, FileParseStageCode.CLEAN, frame)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void realRepairGeneratesProofAndFinalVerificationUsesItsOriginalRoundWithoutBudgetOrProviderCalls() {
        var f = new FileParseQualityProofVerifierTest.Fixture();
        try (var installed = new FileParsePureFlowFixtures()) {
            var stage = installed.stage(FileParseStageCode.CLEAN, Map.of(), 1L, "profile");
            f.target = f.profile(java.util.stream.Stream.concat(java.util.stream.Stream.of(stage), f.target.stageConfig().stream()).toList());
            var oldChild = f.selectRepair(7);
            var child = new FileParseUnitSnapshot(72L, oldChild.scope(), oldChild.plan(), oldChild.state(), oldChild.generation(), oldChild.attempt(), null,
                    f.mapper.valueToTree(Map.of("extractedCandidate", Map.of("amount", 12))), nullDigest(f), List.of(), null, false, 1, null);
            when(f.units.findByUnitCode(f.scope, "p1")).thenReturn(Optional.of(f.root));
            var storedResult=f.mapper.readTree("{\"extractedCandidate\":{\"amount\":12.0}}");
            var persistedChild=new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(child.unitId(),child.scope(),child.plan(),child.state(),child.generation(),child.attempt(),child.leaseUntil(),storedResult,child.resultDigest(),child.createdArtifactIds(),child.errorCode(),child.retryable(),child.parentAttempt(),child.contentFailure());
            assertThat(persistedChild).isNotEqualTo(child);
            assertThat(CanonicalJson.sha256Hex(f.mapper.valueToTree(persistedChild))).isEqualTo(CanonicalJson.sha256Hex(f.mapper.valueToTree(child)));
            when(f.units.findByUnitCode(f.scope, child.plan().unitCode())).thenReturn(Optional.of(persistedChild));
            var artifacts = mock(FileParseArtifactRepository.class);
            when(artifacts.findById(7L, 1L, 9L, 101L)).thenReturn(Optional.of(new FileParseArtifact(101L, 7L, 1L, 9L, null, null,
                    FileParseArtifactRole.INPUT, "source", "image/png", 8, "a".repeat(64), 0, null, 2, 2, true, false,
                    Map.of(), "SYSTEM", null, "test:source", f.now)));
            var jobs = mock(AsyncJobRepository.class); var job = mock(AsyncJob.class);
            when(jobs.findById(7L, 1L, 101L)).thenReturn(Optional.of(job));
            when(job.jobId()).thenReturn(101L); when(job.tenantId()).thenReturn(7L); when(job.sourceAppId()).thenReturn(1L);
            when(job.executionScope()).thenReturn(ExecutionScope.APP); when(job.status()).thenReturn(AsyncJobStatus.RUNNING);
            when(job.jobType()).thenReturn("file-parsing.pipeline"); when(job.bizType()).thenReturn("case"); when(job.bizId()).thenReturn("9");
            when(job.payload()).thenReturn(Map.of("requestId", "9"));
            when(f.request.bizType()).thenReturn("case"); when(f.request.bizId()).thenReturn("9");
            when(job.attempts()).thenReturn(2); when(job.timeoutAt()).thenReturn(f.now.plusSeconds(300));
            when(f.request.asyncJobId()).thenReturn(101L); when(f.request.versionNo()).thenReturn(7L);
            f.receipt = f.receipt(f.receipt, 1L, "business-handler.match", FileParseStageReceiptStatus.PREPARED, 1, f.receipt.outputPayloadDigest());
            when(f.receipts.findByRequestId(7L, 1L, 9L)).thenReturn(List.of(f.receipt));
            var budgetCalls = new AtomicInteger();
            var replay = new FileParseProjectionFlowReplayer(installed.tools, installed.runtime.expressions, (selection, delta) -> {
                assertThat(selection.executionFence().physicalJobAttempt()).isEqualTo(2);
                assertThat(selection.qualityRoundCode()).isEqualTo("r1"); budgetCalls.incrementAndGet();
            }, (selection, source) -> { throw new AssertionError("no loop"); });
            var nativeProofs = mock(FileParseFlowProofVerifier.class);
            var service = new FileParseQualityFlowProjectionService(f.mapper, installed.transforms, installed.admission(FileParseStageCode.CLEAN), replay,
                    nativeProofs, artifacts, f.units, f.receipts, jobs);
            var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(f.request);
            var context = new FileParseProcessorContext(7L, 1L, 9L, FileParseStageCode.BUSINESS_MATCH,
                    Map.of("asyncJobId", "101", "stageAttempt", 2), Map.of(), workspace, null, 41L);
            var before = f.root.result();
            var result = service.generate(context, f.target, Map.of(21L, f.target), Map.of("p1", f.root), Map.of("p1", child));
            assertThat(result.candidates().get(21L).path("amount").intValue()).isEqualTo(12);
            assertThat(result.flowProofs()).hasSize(1);
            assertThat(result.flowProofs().getFirst().path("purpose").asString()).isEqualTo("PURE_REPLAY");
            int calls = budgetCalls.get(); assertThat(calls).isPositive();
            var successful = f.receipt(f.receipt, 1L, "business-handler.match", FileParseStageReceiptStatus.SUCCEEDED, 1, f.receipt.outputPayloadDigest());
            var verified = service.verify(f.scope, f.request, successful, f.target, Map.of(21L, f.target), Map.of("p1", f.root),
                    Map.of("p1", child), f.mapper.valueToTree(result.flowProofs()));
            assertThat(verified.candidates()).isEqualTo(result.candidates()); assertThat(budgetCalls).hasValue(calls);
            assertThat(f.root.result()).isEqualTo(before); verifyNoInteractions(nativeProofs);
            // Both entry points reload the authoritative BUSINESS_MATCH payload rather than trusting the caller's JSON.
            when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(f.target);
            when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);
            when(f.units.findAttempts(f.scope, "p1")).thenReturn(List.of(child));
            ((ObjectNode) f.payload.at("/normalizedCandidateGroups/0")).set("candidate", result.candidates().get(21L));
            ((ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0")).put("candidateDigest", CanonicalJson.sha256Hex(result.candidates().get(21L)));
            ((ObjectNode) f.payload.at("/_fileParseQualityProof/groups/0/selected/0")).put("resultDigest", child.resultDigest());
            f.payload.set(FileParseQualityFlowProjectionService.PROOFS, f.mapper.valueToTree(result.flowProofs()));
            f.payload.set("_fileParseTransformExecutions", f.mapper.valueToTree(result.executions())); f.persist();
            var finalGate = new FileParseQualityProofVerifier(() -> f.receipts, () -> f.units, f.profiles, f.mapper,
                    new FileParseStrategyProofVerifier(() -> f.units, () -> artifacts, f.mapper), installed.transforms, service);
            finalGate.verifyForBuild(context, 21L, result.candidates().get(21L), f.target);
            finalGate.verifyForAdoption(f.scope, f.request, 21L, f.target);
            assertThatThrownBy(() -> finalGate.verifyForBuild(context, 21L, f.candidate, f.target)).isInstanceOf(IllegalStateException.class);
            f.payload.remove(FileParseQualityFlowProjectionService.PROOFS); f.persist();
            assertThatThrownBy(() -> finalGate.verifyForAdoption(f.scope, f.request, 21L, f.target)).isInstanceOf(IllegalStateException.class);
            assertThat(budgetCalls).hasValue(calls);
            var changed = f.mapper.valueToTree(result.flowProofs());
            ((ObjectNode) changed.get(0).path("proof")).put("qualityRoundCode", "r2");
            assertThatThrownBy(() -> service.verify(f.scope, f.request, successful, f.target, Map.of(21L, f.target), Map.of("p1", f.root),
                    Map.of("p1", child), changed)).isInstanceOf(IllegalArgumentException.class);
            when(job.attempts()).thenReturn(3);
            assertThatThrownBy(() -> service.generate(context, f.target, Map.of(21L, f.target), Map.of("p1", f.root), Map.of("p1", child)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
    private static String nullDigest(FileParseQualityProofVerifierTest.Fixture f) {
        return CanonicalJson.sha256Hex(f.mapper.valueToTree(Map.of("extractedCandidate", Map.of("amount", 12))));
    }
}
