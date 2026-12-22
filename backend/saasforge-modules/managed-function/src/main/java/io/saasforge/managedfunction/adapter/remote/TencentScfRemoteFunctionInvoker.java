package io.saasforge.managedfunction.adapter.remote;

import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import com.tencentcloudapi.scf.v20180416.ScfClient;
import com.tencentcloudapi.scf.v20180416.models.InvokeRequest;
import com.tencentcloudapi.scf.v20180416.models.InvokeResponse;
import com.tencentcloudapi.scf.v20180416.models.Result;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Tencent SCF adapter. SDK credentials are owned by the supplied provider client. */
public final class TencentScfRemoteFunctionInvoker implements RemoteFunctionInvoker {

    private static final int MAX_RESPONSE_BODY_BYTES = 1024 * 1024;

    private final ScfClient client;
    private final ManagedFunctionEnvelopeCodec envelopeCodec;

    public TencentScfRemoteFunctionInvoker(ScfClient client, ManagedFunctionEnvelopeCodec envelopeCodec) {
        this.client = Objects.requireNonNull(client, "client must not be null");
        this.envelopeCodec = Objects.requireNonNull(envelopeCodec, "envelopeCodec must not be null");
    }

    @Override
    public ManagedFunctionTransport transport() {
        return ManagedFunctionTransport.TENCENT_SCF;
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
                    "TENCENT_SCF_TRANSPORT_HEADERS_UNSUPPORTED",
                    "Tencent SCF SDK invocation does not expose a safe transport header carrier"
            );
        }
        if (target.transport() != transport()) {
            return new ManagedFunctionInvocationOutcome.Rejected(
                    "TENCENT_SCF_TARGET_INVALID", "Tencent SCF target is invalid");
        }
        try {
            InvokeRequest sdkRequest = new InvokeRequest();
            sdkRequest.setFunctionName(target.functionName());
            sdkRequest.setQualifier(target.qualifier());
            sdkRequest.setInvocationType(async ? "Event" : "RequestResponse");
            sdkRequest.setClientContext(new String(encodedEnvelope, StandardCharsets.UTF_8));
            InvokeResponse response = client.Invoke(sdkRequest);
            return classifyResponse(async, response);
        } catch (Exception exception) {
            return ProviderInvocationExceptionClassifier.classifyTencentScf(exception);
        }
    }

    private ManagedFunctionInvocationOutcome classifyResponse(boolean async, InvokeResponse response) {
        if (response == null) {
            return uncertain();
        }
        if (async) {
            if (response.getRequestId() == null || response.getRequestId().isBlank()) {
                return uncertain();
            }
            return new ManagedFunctionInvocationOutcome.Accepted(response.getRequestId());
        }
        Result result = response.getResult();
        if (result == null || !Long.valueOf(0L).equals(result.getInvokeResult()) || result.getRetMsg() == null) {
            return uncertain();
        }
        try {
            if (result.getRetMsg().length() > MAX_RESPONSE_BODY_BYTES) {
                return new ManagedFunctionInvocationOutcome.Rejected(
                        "TENCENT_SCF_RESPONSE_TOO_LARGE",
                        "Tencent SCF response exceeds the allowed size"
                );
            }
            byte[] responseBody = result.getRetMsg().getBytes(StandardCharsets.UTF_8);
            if (responseBody.length > MAX_RESPONSE_BODY_BYTES) {
                return new ManagedFunctionInvocationOutcome.Rejected(
                        "TENCENT_SCF_RESPONSE_TOO_LARGE",
                        "Tencent SCF response exceeds the allowed size"
                );
            }
            return new ManagedFunctionInvocationOutcome.Completed(
                    envelopeCodec.decodeResult(responseBody));
        } catch (Exception exception) {
            return uncertain();
        }
    }

    private static ManagedFunctionInvocationOutcome.AcceptanceUnknown uncertain() {
        return new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "Tencent SCF invocation response was uncertain");
    }
}
