package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import java.util.Map;

/** Attempts are execution facts, not part of a logical node identity. */
public final class FileParseFlowNodeIdentity {
    private FileParseFlowNodeIdentity() { }
    public static String key(String planDigest,String path,Map<String,String> ancestorItems) {
        return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(Map.of("plan",FileParseFlowContracts.digest(planDigest),
                "path",FileParseFlowContracts.text(path,"node path"),"items",Map.copyOf(ancestorItems))));
    }
}
