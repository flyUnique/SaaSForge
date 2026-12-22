package io.saasforge.fileparsing.core.toolflow.nativecall;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Frozen dispatch coordinates; credentials, URLs and raw payloads remain in the owning capability. */
public record NativeCallPlan(String nativeKind, String targetCode, String targetVersion,
        String targetBindingDigest, String inputDigest, String purpose, int ordinal, Instant deadline) {
    public NativeCallPlan {
        if (nativeKind == null || !nativeKind.matches("[A-Z][A-Z0-9_]{0,63}")) throw new IllegalArgumentException("native kind is required");
        targetCode = FileParseFlowContracts.code(targetCode); targetVersion = FileParseFlowContracts.version(targetVersion);
        targetBindingDigest = FileParseFlowContracts.digest(targetBindingDigest); inputDigest = FileParseFlowContracts.digest(inputDigest);
        purpose = FileParseFlowContracts.id(purpose); deadline=io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(deadline);
        if (ordinal < 1 || ordinal > 10000) throw new IllegalArgumentException("bounded native call ordinal required");
    }
    public String slot() { return purpose + ":" + ordinal; }
    public String digest() {
        return CanonicalJson.sha256Hex(new JsonMapper().valueToTree(Map.of("kind",nativeKind,"target",targetCode,
                "version",targetVersion,"binding",targetBindingDigest,"input",inputDigest,"purpose",purpose,"ordinal",ordinal,"deadline",deadline.toString())));
    }
}
