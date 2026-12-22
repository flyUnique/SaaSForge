package io.saasforge.fileparsing.application.toolflow.runtime.control;

import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import tools.jackson.databind.JsonNode;

public final class FallbackControl {
    public boolean qualityAllows(FileParseFlowNodeDefinition.Acceptance rule,JsonNode value,FileParseFlowRuntimeRecords.QualityEvidence facts) {
        if(facts!=null && facts.hardBlocked())throw new IllegalArgumentException("FLOW_HARD_QUALITY_BLOCK");
        if(rule==null)return true;
        for(String path:rule.requiredPaths())if(value.at(path).isMissingNode() || value.at(path).isNull())return false;
        if(rule.minimumFieldCount()!=null && (facts==null || facts.fieldCount()<rule.minimumFieldCount()))return false;
        if(rule.minimumTextLength()!=null && (facts==null || facts.textLength()<rule.minimumTextLength()))return false;
        return rule.minimumConfidence()==null || facts!=null && facts.confidence()!=null && facts.confidence().compareTo(rule.minimumConfidence())>=0;
    }
    public boolean mayContinue(FileParseFlowNodeDefinition.ContinueOn rule,FileParseFlowRuntimeRecords.FailureSummary summary) {
        if(summary.qualityRejected() && !rule.qualityRejected())return false;
        if(summary.kinds().stream().anyMatch(kind -> kind!=FileParseToolResult.FailureKind.CONTENT))return false;
        return (summary.qualityRejected() || !summary.contentReasons().isEmpty()) && rule.contentReasons().containsAll(summary.contentReasons());
    }
}
