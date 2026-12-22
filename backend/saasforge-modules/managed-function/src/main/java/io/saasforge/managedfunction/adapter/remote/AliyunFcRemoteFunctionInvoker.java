package io.saasforge.managedfunction.adapter.remote;

import com.aliyun.fc20230330.Client;
import com.aliyun.fc20230330.models.InvokeFunctionHeaders;
import com.aliyun.fc20230330.models.InvokeFunctionRequest;
import com.aliyun.fc20230330.models.InvokeFunctionResponse;
import com.aliyun.teautil.models.RuntimeOptions;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;

import java.io.ByteArrayInputStream;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Alibaba Function Compute adapter. SDK credentials are owned by the supplied provider client. */
public final class AliyunFcRemoteFunctionInvoker implements RemoteFunctionInvoker {

    private static final int MAX_RESPONSE_BODY_BYTES = 1024 * 1024;

    private final Client client;
    private final ManagedFunctionEnvelopeCodec envelopeCodec;

    public AliyunFcRemoteFunctionInvoker(Client client, ManagedFunctionEnvelopeCodec envelopeCodec) {
        this.client = Objects.requireNonNull(client, "client must not be null");
        this.envelopeCodec = Objects.requireNonNull(envelopeCodec, "envelopeCodec must not be null");
    }

    @Override
    public ManagedFunctionTransport transport() {
        return ManagedFunctionTransport.ALIYUN_FC;
    }

    @Override
    public ManagedFunctionInvocationOutcome invoke(
            ManagedFunctionTargetSnapshot target,
            byte[] encodedEnvelope,
            boolean async,
            ManagedFunctionTransportHeaders headers
    ) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(encodedEnvelope, "encodedEnvelope must not be null");
        Objects.requireNonNull(headers, "headers must not be null");
        if (target.transport() != transport()) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "ALIYUN_FC_TARGET_INVALID", "Alibaba Function Compute target is invalid");
        }
        try {
            InvokeFunctionResponse response = client.invokeFunctionWithOptions(
                    target.functionName(),
                    new InvokeFunctionRequest()
                            .setQualifier(target.qualifier())
                            .setBody(new ByteArrayInputStream(encodedEnvelope)),
                    invocationHeaders(async, headers),
                    runtimeOptions(target)
            );
            return classifyResponse(async, response);
        } catch (Exception exception) {
            return ProviderInvocationExceptionClassifier.classifyAliyunFc(exception);
        }
    }

    private static InvokeFunctionHeaders invocationHeaders(
            boolean async,
            ManagedFunctionTransportHeaders headers
    ) {
        InvokeFunctionHeaders result = new InvokeFunctionHeaders().setXFcInvocationType(async ? "Async" : "Sync");
        headers.traceparent().ifPresent(traceparent -> result.setCommonHeaders(Map.of("traceparent", traceparent)));
        return result;
    }

    private ManagedFunctionInvocationOutcome classifyResponse(boolean async, InvokeFunctionResponse response) {
        if (response == null || response.getStatusCode() == null) {
            return ProviderInvocationExceptionClassifier.acceptanceUnknownAliyunFc();
        }
        int statusCode = response.getStatusCode();
        if (statusCode < 200 || statusCode >= 300) {
            return ProviderInvocationExceptionClassifier.classifyAliyunFcStatus(statusCode);
        }
        if (async) {
            if (statusCode != 202) {
                return ProviderInvocationExceptionClassifier.acceptanceUnknownAliyunFc();
            }
            return new ManagedFunctionInvocationOutcome.Accepted(providerRequestId(response.getHeaders()));
        }
        try {
            if (response.getBody() == null) {
                return ProviderInvocationExceptionClassifier.acceptanceUnknownAliyunFc();
            }
            byte[] responseBody = response.getBody().readNBytes(MAX_RESPONSE_BODY_BYTES + 1);
            if (responseBody.length > MAX_RESPONSE_BODY_BYTES) {
                return new ManagedFunctionInvocationOutcome.Rejected(
                        "ALIYUN_FC_RESPONSE_TOO_LARGE",
                        "Alibaba Function Compute response exceeds the allowed size"
                );
            }
            return new ManagedFunctionInvocationOutcome.Completed(
                    envelopeCodec.decodeResult(responseBody));
        } catch (Exception exception) {
            return ProviderInvocationExceptionClassifier.acceptanceUnknownAliyunFc();
        }
    }

    private static RuntimeOptions runtimeOptions(ManagedFunctionTargetSnapshot target) {
        long timeoutMillis = target.timeout().toMillis();
        if (timeoutMillis < 1 || timeoutMillis > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Alibaba Function Compute timeout is outside SDK bounds");
        }
        int timeout = Math.toIntExact(timeoutMillis);
        return new RuntimeOptions()
                .setAutoretry(false)
                .setMaxAttempts(1)
                .setConnectTimeout(timeout)
                .setReadTimeout(timeout);
    }

    private static String providerRequestId(Map<String, String> headers) {
        if (headers == null) {
            return null;
        }
        return headers.entrySet().stream()
                .filter(entry -> "x-fc-request-id".equals(entry.getKey().toLowerCase(Locale.ROOT)))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }
}
