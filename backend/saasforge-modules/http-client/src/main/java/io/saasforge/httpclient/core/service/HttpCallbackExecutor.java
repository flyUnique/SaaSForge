package io.saasforge.httpclient.core.service;

import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.core.model.HttpCallRequest;

import java.util.Map;

/** Shared bounded HTTP execution; trigger ownership belongs to each caller. */
public final class HttpCallbackExecutor {
    private final HttpInvocationService invocations;

    public HttpCallbackExecutor(HttpInvocationService invocations) { this.invocations = invocations; }

    public AsyncJobResult execute(HttpCallContext context, HttpCallRequest request) {
        try {
            var response = invocations.invoke(context, request);
            var result = Map.<String, Object>of("statusCode", response.statusCode(), "durationMillis", response.durationMillis(),
                    "responseDigest", Sha256Digests.bytes(response.body()));
            return response.statusCode() >= 200 && response.statusCode() < 300
                    ? AsyncJobResult.success(result) : AsyncJobResult.failure("http callback returned " + response.statusCode());
        } catch (HttpCallException failure) {
            return AsyncJobResult.permanentFailure(failure.errorCode(), failure.statusCode() == null ? Map.of() : Map.of("statusCode", failure.statusCode()));
        } catch (Exception failure) {
            return AsyncJobResult.permanentFailure("HTTP_OUTCOME_UNKNOWN");
        }
    }
}
