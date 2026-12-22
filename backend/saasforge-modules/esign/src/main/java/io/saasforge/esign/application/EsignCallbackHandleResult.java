package io.saasforge.esign.application;

import io.saasforge.esign.domain.EsignCallbackProcessedResult;

import java.util.Objects;

public record EsignCallbackHandleResult(
        boolean duplicate,
        EsignCallbackProcessedResult processedResult,
        Long flowId,
        Long archiveJobId
) {

    public EsignCallbackHandleResult {
        Objects.requireNonNull(processedResult, "processedResult must not be null");
    }
}
