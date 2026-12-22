package io.saasforge.managedfunction.adapter.remote;

import com.aliyun.fc20230330.Client;
import com.aliyun.fc20230330.models.InvokeFunctionHeaders;
import com.aliyun.fc20230330.models.InvokeFunctionRequest;
import com.aliyun.fc20230330.models.InvokeFunctionResponse;
import com.aliyun.tea.TeaException;
import tools.jackson.databind.ObjectMapper;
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

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AliyunFcRemoteFunctionInvokerTest {

    private static final ManagedFunctionEnvelopeCodec ENVELOPE_CODEC =
            new ManagedFunctionEnvelopeCodec(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());

    @Test
    void asyncUsesAsyncHeaderQualifierAndMapsAcceptedResponse() throws Exception {
        Client sdkClient = mock(Client.class);
        InvokeFunctionResponse response = new InvokeFunctionResponse()
                .setStatusCode(202)
                .setHeaders(Map.of("x-fc-request-id", "fc-request-1"));
        when(sdkClient.invokeFunctionWithOptions(eq("collect"), any(), any(), any())).thenReturn(response);
        AliyunFcRemoteFunctionInvoker invoker = invoker(sdkClient);

        ManagedFunctionInvocationOutcome outcome = invoker.invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        ArgumentCaptor<InvokeFunctionRequest> requestCaptor = ArgumentCaptor.forClass(InvokeFunctionRequest.class);
        ArgumentCaptor<InvokeFunctionHeaders> headersCaptor = ArgumentCaptor.forClass(InvokeFunctionHeaders.class);
        verify(sdkClient).invokeFunctionWithOptions(eq("collect"), requestCaptor.capture(), headersCaptor.capture(), any());
        assertThat(headersCaptor.getValue().getXFcInvocationType()).isEqualTo("Async");
        assertThat(requestCaptor.getValue().getQualifier()).isEqualTo("prod");
        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.Accepted("fc-request-1"));
    }

    @Test
    void syncParsesFunctionResponseBodyAsCompleted() throws Exception {
        Client sdkClient = mock(Client.class);
        String resultBody = """
                {
                  "schemaVersion": "v1",
                  "functionCode": "demo.echo",
                  "invocationCode": "inv-1",
                  "executionStatus": "COMPLETED",
                  "runtimeRequestId": "runtime-1",
                  "output": {"message": "hello"},
                  "error": null
                }
                """;
        InvokeFunctionResponse response = new InvokeFunctionResponse()
                .setStatusCode(200)
                .setBody(new ByteArrayInputStream(resultBody.getBytes(StandardCharsets.UTF_8)));
        when(sdkClient.invokeFunctionWithOptions(eq("collect"), any(), any(), any())).thenReturn(response);

        ManagedFunctionInvocationOutcome outcome = invoker(sdkClient).invoke(target(InvocationMode.SYNC),
                encodedEnvelope(),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isInstanceOf(ManagedFunctionInvocationOutcome.Completed.class);
        ManagedFunctionInvokeResult result = ((ManagedFunctionInvocationOutcome.Completed) outcome).result();
        assertThat(result.executionStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(result.output()).containsEntry("message", "hello");
    }

    @Test
    void oversizedSyncResponseIsRejectedBeforeEnvelopeDecoding() throws Exception {
        Client sdkClient = mock(Client.class);
        InvokeFunctionResponse response = new InvokeFunctionResponse()
                .setStatusCode(200)
                .setBody(new ByteArrayInputStream(new byte[1024 * 1024 + 1]));
        when(sdkClient.invokeFunctionWithOptions(eq("collect"), any(), any(), any())).thenReturn(response);

        ManagedFunctionInvocationOutcome outcome = invoker(sdkClient).invoke(target(InvocationMode.SYNC),
                encodedEnvelope(),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.Rejected(
                "ALIYUN_FC_RESPONSE_TOO_LARGE",
                "Alibaba Function Compute response exceeds the allowed size"
        ));
    }

    @Test
    void explicitProvider4xxIsRejected() throws Exception {
        Client sdkClient = mock(Client.class);
        when(sdkClient.invokeFunctionWithOptions(eq("collect"), any(), any(), any())).thenThrow(teaException(404));

        ManagedFunctionInvocationOutcome outcome = invoker(sdkClient).invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isInstanceOf(ManagedFunctionInvocationOutcome.Rejected.class);
    }

    @Test
    void ambiguousClientConflictIsUnknownInsteadOfRejected() throws Exception {
        Client sdkClient = mock(Client.class);
        when(sdkClient.invokeFunctionWithOptions(eq("collect"), any(), any(), any())).thenThrow(teaException(409));

        assertThat(invoker(sdkClient).invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty()))
                .isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                        "Alibaba Function Compute invocation response was uncertain"));
    }

    @Test
    void ambiguousProviderFailureIsAcceptanceUnknownWithoutSensitiveDetails() throws Exception {
        Client sdkClient = mock(Client.class);
        when(sdkClient.invokeFunctionWithOptions(eq("collect"), any(), any(), any()))
                .thenThrow(teaException(503, "token=writeback-token-secret credential=credential-lease-secret"));

        ManagedFunctionInvocationOutcome outcome = invoker(sdkClient).invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(),
                true,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "Alibaba Function Compute invocation response was uncertain"));
        assertThat(outcome.toString()).doesNotContain("writeback-token-secret").doesNotContain("credential-lease-secret");
    }

    @Test
    void forwardsTraceparentAsCommonHeader() throws Exception {
        Client sdkClient = mock(Client.class);
        InvokeFunctionResponse response = new InvokeFunctionResponse()
                .setStatusCode(202)
                .setHeaders(Map.of("x-fc-request-id", "fc-request-1"));
        when(sdkClient.invokeFunctionWithOptions(eq("collect"), any(), any(), any())).thenReturn(response);

        invoker(sdkClient).invoke(target(InvocationMode.ASYNC),
                encodedEnvelope(),
                true,
                ManagedFunctionTransportHeaders.ofTraceparent(
                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
                ));

        ArgumentCaptor<InvokeFunctionHeaders> headersCaptor = ArgumentCaptor.forClass(InvokeFunctionHeaders.class);
        verify(sdkClient).invokeFunctionWithOptions(eq("collect"), any(), headersCaptor.capture(), any());
        assertThat(headersCaptor.getValue().getCommonHeaders()).containsEntry(
                "traceparent",
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
        );
    }

    private static AliyunFcRemoteFunctionInvoker invoker(Client sdkClient) {
        return new AliyunFcRemoteFunctionInvoker(sdkClient, ENVELOPE_CODEC);
    }

    private static ManagedFunctionTargetSnapshot target(InvocationMode mode) {
        return new ManagedFunctionTargetSnapshot(
                "aliyun",
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.ALIYUN_FC,
                ManagedFunctionTransport.ALIYUN_FC,
                mode,
                1,
                true,
                null,
                "cn-hongkong",
                "collect",
                "prod",
                URI.create("https://example.test"),
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(1),
                "route-v1"
        );
    }

    private static byte[] encodedEnvelope() throws Exception {
        return ENVELOPE_CODEC.encodeInvocationBytes(
                "demo.echo",
                "inv-1",
                InvocationMode.SYNC,
                "9007199254740993",
                "1",
                "1",
                "trace-1",
                Instant.parse("2026-07-24T15:00:00Z"),
                Instant.parse("2026-07-24T15:02:00Z"),
                Map.of("message", "hello"),
                null
        );
    }

    private static TeaException teaException(int statusCode) {
        return teaException(statusCode, "provider failure");
    }

    private static TeaException teaException(int statusCode, String message) {
        TeaException exception = new TeaException(Map.of("statusCode", statusCode, "message", message));
        exception.setCode(String.valueOf(statusCode));
        exception.setStatusCode(statusCode);
        return exception;
    }
}
