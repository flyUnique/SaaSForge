package io.saasforge.ocr.port;

import io.saasforge.ocr.domain.OcrExecutionProfile;
import io.saasforge.ocr.domain.OcrProviderResult;
import java.util.function.Supplier;

/** Caller-owned resource admission after exact server routing, before any provider call. */
@FunctionalInterface
public interface OcrResourceDispatch {
    @FunctionalInterface
    interface Owned {
        OcrProviderResult execute(String providerCode, OcrExecutionProfile profile,
                java.util.function.Function<io.saasforge.common.http.ProviderHttpCredentials.Attempt, OcrProviderResult> call);
    }

    OcrProviderResult execute(String providerCode, OcrExecutionProfile profile, Supplier<OcrProviderResult> call);
}
