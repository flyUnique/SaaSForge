package io.saasforge.fileparsing.application.quality;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedFlowResult;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reuses only an authoritative initial Stage proof; no new EVAL, Tool attempt, source bytes or supplier work. */
final class FileParseInitialFlowProjectionReader {
    private final FileParseStageReceiptRepository receipts;
    private final FileParseFlowProofVerifier verifier;
    private final ObjectMapper mapper;
    private final FileParseStageProofPayloads payloads;
    FileParseInitialFlowProjectionReader(FileParseStageReceiptRepository receipts, FileParseFlowProofVerifier verifier, ObjectMapper mapper) {
        this.receipts = Objects.requireNonNull(receipts); this.verifier = Objects.requireNonNull(verifier);
        this.mapper = Objects.requireNonNull(mapper); payloads = new FileParseStageProofPayloads(mapper);
    }
    Session session(FileParseExecutionScope scope, FileParseRequestSnapshot request, FileParseProfileVersion root) {
        require(scope.equals(new FileParseExecutionScope(request.tenantId(), request.sourceAppId(), request.requestId()))
                && scope.sourceAppId().equals(root.appId()) && root.profileVersionId().equals(request.profileVersionId()));
        return new Session(scope, request, root);
    }
    Result read(FileParseExecutionScope scope, FileParseRequestSnapshot request, FileParseProfileVersion root, FileParseStageCode code, JsonNode expected) {
        return session(scope, request, root).read(code, expected);
    }
    VerifiedFlowResult readVerified(FileParseExecutionScope scope, FileParseRequestSnapshot request, FileParseProfileVersion root, FileParseStageCode code, Long groupId) {
        return session(scope, request, root).readVerified(code, groupId);
    }
    /** One read-only validation operation indexes native receipts and proof envelopes once. */
    final class Session {
        private final FileParseExecutionScope scope;
        private final FileParseRequestSnapshot request;
        private final FileParseProfileVersion root;
        private final Map<FileParseStageCode, List<FileParseStageReceiptSnapshot>> indexed = new java.util.EnumMap<>(FileParseStageCode.class);
        private final Map<FileParseStageCode, Map<Long, FileParseFlowProof>> proofs = new java.util.EnumMap<>(FileParseStageCode.class);
        private final Map<String, VerifiedFlowResult> verified = new java.util.HashMap<>();
        private final Map<FileParseStageCode,FileParseStageReceiptSnapshot> acceptedReceipts = new java.util.EnumMap<>(FileParseStageCode.class);
        private final Map<FileParseStageCode,JsonNode> acceptedPayloads = new java.util.EnumMap<>(FileParseStageCode.class);
        private Session(FileParseExecutionScope scope, FileParseRequestSnapshot request, FileParseProfileVersion root) {
            this.scope = scope; this.request = request; this.root = root;
            for (var receipt : receipts.findByRequestId(scope.tenantId(), scope.sourceAppId(), scope.requestId()))
                indexed.computeIfAbsent(receipt.stageCode(), ignored -> new ArrayList<>()).add(receipt);
        }
        Result read(FileParseStageCode code, JsonNode expected) {
            Long groupId = io.saasforge.common.json.LongValueContract.positiveString(expected.at("/source/groupId").asString(), "projection group");
            var result = readVerified(code, groupId); var proof = result.proof();
            var input = group(result.input(), groupId.toString());
            require(CanonicalJson.sha256Hex(input).equals(CanonicalJson.sha256Hex(expected)));
            var output = group(result.result().value(), groupId.toString());
            require(CanonicalJson.sha256Hex(output.path("source")).equals(CanonicalJson.sha256Hex(input.path("source"))));
            return new Result(output, mapper.valueToTree(Map.of("flowRunId", proof.flowRunId().toString(), "proofDigest", CanonicalJson.sha256Hex(mapper.valueToTree(proof)),
                    "inputDigest", proof.inputDigest(), "outputDigest", proof.outputDigest())));
        }
        VerifiedFlowResult readVerified(FileParseStageCode code, Long groupId) {
            io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(groupId);
            var available = proofs.computeIfAbsent(code, this::load);
            var proof = available.get(groupId); require(proof != null);
            return verified.computeIfAbsent(code.name() + ":" + groupId, ignored -> {
                var result = verifier.verify(proof.owner(), proof); require(result != null); return result;
            });
        }
        FileParseStageReceiptSnapshot receipt(FileParseStageCode code) {
            return acceptedReceipts.computeIfAbsent(code,selected->{
                var configured=root.stageConfig().stream().filter(stage->stage.stageCode()==selected && !stage.skipped()).toList();require(configured.size()==1);
                var matching=indexed.getOrDefault(selected,List.of());
                var receipt=matching.stream().max(Comparator.comparingInt(FileParseStageReceiptSnapshot::stageAttempt)).orElseThrow(FileParseInitialFlowProjectionReader::invalid);
                require(matching.stream().filter(value->value.stageAttempt()==receipt.stageAttempt()).count()==1
                        && scope.tenantId().equals(receipt.tenantId()) && scope.sourceAppId().equals(receipt.sourceAppId()) && scope.requestId().equals(receipt.requestId())
                        && receipt.status()==FileParseStageReceiptStatus.SUCCEEDED && (selected==FileParseStageCode.NORMALIZE || receipt.executionTarget()==FileParseExecutionTarget.IN_PROCESS)
                        && receipt.requestGeneration()<=request.versionNo() && configured.getFirst().processorCode().equals(receipt.processorCode())
                        && configured.getFirst().processorVersion().equals(receipt.processorVersion()));
                io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.positiveId(receipt.receiptId());return receipt;
            });
        }
        JsonNode payload(FileParseStageCode code) {
            return acceptedPayloads.computeIfAbsent(code,selected->payloads.read(receipt(selected),request.profileVersionId())).deepCopy();
        }
        private Map<Long, FileParseFlowProof> load(FileParseStageCode code) {
            var receipt=receipt(code);require(receipt.executionTarget()==FileParseExecutionTarget.IN_PROCESS);
            var payload=payload(code);
            var retained = payload.path(FileParseStageProofPayloads.FLOW_PROOFS);
            require(retained.isArray() && !retained.isEmpty() && retained.size() <= 10000);
            var result = new java.util.LinkedHashMap<Long, FileParseFlowProof>();
            for (var envelope : retained) {
                require(envelope.isObject() && Set.copyOf(envelope.propertyNames()).equals(Set.of("groupId", "proof")));
                Long groupId = io.saasforge.common.json.LongValueContract.positiveString(envelope.path("groupId").asString(), "projection group");
                var proof = JsonContractSupport.readContract(envelope.path("proof"), FileParseFlowProof.class);
                var owner = new FileParseFlowOwner.StageOwner(new FileParseFlowScope(scope.tenantId(), scope.sourceAppId()), scope.requestId(), code, groupId);
                require(proof != null && owner.equals(proof.owner()) && result.putIfAbsent(groupId, proof) == null);
            }
            return Map.copyOf(result);
        }
    }
    static JsonNode group(JsonNode value, String id) {
        var frames = new ArrayList<JsonNode>(); collect(value, id, frames, 0);
        require(frames.size() == 1); return frames.getFirst();
    }
    private static void collect(JsonNode value, String id, List<JsonNode> found, int depth) {
        require(depth <= 12 && found.size() <= 1);
        if (value.isArray()) { for (var child : value) collect(child, id, found, depth + 1); return; }
        if (!value.isObject()) return;
        // Stop at a technical frame: arbitrary candidate JSON is never searched for authority-shaped objects.
        if (value.path("source").isObject() && value.path("candidates").isArray() && value.path("retainedProblems").isArray()
                && value.path("transformations").isArray() && value.path("executions").isArray()) {
            if (id.equals(value.path("source").path("groupId").asString())) found.add(value.deepCopy()); return;
        }
        for (String key : List.of("projection", "groups", "items", "value")) if (value.has(key)) collect(value.path(key), id, found, depth + 1);
    }
    record Result(JsonNode frame, JsonNode reference) { }
    private static void require(boolean condition) { if (!condition) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FLOW_INITIAL_PROJECTION_AUTHORITY_INVALID"); }
}
