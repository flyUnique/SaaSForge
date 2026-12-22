package io.saasforge.fileparsing.application.toolflow.compile;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult;
import tools.jackson.databind.JsonNode;

/** Frozen native receipt verification shared by coordination, child input binding and proof consumers. */
public final class FileParseFlowExpressionEvidence {
    private FileParseFlowExpressionEvidence() { }
    public static JsonNode require(FileParseFlowExpressionPlan plan,FileParseFlowExpressionResult result,String inputDigest) {
        var published=plan.expression();var receipt=result.receipt();
        if(!result.inputDigest().equals(inputDigest) || !result.bindingDigest().equals(plan.bindingDigest()) || result.resultType()!=published.resultType()
                || !receipt.providerCode().equals(published.definition().providerCode()) || !receipt.dialectVersion().equals(published.definition().dialectVersion())
                || !receipt.securityProfileVersion().equals(published.securityProfileVersion()) || !receipt.normalizedExpressionDigest().equals(published.normalizedExpressionDigest())
                || !receipt.policyDigest().equals(published.policyDigest()))throw new IllegalArgumentException("FLOW_EXPRESSION_EVIDENCE_DRIFT");
        return JsonContractSupport.strictMapper().valueToTree(result.value());
    }
}
