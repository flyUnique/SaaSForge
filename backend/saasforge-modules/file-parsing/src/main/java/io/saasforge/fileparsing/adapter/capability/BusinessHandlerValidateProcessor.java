package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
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
import java.util.Map;
import java.util.Set;

public class BusinessHandlerValidateProcessor implements FileParseStageProcessor {

    private final BusinessHandlerProcessorSupport support;

    @Override
    public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
        return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder(
                        "business-handler.validate", "1", FileParseStageCode.BUSINESS_VALIDATE)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .inputRoles(Set.of(io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.EXTRACTED_JSON))
                .build();
    }

    public BusinessHandlerValidateProcessor(
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            ObjectMapper objectMapper
    ) {
        this.support = new BusinessHandlerProcessorSupport(businessHandlerRegistry, objectMapper);
    }

    public BusinessHandlerValidateProcessor(FileParseBusinessHandlerRegistry handlers, ObjectMapper mapper,
            io.saasforge.fileparsing.port.FileParseDocumentProfilePort profiles) {
        this.support = new BusinessHandlerProcessorSupport(handlers, mapper, profiles);
    }

    public BusinessHandlerValidateProcessor(FileParseBusinessHandlerRegistry handlers, ObjectMapper mapper,
            io.saasforge.fileparsing.port.FileParseDocumentProfilePort profiles,
            io.saasforge.fileparsing.port.FileParseAiExecutionContextResolver contexts) {
        this.support = new BusinessHandlerProcessorSupport(handlers, mapper, profiles, contexts);
    }

    @Override
    public String processorCode() {
        return "business-handler.validate";
    }

    @Override
    public String processorVersion() {
        return "1";
    }

    @Override
    public FileParseStageCode stageCode() {
        return FileParseStageCode.BUSINESS_VALIDATE;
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
        return 1024L * 1024L;
    }

    @Override
    public long maximumOutputBytes() {
        return 1024L * 1024L;
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != stageCode()) {
            throw new IllegalArgumentException("business validate processor received wrong stage");
        }
        Map<String, Object> inputs = context.safeInputs();
        var businessContext = support.businessContext(context, inputs);
        var authorized = new java.util.HashSet<String>();
        boolean validationPassed = true;
        int issueCount = 0;
        var persistedIssues = new ArrayList<io.saasforge.fileparsing.core.workspace.FileParseIssue>();
        for (BusinessHandlerProcessorSupport.GroupCandidateView candidate : support.candidateViews(context, inputs)) {
            FileParseBusinessHandler handler = support.handler(context, candidate, businessContext, authorized);
            var profileIssues = support.profileIssues(context, candidate);
            validationPassed &= profileIssues.isEmpty();
            issueCount += profileIssues.size();
            persistedIssues.addAll(support.persistIssues(context, candidate.groupId(), profileIssues));
            BusinessValidationResult result = handler.validate(
                    businessContext,
                    support.businessReference(context),
                    candidate.candidate()
            );
            validationPassed &= result.validationPassed();
            issueCount += BusinessHandlerProcessorSupport.issueCount(result.issues());
            persistedIssues.addAll(support.persistIssues(context, candidate.groupId(), result.issues()));
        }
        Map<String, Object> output = new LinkedHashMap<>(inputs);
        output.put("businessValidationPassed", validationPassed);
        output.put("businessValidationIssueCount", issueCount);
        return new FileParseProcessorResult(
                FileParseStageOutcome.SUCCEEDED,
                output,
                persistedIssues
        );
    }
}
