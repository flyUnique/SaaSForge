package io.saasforge.managedfunction.adapter.remote;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker.ManagedFunctionInvocationOutcome;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.scf.v20180416.ScfClient;
import com.tencentcloudapi.scf.v20180416.models.InvokeRequest;
import com.tencentcloudapi.scf.v20180416.models.InvokeResponse;
import com.tencentcloudapi.scf.v20180416.models.Result;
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

class TencentScfRemoteFunctionInvokerTest {

    private static final ManagedFunctionEnvelopeCodec ENVELOPE_CODEC =
            new ManagedFunctionEnvelopeCodec(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());

    @Test
    void asyncUsesEventInvocationAndClientContextEnvelope() throws Exception {
        ScfClient sdkClient = mock(ScfClient.class);
        InvokeResponse response = new InvokeResponse();
        response.setRequestId("tencent-request-1");
        when(sdkClient.Invoke(any())).thenReturn(response);
        TencentScfRemoteFunctionInvoker invoker = invoker(sdkClient);
        byte[] encodedEnvelope = encodedEnvelope(InvocationMode.ASYNC);

        ManagedFunctionInvocationOutcome outcome = invoker.invoke(target(InvocationMode.ASYNC),
                encodedEnvelope,
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        ArgumentCaptor<InvokeRequest> requestCaptor = ArgumentCaptor.forClass(InvokeRequest.class);
        verify(sdkClient).Invoke(requestCaptor.capture());
        assertThat(requestCaptor.getValue().getInvocationType()).isEqualTo("Event");
        assertThat(requestCaptor.getValue().getFunctionName()).isEqualTo("managed-function");
        assertThat(requestCaptor.getValue().getQualifier()).isEqualTo("prod");
        assertThat(requestCaptor.getValue().getClientContext()).isEqualTo(new String(encodedEnvelope));
        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.Accepted("tencent-request-1"));
    }

    @Test
    void asyncMissingRequestIdIsUnknown() throws Exception {
        ScfClient sdkClient = mock(ScfClient.class);
        when(sdkClient.Invoke(any())).thenReturn(new InvokeResponse());

        assertThat(invoker(sdkClient).invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(InvocationMode.ASYNC),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty()))
                .isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                        "Tencent SCF invocation response was uncertain"));
    }

    @Test
    void syncParsesSuccessfulResultMessage() throws Exception {
        ScfClient sdkClient = mock(ScfClient.class);
        InvokeResponse response = new InvokeResponse();
        Result result = new Result();
        result.setInvokeResult(0L);
        result.setRetMsg("""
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
        response.setResult(result);
        when(sdkClient.Invoke(any())).thenReturn(response);

        ManagedFunctionInvocationOutcome outcome = invoker(sdkClient).invoke(target(InvocationMode.SYNC),
                encodedEnvelope(InvocationMode.SYNC),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isInstanceOf(ManagedFunctionInvocationOutcome.Completed.class);
        ManagedFunctionInvokeResult invokeResult = ((ManagedFunctionInvocationOutcome.Completed) outcome).result();
        assertThat(invokeResult.executionStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(invokeResult.output()).containsEntry("message", "hello");
    }

    @Test
    void syncExecutionFailureIsUnknownToPreventDuplicateFailover() throws Exception {
        ScfClient sdkClient = mock(ScfClient.class);
        InvokeResponse response = new InvokeResponse();
        Result result = new Result();
        result.setInvokeResult(1L);
        response.setResult(result);
        when(sdkClient.Invoke(any())).thenReturn(response);

        assertThat(invoker(sdkClient).invoke(target(InvocationMode.SYNC),
                encodedEnvelope(InvocationMode.SYNC),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty()))
                .isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                        "Tencent SCF invocation response was uncertain"));
    }

    @Test
    void explicitAuthenticationFailureIsRejected() throws Exception {
        ScfClient sdkClient = mock(ScfClient.class);
        when(sdkClient.Invoke(any())).thenThrow(new TencentCloudSDKException(
                "secret", "request-1", "AuthFailure.SignatureFailure"));

        assertThat(invoker(sdkClient).invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(InvocationMode.ASYNC),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty()))
                .isInstanceOf(ManagedFunctionInvocationOutcome.Rejected.class);
    }

    @Test
    void ambiguousTransportFailureIsUnknownWithoutProviderDetails() throws Exception {
        ScfClient sdkClient = mock(ScfClient.class);
        when(sdkClient.Invoke(any())).thenThrow(new TencentCloudSDKException(
                "token=secret", "request-1", "TransportError"));

        ManagedFunctionInvocationOutcome outcome = invoker(sdkClient).invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(InvocationMode.ASYNC),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "Tencent SCF invocation response was uncertain"));
        assertThat(outcome.toString()).doesNotContain("token=secret");
    }

    @Test
    void rejectsTraceparentBecauseSdkRequestHasNoHeaderCarrier() throws Exception {
        ManagedFunctionInvocationOutcome outcome = invoker(mock(ScfClient.class)).invoke(target(InvocationMode.SYNC),
                encodedEnvelope(InvocationMode.SYNC),
                false,
                ManagedFunctionTransportHeaders.ofTraceparent(
                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
                ));

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.Rejected(
                "TENCENT_SCF_TRANSPORT_HEADERS_UNSUPPORTED",
                "Tencent SCF SDK invocation does not expose a safe transport header carrier"
        ));
    }

    private static TencentScfRemoteFunctionInvoker invoker(ScfClient sdkClient) {
        return new TencentScfRemoteFunctionInvoker(sdkClient, ENVELOPE_CODEC);
    }

    private static ManagedFunctionTargetSnapshot target(InvocationMode mode) {
        return new ManagedFunctionTargetSnapshot(
                "tencent",
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.TENCENT_SCF,
                ManagedFunctionTransport.TENCENT_SCF,
                mode,
                1,
                true,
                null,
                "ap-hongkong",
                "managed-function",
                "prod",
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
