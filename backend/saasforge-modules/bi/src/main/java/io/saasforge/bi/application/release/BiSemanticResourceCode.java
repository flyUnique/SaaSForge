package io.saasforge.bi.application.release;

import io.saasforge.bi.domain.version.BiContractSupport;

/** A semantic code is unique within its Dataset, never across the whole App. */
public record BiSemanticResourceCode(String datasetCode, String semanticCode) {
    public BiSemanticResourceCode {
        BiContractSupport.requireCode(datasetCode, "datasetCode");
        BiContractSupport.requireCode(semanticCode, "semanticCode");
    }

    public static BiSemanticResourceCode parse(String qualifiedCode) {
        if (qualifiedCode == null) {
            throw new IllegalArgumentException("BI_SEMANTIC_RESOURCE_CODE_INVALID");
        }
        String[] parts = qualifiedCode.split("\\.", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException("BI_SEMANTIC_RESOURCE_CODE_INVALID");
        }
        return new BiSemanticResourceCode(parts[0], parts[1]);
    }

    public String qualifiedCode() {
        return datasetCode + "." + semanticCode;
    }
}
