package io.saasforge.managedfunction.adapter.remote;

import tools.jackson.databind.ObjectMapper;
import com.huaweicloud.sdk.core.exception.ClientRequestException;
import com.huaweicloud.sdk.core.exception.SdkException;
import com.huaweicloud.sdk.functiongraph.v2.FunctionGraphClient;
import com.huaweicloud.sdk.functiongraph.v2.model.AsyncInvokeFunctionRequest;
import com.huaweicloud.sdk.functiongraph.v2.model.AsyncInvokeFunctionResponse;
import com.huaweicloud.sdk.functiongraph.v2.model.InvokeFunctionRequest;
import com.huaweicloud.sdk.functiongraph.v2.model.InvokeFunctionResponse;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker.ManagedFunctionInvocationOutcome;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HuaweiFunctionGraphRemoteFunctionInvokerTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private static final ManagedFunctionEnvelopeCodec ENVELOPE_CODEC = new ManagedFunctionEnvelopeCodec(OBJECT_MAPPER);
    private static final String FUNCTION_URN = "urn:fss:ap-southeast-1:project:function:default:managed-function";

    @Test
    void asyncUsesConfiguredFunctionUrnAndEnvelopeMap() throws Exception {
        FunctionGraphClient sdkClient = mock(FunctionGraphClient.class);
        AsyncInvokeFunctionResponse response = new AsyncInvokeFunctionResponse();
        response.setRequestId("huawei-request-1");
        when(sdkClient.asyncInvokeFunction(any())).thenReturn(response);
        HuaweiFunctionGraphRemoteFunctionInvoker invoker = invoker(sdkClient);

        ManagedFunctionInvocationOutcome outcome = invoker.invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(InvocationMode.ASYNC),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        ArgumentCaptor<AsyncInvokeFunctionRequest> requestCaptor = ArgumentCaptor.forClass(AsyncInvokeFunctionRequest.class);
        verify(sdkClient).asyncInvokeFunction(requestCaptor.capture());
        assertThat(requestCaptor.getValue().getFunctionUrn()).isEqualTo(FUNCTION_URN);
        assertThat(requestCaptor.getValue().getBody()).containsEntry("schemaVersion", "v1");
        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.Accepted("huawei-request-1"));
    }

    @Test
    void syncParsesFunctionResultAsCompleted() throws Exception {
        FunctionGraphClient sdkClient = mock(FunctionGraphClient.class);
        InvokeFunctionResponse response = new InvokeFunctionResponse();
        response.setResult("""
                {
                  "schemaVersion": "v1",
                  "functionCode": "demo.echo",
                  "invocationCode": "inv-1",
                  "executionStatus": "COMPLETED",
                  "runtimeRequestId": "runtime-1",
                  "output": {"message": "hello"},
                  "error": null
                }
                """);
        when(sdkClient.invokeFunction(any())).thenReturn(response);

        ManagedFunctionInvocationOutcome outcome = invoker(sdkClient).invoke(target(InvocationMode.SYNC),
                encodedEnvelope(InvocationMode.SYNC),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isInstanceOf(ManagedFunctionInvocationOutcome.Completed.class);
        ManagedFunctionInvokeResult result = ((ManagedFunctionInvocationOutcome.Completed) outcome).result();
        assertThat(result.executionStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(result.output()).containsEntry("message", "hello");
    }

    @Test
    void explicitSyncClientResponseIsRejected() throws Exception {
        FunctionGraphClient sdkClient = mock(FunctionGraphClient.class);
        InvokeFunctionResponse response = new InvokeFunctionResponse();
        response.setStatus(404);
        response.setResult("not-found");
        when(sdkClient.invokeFunction(any())).thenReturn(response);

        assertThat(invoker(sdkClient).invoke(target(InvocationMode.SYNC),
                encodedEnvelope(InvocationMode.SYNC),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty()))
                .isInstanceOf(ManagedFunctionInvocationOutcome.Rejected.class);
    }

    @Test
    void syncExplicitAuthenticationStatusIsRejectedBeforeCheckingEmptyResult() throws Exception {
        FunctionGraphClient sdkClient = mock(FunctionGraphClient.class);
        InvokeFunctionResponse response = new InvokeFunctionResponse();
        response.setStatus(401);
        when(sdkClient.invokeFunction(any())).thenReturn(response);

        assertThat(invoker(sdkClient).invoke(target(InvocationMode.SYNC),
                encodedEnvelope(InvocationMode.SYNC),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty()))
                .isInstanceOf(ManagedFunctionInvocationOutcome.Rejected.class);
    }

    @Test
    void syncConflictStatusIsUnknownRatherThanRejected() throws Exception {
        FunctionGraphClient sdkClient = mock(FunctionGraphClient.class);
        InvokeFunctionResponse response = new InvokeFunctionResponse();
        response.setStatus(409);
        response.setResult("conflict");
        when(sdkClient.invokeFunction(any())).thenReturn(response);

        assertThat(invoker(sdkClient).invoke(target(InvocationMode.SYNC),
                encodedEnvelope(InvocationMode.SYNC),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty()))
                .isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                        "Huawei FunctionGraph invocation response was uncertain"));
    }

    @Test
    void asyncMissingRequestIdIsUnknown() throws Exception {
        FunctionGraphClient sdkClient = mock(FunctionGraphClient.class);
        when(sdkClient.asyncInvokeFunction(any())).thenReturn(new AsyncInvokeFunctionResponse());

        assertThat(invoker(sdkClient).invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(InvocationMode.ASYNC),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty()))
                .isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                        "Huawei FunctionGraph invocation response was uncertain"));
    }

    @Test
    void explicitNotFoundResponseIsRejected() throws Exception {
        FunctionGraphClient sdkClient = mock(FunctionGraphClient.class);
        when(sdkClient.asyncInvokeFunction(any())).thenThrow(new ClientRequestException(
                404, "FunctionNotFound", "secret", "request-1"));

        assertThat(invoker(sdkClient).invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(InvocationMode.ASYNC),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty()))
                .isInstanceOf(ManagedFunctionInvocationOutcome.Rejected.class);
    }

    @Test
    void ambiguousTransportFailureIsUnknownWithoutProviderDetails() throws Exception {
        FunctionGraphClient sdkClient = mock(FunctionGraphClient.class);
        when(sdkClient.asyncInvokeFunction(any())).thenThrow(new SdkException("token=secret"));

        ManagedFunctionInvocationOutcome outcome = invoker(sdkClient).invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(InvocationMode.ASYNC),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "Huawei FunctionGraph invocation response was uncertain"));
        assertThat(outcome.toString()).doesNotContain("token=secret");
    }

    @Test
    void rejectsTraceparentBecauseSdkRequestHasNoHeaderCarrier() throws Exception {
        ManagedFunctionInvocationOutcome outcome = invoker(mock(FunctionGraphClient.class)).invoke(target(InvocationMode.SYNC),
                encodedEnvelope(InvocationMode.SYNC),
                false,
                ManagedFunctionTransportHeaders.ofTraceparent(
                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
                ));

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.Rejected(
                "HUAWEI_FUNCTIONGRAPH_TRANSPORT_HEADERS_UNSUPPORTED",
                "Huawei FunctionGraph SDK invocation does not expose a safe transport header carrier"
        ));
    }

    private static HuaweiFunctionGraphRemoteFunctionInvoker invoker(FunctionGraphClient sdkClient) {
        return new HuaweiFunctionGraphRemoteFunctionInvoker(sdkClient, ENVELOPE_CODEC, OBJECT_MAPPER);
    }

    private static ManagedFunctionTargetSnapshot target(InvocationMode mode) {
        return new ManagedFunctionTargetSnapshot(
                "huawei",
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.HUAWEI_FUNCTIONGRAPH,
                ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH,
                mode,
                1,
                true,
                null,
                "ap-southeast-1",
                FUNCTION_URN,
                null,
                URI.create("https://example.test"),
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(1),
                "route-v1"
        );
    }

    private static byte[] encodedEnvelope(InvocationMode mode) throws Exception {
        return ENVELOPE_CODEC.encodeInvocationBytes(
                "demo.echo",
                "inv-1",
                mode,
                "9007199254740993",
                "1",
                "1",
                "trace-1",
                Instant.parse("2026-07-24T15:00:00Z"),
                Instant.parse("2026-07-24T15:02:00Z"),
                Map.of("message", "hello"),
                mode == InvocationMode.ASYNC
                        ? new ManagedFunctionEnvelopeCodec.Writeback(
                        "https://app.example.test/api/v1",
                        "writeback-token-secret",
                        Instant.parse("2026-07-24T16:00:00Z"))
                        : null
        );
    }
}
