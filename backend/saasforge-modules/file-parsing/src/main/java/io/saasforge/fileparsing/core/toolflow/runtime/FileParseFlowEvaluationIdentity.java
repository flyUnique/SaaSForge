package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Map;

public final class FileParseFlowEvaluationIdentity {
    private FileParseFlowEvaluationIdentity() { }
    public static String key(String node,String slot,String input,long generation,int attempt) {
        if(generation<1 || attempt<0)throw new IllegalArgumentException("invalid evaluation epoch");
        return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(Map.of("node",FileParseFlowContracts.digest(node),"slot",slot,
                "input",FileParseFlowContracts.digest(input),"generation",generation,"attempt",attempt)));
    }
}
