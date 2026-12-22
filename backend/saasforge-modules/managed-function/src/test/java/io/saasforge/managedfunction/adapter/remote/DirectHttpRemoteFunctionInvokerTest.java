package io.saasforge.managedfunction.adapter.remote;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker.ManagedFunctionInvocationOutcome;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DirectHttpRemoteFunctionInvokerTest {

    private static final int MAX_RESPONSE_BODY_BYTES = 1024 * 1024;
    private static final ManagedFunctionEnvelopeCodec ENVELOPE_CODEC =
            new ManagedFunctionEnvelopeCodec(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build());

    @Test
    void endpointPolicyIsRecheckedImmediatelyBeforeNetworkInvocation() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        DirectHttpRemoteFunctionInvoker invoker = new DirectHttpRemoteFunctionInvoker(
                httpClient,
                ENVELOPE_CODEC,
                endpoint -> {
                    throw new IllegalArgumentException("private endpoint is not allowed");
                }
        );

        ManagedFunctionInvocationOutcome outcome = invoker.invoke(target(),
                "{}".getBytes(StandardCharsets.UTF_8),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.Rejected(
                "DIRECT_HTTP_ENDPOINT_REJECTED",
                "direct HTTP invocation endpoint is not allowed"
        ));
        verify(httpClient, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void nonSuccessStatusRecordsHttpStatusInSafeSummary() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(502);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);

        ManagedFunctionInvocationOutcome outcome = invoker(httpClient).invoke(target(),
                "{}".getBytes(StandardCharsets.UTF_8),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "direct HTTP invocation response was uncertain: httpStatus=502"));
    }

    @Test
    void decodeFailureRecordsSafeDiagnosticWithoutResponseBody() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream(
                "not-a-managed-envelope".getBytes(StandardCharsets.UTF_8)
        ));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);

        ManagedFunctionInvocationOutcome outcome = invoker(httpClient).invoke(target(),
                "{}".getBytes(StandardCharsets.UTF_8),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "direct HTTP invocation response was uncertain: resultEnvelopeDecodeFailed"));
    }

    @Test
    void oversizedResponseIsRejectedBeforeEnvelopeDecoding() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream(new byte[MAX_RESPONSE_BODY_BYTES + 1]));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);

        ManagedFunctionInvocationOutcome outcome = invoker(httpClient).invoke(target(),
                "{}".getBytes(StandardCharsets.UTF_8),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.Rejected(
                "DIRECT_HTTP_RESPONSE_TOO_LARGE",
                "direct HTTP invocation response exceeds the allowed size"
        ));
    }

    @Test
    void ioFailureRecordsExceptionTypeWithoutMessageBody() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new HttpTimeoutException("request timed out"));

        ManagedFunctionInvocationOutcome outcome = invoker(httpClient).invoke(target(),
                "{}".getBytes(StandardCharsets.UTF_8),
                false,
                io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders.empty());

        assertThat(outcome).isEqualTo(new ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                "direct HTTP invocation response was uncertain: HttpTimeoutException"));
    }

    @Test
    void forwardsTraceparentAsHttpHeader() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream("""
                {
                  "schemaVersion":"v1",
                  "functionCode":"demo.echo",
                  "invocationCode":"inv-1",
                  "executionStatus":"COMPLETED",
                  "runtimeRequestId":"runtime-1",
                  "output":{"message":"hello"},
                  "error":null
                }
                """.getBytes(StandardCharsets.UTF_8)));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);

        invoker(httpClient).invoke(target(),
                "{}".getBytes(StandardCharsets.UTF_8),
                false,
                ManagedFunctionTransportHeaders.ofTraceparent(
                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
                ));

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(requestCaptor.capture(), any(HttpResponse.BodyHandler.class));
        assertThat(requestCaptor.getValue().headers().firstValue("traceparent")).contains(
                "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01"
        );
    }

    @Test
    void forwardsOnlyTheTargetBoundSessionAffinityHeader() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream("""
                {"schemaVersion":"v1","executionStatus":"COMPLETED","output":{"ok":true}}
                """.getBytes(StandardCharsets.UTF_8)));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        ManagedFunctionTargetSnapshot target = new ManagedFunctionTargetSnapshot(
                "aliyun", ManagedFunctionPlatform.ALIYUN_FC, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, "aliyun-sandbox", "cn-hongkong", "sandbox", "prod",
                URI.create("https://function.example.test/invoke"),
                ManagedFunctionSessionRouting.header("X-FC-Instance-Key"), Duration.ofSeconds(30), "route-v1");

        invoker(httpClient).invoke(target,
                "{}".getBytes(StandardCharsets.UTF_8),
                false,
                ManagedFunctionTransportHeaders.empty().withSessionAffinity(target, "session-secret"));

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(requestCaptor.capture(), any(HttpResponse.BodyHandler.class));
        assertThat(requestCaptor.getValue().headers().firstValue("X-FC-Instance-Key"))
                .contains("session-secret");
        assertThat(requestCaptor.getValue().headers().firstValue("Authorization")).isEmpty();
    }

    @Test
    void forwardsCookieSessionAffinityAsOneCookieHeader() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream("""
                {"schemaVersion":"v1","executionStatus":"COMPLETED","output":{"ok":true}}
                """.getBytes(StandardCharsets.UTF_8)));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        ManagedFunctionTargetSnapshot target = new ManagedFunctionTargetSnapshot(
                "tencent", ManagedFunctionPlatform.TENCENT_SCF, ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC, 1, true, "tencent-sandbox", "ap-hongkong", "sandbox", "prod",
                URI.create("https://function.example.test/invoke"),
                ManagedFunctionSessionRouting.cookie("scf-session"), Duration.ofSeconds(30), "route-v1");

        invoker(httpClient).invoke(target,
                "{}".getBytes(StandardCharsets.UTF_8),
                false,
                ManagedFunctionTransportHeaders.empty().withSessionAffinity(target, "session_secret"));

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(requestCaptor.capture(), any(HttpResponse.BodyHandler.class));
        assertThat(requestCaptor.getValue().headers().firstValue("Cookie"))
                .contains("scf-session=session_secret");
        assertThat(requestCaptor.getValue().headers().firstValue("scf-session")).isEmpty();
    }

    private static DirectHttpRemoteFunctionInvoker invoker(HttpClient httpClient) {
        return new DirectHttpRemoteFunctionInvoker(httpClient, ENVELOPE_CODEC, endpoint -> { });
    }

    private static ManagedFunctionTargetSnapshot target() {
        return new ManagedFunctionTargetSnapshot(
                "direct-http",
                io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC,
                1,
                true,
                null,
                null,
                null,
                null,
                URI.create("https://function.example.test/invoke"),
                io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                Duration.ofSeconds(30),
                "v1"
        );
    }
}
