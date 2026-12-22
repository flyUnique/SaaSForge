package io.saasforge.esign.application.command;

import io.saasforge.esign.domain.EsignProvider;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record HandleEsignCallbackCommand(EsignProvider provider, Map<String, String> headers,
                                         Map<String, List<String>> queryParameters, byte[] rawBody) {
    public HandleEsignCallbackCommand {
        Objects.requireNonNull(provider, "provider must not be null");
        headers = Map.copyOf(Objects.requireNonNull(headers, "headers must not be null"));
        queryParameters = copyQueryParameters(queryParameters);
        rawBody = Objects.requireNonNull(rawBody, "rawBody must not be null").clone();
        if (rawBody.length == 0) {
            throw new IllegalArgumentException("rawBody must not be empty");
        }
    }

    @Override public byte[] rawBody() { return rawBody.clone(); }
    @Override public String toString() { return "HandleEsignCallbackCommand[provider=" + provider + ", headerNames=" + headers.keySet() + ", queryParameterNames=" + queryParameters.keySet() + ", rawBody=<redacted>]"; }

    private static Map<String, List<String>> copyQueryParameters(Map<String, List<String>> queryParameters) {
        Objects.requireNonNull(queryParameters, "queryParameters must not be null");
        return queryParameters.entrySet().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                Map.Entry::getKey,
                entry -> List.copyOf(entry.getValue())
        ));
    }
}
