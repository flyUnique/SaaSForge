package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.ObjectMapper;

/** Accepted native exports come from the latest successful preceding receipts, never every retained Tool effect. */
public final class FileParseAcceptedStageArtifacts {
    private final FileParseStageReceiptRepository receipts;
    private final ObjectMapper json;
    public FileParseAcceptedStageArtifacts(FileParseStageReceiptRepository receipts, ObjectMapper json) {
        this.receipts = Objects.requireNonNull(receipts); this.json = Objects.requireNonNull(json);
    }
    public Map<FileParseStageCode, Accepted> preceding(FileParseExecutionScope scope, FileParseStageCode before, long generation) {
        var latest = latest(scope); var result = new EnumMap<FileParseStageCode, Accepted>(FileParseStageCode.class);
        for (var entry : latest.entrySet()) if (entry.getKey().ordinal() < before.ordinal()) result.put(entry.getKey(), accept(entry.getValue(), generation));
        if (before.ordinal() > FileParseStageCode.PREPROCESS.ordinal()) require(result.containsKey(FileParseStageCode.PREPROCESS));
        return Map.copyOf(result);
    }
    public Accepted preprocess(FileParseExecutionScope scope, long generation) {
        var receipt = latest(scope).get(FileParseStageCode.PREPROCESS); require(receipt != null);
        var accepted = accept(receipt, generation); require(receipt.outputArtifactRefs().containsKey("createdArtifactIds")); return accepted;
    }
    private Map<FileParseStageCode, FileParseStageReceiptSnapshot> latest(FileParseExecutionScope scope) {
        var result = new EnumMap<FileParseStageCode, FileParseStageReceiptSnapshot>(FileParseStageCode.class);
        var attempts = new java.util.HashSet<String>();
        for (var receipt : receipts.findByRequestId(scope.tenantId(), scope.sourceAppId(), scope.requestId())) {
            require(scope.tenantId().equals(receipt.tenantId()) && scope.sourceAppId().equals(receipt.sourceAppId()) && scope.requestId().equals(receipt.requestId())
                    && receipt.stageCode() != null && attempts.add(receipt.stageCode().name() + ":" + receipt.stageAttempt()));
            var previous = result.get(receipt.stageCode());
            if (previous == null || previous.stageAttempt() < receipt.stageAttempt()) result.put(receipt.stageCode(), receipt);
        }
        return result;
    }
    private Accepted accept(FileParseStageReceiptSnapshot receipt, long generation) {
        require(receipt.status() == FileParseStageReceiptStatus.SUCCEEDED && receipt.requestGeneration() <= generation);
        if (receipt.stageCode() == FileParseStageCode.PREPROCESS) require(receipt.outputArtifactRefs().containsKey("createdArtifactIds"));
        var ids = new LinkedHashSet<Long>();
        if (receipt.outputArtifactRefs().containsKey("createdArtifactIds")) {
            var values = json.valueToTree(receipt.outputArtifactRefs().get("createdArtifactIds")); require(values.isArray());
            for (var value : values) { require(value.isString()); require(ids.add(InternalIdStrings.requirePositive(value.asString()))); }
        }
        return new Accepted(receipt, ids);
    }
    public record Accepted(FileParseStageReceiptSnapshot receipt, Set<Long> artifactIds) {
        public Accepted { Objects.requireNonNull(receipt); artifactIds = Set.copyOf(artifactIds); }
    }
    private static void require(boolean valid) { if (!valid) throw new IllegalArgumentException("FLOW_ACCEPTED_STAGE_SOURCE_INVALID"); }
}
