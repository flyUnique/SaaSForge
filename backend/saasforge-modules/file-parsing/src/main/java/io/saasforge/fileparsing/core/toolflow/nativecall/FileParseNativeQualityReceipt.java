package io.saasforge.fileparsing.core.toolflow.nativecall;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import java.math.BigDecimal;
import tools.jackson.databind.JsonNode;

/** Quality-only projection of an actual known native return, never a second effect source or a RAW copy. */
public record FileParseNativeQualityReceipt(String version,String nativeKind,String knownResultDigest,String nativeResultDigest,
        int textLength,BigDecimal confidence) {
    public FileParseNativeQualityReceipt {
        if(!"native-quality/v1".equals(version) || !"OCR_RECOGNITION".equals(nativeKind) || textLength<0
                || confidence!=null && (confidence.signum()<0 || confidence.compareTo(BigDecimal.ONE)>0))
            throw new IllegalArgumentException("FLOW_NATIVE_QUALITY_RECEIPT_INVALID");
        knownResultDigest=FileParseFlowContracts.digest(knownResultDigest);nativeResultDigest=FileParseFlowContracts.digest(nativeResultDigest);
    }
    public static FileParseNativeQualityReceipt from(NativeReference reference,NativeCallOutcome.KnownReturned known) {
        if(!reference.equals(known.reference()))throw new IllegalArgumentException("FLOW_NATIVE_QUALITY_REFERENCE_DRIFT");
        if(!"OCR_RECOGNITION".equals(reference.kind()))return null;
        var value=known.value();var quality=value.path("quality");var length=value.path("textLength");
        // Controlled/custom native sources without this owning metadata grant no confidence observation.
        if(!quality.isObject() || length.isMissingNode())return null;
        if(!reference.id().toString().equals(value.path("recognitionId").asString()) || !length.isIntegralNumber()
                || !length.canConvertToInt() || length.intValue()<0 || !quality.has("meanConfidence"))
            throw new IllegalArgumentException("FLOW_NATIVE_QUALITY_RECEIPT_INVALID");
        var confidence=quality.path("meanConfidence");
        if(!confidence.isNull() && !confidence.isNumber())throw new IllegalArgumentException("FLOW_NATIVE_QUALITY_RECEIPT_INVALID");
        return new FileParseNativeQualityReceipt("native-quality/v1",reference.kind(),CanonicalJson.sha256Hex(value),
                value.path("resultDigest").asString(),length.intValue(),confidence.isNull()?null:confidence.decimalValue());
    }
    public static void attach(java.util.Map<String,Object> evidence,NativeCallOutcome.KnownReturned known) {
        var receipt=from(known.reference(),known);if(receipt!=null)evidence.put("nativeQuality",receipt);
    }
    public static boolean matches(NativeReference reference,NativeCallOutcome.KnownReturned known,JsonNode supplied) {
        var expected=from(reference,known);
        return expected==null?supplied.isMissingNode() || supplied.isNull():JsonContractSupport.canonicalTree(
                JsonContractSupport.strictMapper().valueToTree(expected)).equals(JsonContractSupport.canonicalTree(supplied));
    }
}
