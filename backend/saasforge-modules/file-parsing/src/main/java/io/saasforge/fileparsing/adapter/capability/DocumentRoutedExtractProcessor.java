package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class DocumentRoutedExtractProcessor implements FileParseStageProcessor {
    private final FileParseUnitExecutionService execution;
    private final FileParseExecutionUnitRepository units;
    private final ObjectMapper mapper;
    public DocumentRoutedExtractProcessor(FileParseUnitExecutionService execution,
            FileParseExecutionUnitRepository units, ObjectMapper mapper) {
        this.execution = Objects.requireNonNull(execution); this.units = Objects.requireNonNull(units); this.mapper = Objects.requireNonNull(mapper);
    }
    @Override public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder("document.routed-extract", "1", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(FileParseArtifactRole.INPUT))
                .outputRoles(Set.of(FileParseArtifactRole.OCR_RAW, FileParseArtifactRole.AI_RAW, FileParseArtifactRole.EVIDENCE,
                        FileParseArtifactRole.EXTRACTED_JSON)).build();
    }
    @Override public long maximumInputBytes() { return 20L * 1024 * 1024; }
    @Override public long maximumOutputBytes() { return 20L * 1024 * 1024; }
    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != FileParseStageCode.EXTRACT) throw new IllegalArgumentException("routed extraction stage mismatch");
        var scope = new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId());
        var groupOrders = context.requireWorkspace().groups().stream().collect(java.util.stream.Collectors.toMap(
                io.saasforge.fileparsing.core.workspace.FileParseGroup::groupId,
                io.saasforge.fileparsing.core.workspace.FileParseGroup::groupOrder));
        var plans = units.findByRequest(scope).stream().map(FileParseUnitSnapshot::plan)
                .sorted(java.util.Comparator.comparingInt((io.saasforge.fileparsing.core.flow.FileParseUnitPlan plan) ->
                        groupOrders.getOrDefault(plan.groupId(), Integer.MAX_VALUE)).thenComparing(
                        io.saasforge.fileparsing.core.flow.FileParseUnitPlan::unitCode)).toList();
        return execute(context,plans);
    }
    /** The caller supplies actual native plans; the same owning UNIT service freezes and supervises the batch. */
    public FileParseProcessorResult execute(FileParseProcessorContext context,List<io.saasforge.fileparsing.core.flow.FileParseUnitPlan> plans) {
        if(context.stageCode()!=FileParseStageCode.EXTRACT)throw new IllegalArgumentException("routed extraction stage mismatch");
        var results = io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(execution.execute(context,List.copyOf(plans)));
        List<Map<String, Object>> candidates = new ArrayList<>();
        List<Long> artifacts = new ArrayList<>();
        Map<String, Integer> qualityScores = new LinkedHashMap<>();
        Map<Long, io.saasforge.fileparsing.core.workspace.FileParseIssue> issues = new LinkedHashMap<>();
        for (var result : results) {
            JsonNode candidate;
            JsonNode grouped = result.result().path(FileParseCandidateGroupPayloads.EXTRACTED);
            if (grouped.isArray()) {
                if (grouped.size() != 1 || !grouped.get(0).path("groupId").asText().equals(result.plan().groupId().toString())) {
                    throw new IllegalArgumentException("unit result must belong to its frozen document group");
                }
                candidate = grouped.get(0).path("candidate");
            } else candidate = result.result().path("extractedCandidate");
            if (!candidate.isObject()) throw new IllegalArgumentException("unit extraction must produce an object candidate");
            candidates.add(Map.of("unitCode", result.plan().unitCode(), "groupId", result.plan().groupId().toString(),
                    "candidate", candidate.deepCopy()));
            int unitQuality = io.saasforge.fileparsing.core.business.FileParseCandidateMetadata.qualityScore(
                    result.result().get("qualityScore"));
            qualityScores.merge(result.plan().groupId().toString(), unitQuality, Math::min);
            artifacts.addAll(result.createdArtifactIds());
            JsonNode retainedIssues = result.result().path("_fileParseUnitIssues");
            if (!retainedIssues.isMissingNode()) {
                List<io.saasforge.fileparsing.core.workspace.FileParseIssue> restored = mapper.convertValue(retainedIssues,
                        new tools.jackson.core.type.TypeReference<List<io.saasforge.fileparsing.core.workspace.FileParseIssue>>() { });
                for (var issue : restored) {
                    if (!context.tenantId().equals(issue.tenantId()) || !context.sourceAppId().equals(issue.sourceAppId())
                            || !context.requestId().equals(issue.requestId())
                            || issue.groupId() != null && !result.plan().groupId().equals(issue.groupId())) {
                        throw new IllegalArgumentException("unit issue belongs to another execution scope");
                    }
                    var previous = issues.putIfAbsent(issue.issueId(), issue);
                    if (previous != null && !previous.equals(issue)) throw new IllegalArgumentException("unit issue identity conflict");
                }
            }
        }
        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        output.remove(FileParseCandidateGroupPayloads.EXTRACTED); output.remove("extractedCandidate");
        output.put("extractedUnitCandidates", List.copyOf(candidates));
        output.put("executionUnitCount", results.size());
        output.put("groupQualityScores", Map.copyOf(qualityScores));
        return new FileParseProcessorResult(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED,
                output, List.copyOf(issues.values())).withCreatedArtifactIds(artifacts.stream().distinct().toList());
    }
}
