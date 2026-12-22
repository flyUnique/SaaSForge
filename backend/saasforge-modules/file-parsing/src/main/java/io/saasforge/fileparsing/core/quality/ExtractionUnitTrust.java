package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Server workspace and persisted plan are the authority, never a candidate or a caller's unit code alone. */
public final class ExtractionUnitTrust {
    private ExtractionUnitTrust() { }

    public static FileParseExecutionScope scope(FileParseProcessorContext context) {
        return new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId());
    }

    public static String currentCode(FileParseProcessorContext context) {
        Object value = context.safeInputs().get("executionUnitCode");
        if (!(value instanceof String code) || !code.matches("[A-Za-z0-9_.:-]{1,160}")) {
            throw new IllegalArgumentException("quality extraction requires its persisted execution unit");
        }
        return code;
    }

    public static FileParseUnitSnapshot root(FileParseProcessorContext context, FileParseExecutionUnitRepository units,
            String code, Clock clock) {
        var roots = units.findByRequest(scope(context)).stream().filter(unit -> code.equals(unit.plan().unitCode())).toList();
        if (roots.size() != 1) throw new IllegalArgumentException("quality extraction requires exactly one persisted root unit");
        var root = roots.getFirst();
        if (root.plan().parentUnitCode() != null || !ExtractionStrategyConfiguration.STRATEGY_PROCESSOR.equals(root.plan().processorCode())
                || !"1".equals(root.plan().processorVersion())) throw new IllegalArgumentException("quality root processor binding mismatch");
        active(context, root, clock);
        return root;
    }

    public static void active(FileParseProcessorContext context, FileParseUnitSnapshot snapshot, Clock clock) {
        var request = context.requireWorkspace().request();
        if (context.stageCode() != FileParseStageCode.EXTRACT || !scope(context).equals(snapshot.scope())
                || !Objects.equals(context.tenantId(), request.tenantId()) || !Objects.equals(context.sourceAppId(), request.sourceAppId())
                || !Objects.equals(context.requestId(), request.requestId()) || request.status() != FileParseRequestStatus.PROCESSING
                || snapshot.state() != FileParseUnitSnapshot.State.RUNNING || snapshot.generation() != request.versionNo()
                || snapshot.attempt() < 1 || snapshot.leaseUntil() == null || !snapshot.leaseUntil().isAfter(clock.instant())) {
            throw new IllegalArgumentException("quality execution scope, generation or active lease mismatch");
        }
    }

    public static void contextMatches(FileParseProcessorContext context, FileParseUnitSnapshot snapshot, ObjectMapper mapper) {
        var plan = snapshot.plan();
        if (!currentCode(context).equals(plan.unitCode())
                || !mapper.valueToTree(context.safeParameters()).equals(mapper.valueToTree(plan.parameters()))
                || !plan.businessHandlerCode().equals(context.safeInputs().get("businessHandlerCode"))
                || !plan.profileVersionId().toString().equals(context.safeInputs().get("profileVersionId"))) {
            throw new IllegalArgumentException("quality context differs from frozen unit configuration");
        }
        var workspace = context.requireWorkspace();
        var ids = workspace.artifacts().stream().map(artifact -> artifact.artifactId()).toList();
        if (ids.size() != plan.artifactIds().size() || !new HashSet<>(ids).equals(new HashSet<>(plan.artifactIds()))) {
            throw new IllegalArgumentException("quality workspace must contain exactly its frozen source artifacts");
        }
        for (var artifact : workspace.artifacts()) {
            if (!scope(context).equals(new FileParseExecutionScope(artifact.tenantId(), artifact.sourceAppId(), artifact.requestId()))) {
                throw new IllegalArgumentException("quality source artifact scope mismatch");
            }
        }
        var groups = workspace.groups();
        if (groups.size() != 1 || !groups.getFirst().groupId().equals(plan.groupId())
                || groups.getFirst().state() != FileParseGroupState.CONFIRMED
                || !scope(context).equals(new FileParseExecutionScope(groups.getFirst().tenantId(), groups.getFirst().sourceAppId(), groups.getFirst().requestId()))) {
            throw new IllegalArgumentException("quality workspace group differs from frozen group");
        }
        for (var item : workspace.groupItems()) {
            if (!plan.groupId().equals(item.groupId()) || !plan.artifactIds().contains(workspace.inputArtifactId(item.artifactId()))
                    || !scope(context).equals(new FileParseExecutionScope(item.tenantId(), item.sourceAppId(), item.requestId()))) {
                throw new IllegalArgumentException("quality group source binding mismatch");
            }
        }
        List<Long> groupedIds = workspace.groupItems().stream().map(item -> workspace.inputArtifactId(item.artifactId())).distinct().toList();
        if (!new HashSet<>(groupedIds).equals(new HashSet<>(plan.artifactIds()))) throw new IllegalArgumentException("quality group source references are incomplete");
    }
}
