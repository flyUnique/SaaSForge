package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.port.FileParseStageProcessor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class BusinessHandlerMatchProcessor implements FileParseStageProcessor {

    private final BusinessHandlerProcessorSupport support;
    private final FileParsePostQualityService quality;
    private final ObjectMapper mapper;

    @Override
    public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
        return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder(
                        "business-handler.match", "2", FileParseStageCode.BUSINESS_MATCH)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EXTRACTED_JSON))
                .outputRoles(Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EVIDENCE,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.OCR_RAW,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.AI_RAW,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EXTRACTED_JSON))
                .safeParameters(io.saasforge.fileparsing.core.quality.PostQualityConfiguration.schema(mapper))
                .build();
    }

    public BusinessHandlerMatchProcessor(FileParseBusinessHandlerRegistry handlers, ObjectMapper mapper,
            io.saasforge.fileparsing.port.FileParseDocumentProfilePort profiles,
            io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver contexts,
            FileParsePostQualityService quality) {
        this.support = new BusinessHandlerProcessorSupport(handlers, mapper, profiles, contexts);
        this.quality = java.util.Objects.requireNonNull(quality);
        this.mapper = java.util.Objects.requireNonNull(mapper);
    }

    @Override
    public String processorCode() {
        return "business-handler.match";
    }

    @Override
    public String processorVersion() {
        return "2";
    }

    @Override
    public FileParseStageCode stageCode() {
        return FileParseStageCode.BUSINESS_MATCH;
    }

    @Override
    public Set<FileParseExecutionTarget> allowedTargets() {
        return Set.of(FileParseExecutionTarget.IN_PROCESS);
    }

    @Override
    public boolean skippable() {
        return false;
    }

    @Override
    public long maximumInputBytes() {
        return 20L * 1024L * 1024L;
    }

    @Override
    public long maximumOutputBytes() {
        return 20L * 1024L * 1024L;
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != stageCode()) {
            throw new IllegalArgumentException("business match processor received wrong stage");
        }
        var businessContext = support.businessContext(context, context.safeInputs());
        var prepared = quality.prepare(context, input -> {
            var decisions = new ArrayList<FileParsePostQualityService.GroupDecision>();
            var authorizedForAssessment = new java.util.HashSet<String>();
            for (var candidate : support.candidateViews(context, input.payload())) {
                var handler = support.handler(context, candidate, businessContext, authorizedForAssessment);
                var sourceUnits = input.selected().entrySet().stream()
                        .filter(entry -> java.util.Objects.equals(candidate.groupId(), entry.getValue().plan().groupId()))
                        .map(entry -> new io.saasforge.fileparsing.core.quality.FileParseQualityView.Unit(entry.getKey(),
                                entry.getValue().plan().artifactIds(), entry.getValue().resultDigest())).toList();
                var pending = input.pending().stream().filter(value -> java.util.Objects.equals(candidate.groupId(), value.groupId())).toList();
                var view = new io.saasforge.fileparsing.core.quality.FileParseQualityView(candidate.candidate(), sourceUnits, pending);
                decisions.add(new FileParsePostQualityService.GroupDecision(candidate.groupId(),
                        handler.assessQuality(businessContext, support.businessReference(context), view)));
            }
            return List.copyOf(decisions);
        });
        Map<String, Object> inputs = prepared.payload();
        var authorized = new java.util.HashSet<String>();
        boolean businessMatched = true;
        int issueCount = 0;
        var persistedIssues = new ArrayList<io.saasforge.fileparsing.core.workspace.FileParseIssue>();
        for (BusinessHandlerProcessorSupport.GroupCandidateView candidate : support.candidateViews(context, inputs)) {
            FileParseBusinessHandler handler = support.handler(context, candidate, businessContext, authorized);
            BusinessMatchResult result = handler.match(
                    businessContext,
                    support.businessReference(context),
                    candidate.candidate()
            );
            businessMatched &= result.businessMatched();
            issueCount += BusinessHandlerProcessorSupport.issueCount(result.issues());
            persistedIssues.addAll(support.persistIssues(context, candidate.groupId(), result.issues()));
        }
        Map<String, Object> output = new LinkedHashMap<>(inputs);
        output.put("businessMatched", businessMatched);
        output.put("businessMatchIssueCount", issueCount);
        return new FileParseProcessorResult(
                FileParseStageOutcome.SUCCEEDED,
                output,
                persistedIssues
        ).withCreatedArtifactIds(prepared.artifactIds());
    }
}
