package io.saasforge.managedfunction.adapter.remote;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.huaweicloud.sdk.functiongraph.v2.FunctionGraphClient;
import com.huaweicloud.sdk.functiongraph.v2.model.AsyncInvokeFunctionRequest;
import com.huaweicloud.sdk.functiongraph.v2.model.AsyncInvokeFunctionResponse;
import com.huaweicloud.sdk.functiongraph.v2.model.InvokeFunctionRequest;
import com.huaweicloud.sdk.functiongraph.v2.model.InvokeFunctionResponse;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

/** Huawei FunctionGraph adapter. The target function name is the validated full function URN. */
public final class HuaweiFunctionGraphRemoteFunctionInvoker implements RemoteFunctionInvoker {

    private static final TypeReference<Map<String, Object>> ENVELOPE_MAP = new TypeReference<>() { };
    private static final int MAX_RESPONSE_BODY_BYTES = 1024 * 1024;

    private final FunctionGraphClient client;
    private final ManagedFunctionEnvelopeCodec envelopeCodec;
    private final ObjectMapper objectMapper;

    public HuaweiFunctionGraphRemoteFunctionInvoker(
            FunctionGraphClient client,
            ManagedFunctionEnvelopeCodec envelopeCodec,
            ObjectMapper objectMapper
    ) {
        this.client = Objects.requireNonNull(client, "client must not be null");
        this.envelopeCodec = Objects.requireNonNull(envelopeCodec, "envelopeCodec must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public ManagedFunctionTransport transport() {
        return ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH;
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
        if (!headers.isEmpty()) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "HUAWEI_FUNCTIONGRAPH_TRANSPORT_HEADERS_UNSUPPORTED",
                    "Huawei FunctionGraph SDK invocation does not expose a safe transport header carrier"
            );
        }
        if (target.transport() != transport()) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "HUAWEI_FUNCTIONGRAPH_TARGET_INVALID", "Huawei FunctionGraph target is invalid");
        }
        Map<String, Object> envelope;
        try {
            envelope = objectMapper.readValue(encodedEnvelope, ENVELOPE_MAP);
        } catch (Exception exception) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "HUAWEI_FUNCTIONGRAPH_ENVELOPE_INVALID", "Huawei FunctionGraph envelope is invalid");
        }
        try {
            if (async) {
                AsyncInvokeFunctionResponse response = client.asyncInvokeFunction(new AsyncInvokeFunctionRequest()
                        .withFunctionUrn(target.functionName())
                        .withBody(envelope));
                if (response == null) {
                    return uncertain();
                }
                if (response.getRequestId() == null || response.getRequestId().isBlank()) {
                    return uncertain();
                }
                return new ManagedFunctionInvocationOutcome.Accepted(response.getRequestId());
            }
            InvokeFunctionResponse response = client.invokeFunction(new InvokeFunctionRequest()
                    .withFunctionUrn(target.functionName())
                    .withBody(envelope));
            if (response == null) {
                return uncertain();
            }
            if (response.getStatus() != null && (response.getStatus() < 200 || response.getStatus() >= 300)) {
                return ProviderInvocationExceptionClassifier.classifyHuaweiFunctionGraphStatus(response.getStatus());
            }
            if (response.getResult() == null) {
                return uncertain();
            }
            if (response.getResult().length() > MAX_RESPONSE_BODY_BYTES) {
                return new ManagedFunctionInvocationOutcome.Rejected(
                        "HUAWEI_FUNCTIONGRAPH_RESPONSE_TOO_LARGE",
                        "Huawei FunctionGraph response exceeds the allowed size"
                );
            }
            byte[] responseBody = response.getResult().getBytes(StandardCharsets.UTF_8);
            if (responseBody.length > MAX_RESPONSE_BODY_BYTES) {
                return new ManagedFunctionInvocationOutcome.Rejected(
                        "HUAWEI_FUNCTIONGRAPH_RESPONSE_TOO_LARGE",
                        "Huawei FunctionGraph response exceeds the allowed size"
                );
            }
            return new ManagedFunctionInvocationOutcome.Completed(
                    envelopeCodec.decodeResult(responseBody));
        } catch (Exception exception) {
            return ProviderInvocationExceptionClassifier.classifyHuaweiFunctionGraph(exception);
        }
    }

    private static ManagedFunctionInvocationOutcome.AcceptanceUnknown uncertain() {
        return new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "Huawei FunctionGraph invocation response was uncertain");
    }
}
