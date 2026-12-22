package io.saasforge.ocr.port;

import io.saasforge.ocr.domain.OcrNativeRecognitionCall;
import io.saasforge.ocr.domain.OcrProviderResult;
import java.math.BigDecimal;
import java.util.Optional;

/** Owned recognition facts; lookup never dispatches, renews or impersonates a caller. */
public interface OcrNativeRecognitionRepository {
    enum State { RESERVED, DISPATCHED, RETURNED, KNOWN_FAILED, UNKNOWN }
    record Quality(int fieldCount,int textBlockCount,int tableCount,int warningCount,BigDecimal meanConfidence) { }
    record Fact(Long id,OcrNativeRecognitionCall call,String producerToken,State state,OcrProviderResult result,
            String resultDigest,Quality quality,String failureCode,Boolean failureRetryable,String unknownCode) { }
    record Preparation(Fact fact,boolean firstPreparation) { }
    Preparation prepare(OcrNativeRecognitionCall call);
    Optional<Fact> find(Long tenantId,Long sourceAppId,Long id);
    boolean claim(Fact original);
    void returned(Fact original,OcrProviderResult result);
    void knownFailure(Fact original,String safeCode,boolean retryable);
    void unknown(Fact original,String safeCode);
}
