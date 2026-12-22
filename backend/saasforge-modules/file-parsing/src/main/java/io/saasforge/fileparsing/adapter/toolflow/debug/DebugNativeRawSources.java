package io.saasforge.fileparsing.adapter.toolflow.debug;

import io.saasforge.ai.port.AiNativeModelRepository;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.ocr.port.OcrNativeRecognitionRepository;
import java.util.Objects;
import java.util.Optional;

/** Checks decoded native bodies through owning ports; no provider, quota or File writes. */
public final class DebugNativeRawSources {
    private final Optional<OcrNativeRecognitionRepository> ocr;
    private final Optional<AiNativeModelRepository> ai;
    public DebugNativeRawSources(Optional<OcrNativeRecognitionRepository> ocr,Optional<AiNativeModelRepository> ai) {
        this.ocr=Objects.requireNonNull(ocr); this.ai=Objects.requireNonNull(ai);
    }
    public void verify(FileParseFlowScope scope,NativeReference reference,String checksum) {
        Object body;
        switch(reference.kind()) {
            case "OCR_RECOGNITION" -> {
                var fact=ocr.orElseThrow(DebugNativeRawSources::unavailable).find(scope.tenantId(),scope.sourceAppId(),reference.id())
                        .orElseThrow(DebugNativeRawSources::unavailable);
                require(fact.state()==OcrNativeRecognitionRepository.State.RETURNED,"DEBUG_FLOW_RAW_NATIVE_RETURN_REQUIRED");
                require(fact.call().tenantId().equals(scope.tenantId()) && fact.call().sourceAppId().equals(scope.sourceAppId())
                        && fact.call().target().bindingDigest().equals(reference.targetBindingDigest()),"DEBUG_FLOW_RAW_NATIVE_BINDING_DRIFT");
                body=fact.result();
            }
            case "AI_INVOCATION" -> {
                var fact=ai.orElseThrow(DebugNativeRawSources::unavailable).find(scope.tenantId(),scope.sourceAppId(),reference.id())
                        .orElseThrow(DebugNativeRawSources::unavailable);
                require(fact.state()==AiNativeModelRepository.State.RETURNED,"DEBUG_FLOW_RAW_NATIVE_RETURN_REQUIRED");
                require(fact.call().tenantId().equals(scope.tenantId()) && fact.call().sourceAppId().equals(scope.sourceAppId())
                        && fact.call().target().bindingDigest().equals(reference.targetBindingDigest()),"DEBUG_FLOW_RAW_NATIVE_BINDING_DRIFT");
                body=fact.result();
            }
            default -> throw unavailable();
        }
        require(body!=null && CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(body)).equals(checksum),"DEBUG_FLOW_RAW_BODY_DRIFT");
    }
    private static void require(boolean valid,String code) { if(!valid) throw new IllegalStateException(code); }
    private static IllegalStateException unavailable() { return new IllegalStateException("DEBUG_FLOW_RAW_NATIVE_SOURCE_UNAVAILABLE"); }
}
