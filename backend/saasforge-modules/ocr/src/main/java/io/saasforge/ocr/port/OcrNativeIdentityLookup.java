package io.saasforge.ocr.port;

import java.util.Optional;

/** Recovery lookup never reserves, dispatches or changes the original native caller. */
@FunctionalInterface
public interface OcrNativeIdentityLookup {
    Optional<OcrNativeRecognitionRepository.Fact> findByIdentity(Long tenantId,Long sourceAppId,String callIdentity);
}
