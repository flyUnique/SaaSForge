package io.saasforge.sandbox.e2b;

import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;
import process.ProcessOuterClass;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.ArgumentCaptor;

class E2bProcessConnectClientTest {

    private static final Instant DEADLINE = Instant.parse("2026-09-11T00:00:30Z");
    private static final E2bConnectRpcTransport.Endpoint ENDPOINT = new E2bConnectRpcTransport.Endpoint(
            java.net.URI.create("https://49983-sandbox-123.e2b.app"),
            "sandbox-123", "envd-secret", "traffic-secret");

    @Test
    void startMapsCommandPtyAndKeepsOfficialEventOrder() {
        E2bConnectRpcTransport transport = mock(E2bConnectRpcTransport.class);
        E2bProcessConnectClient client = new E2bProcessConnectClient(transport);
        ProcessOuterClass.StartResponse started = ProcessOuterClass.StartResponse.newBuilder()
                .setEvent(ProcessOuterClass.ProcessEvent.newBuilder()
                        .setStart(ProcessOuterClass.ProcessEvent.StartEvent.newBuilder().setPid(42)))
                .build();
        ProcessOuterClass.StartResponse output = ProcessOuterClass.StartResponse.newBuilder()
                .setEvent(ProcessOuterClass.ProcessEvent.newBuilder()
                        .setData(ProcessOuterClass.ProcessEvent.DataEvent.newBuilder()
                                .setPty(ByteString.copyFromUtf8("ready"))))
                .build();
        when(transport.serverStreamingUntil(eq(ENDPOINT), eq("process.Process"), eq("Start"),
                any(), any(), eq(DEADLINE), any()))
                .thenReturn(List.of(started, output));

        List<ProcessOuterClass.StartResponse> result = client.start(
                ENDPOINT, "python3", List.of("-c", "print('ready')"), "/workspace",
                Map.of("MODE", "test"), true, 132, 42, "process-9", true, DEADLINE);

        assertThat(result).containsExactly(started, output);
        ArgumentCaptor<com.google.protobuf.MessageLite> captor = ArgumentCaptor.forClass(
                com.google.protobuf.MessageLite.class);
        verify(transport).serverStreamingUntil(eq(ENDPOINT), eq("process.Process"), eq("Start"),
                captor.capture(), any(), eq(DEADLINE), any());
        ProcessOuterClass.StartRequest request = (ProcessOuterClass.StartRequest) captor.getValue();
        assertThat(request.getProcess().getCmd()).isEqualTo("python3");
        assertThat(request.getProcess().getArgsList()).containsExactly("-c", "print('ready')");
        assertThat(request.getProcess().getCwd()).isEqualTo("/workspace");
        assertThat(request.getProcess().getEnvsMap()).containsEntry("MODE", "test");
        assertThat(request.getPty().getSize().getCols()).isEqualTo(132);
        assertThat(request.getPty().getSize().getRows()).isEqualTo(42);
        assertThat(request.getTag()).isEqualTo("process-9");
    }

    @Test
    void updateInputSignalCloseAndListUseOfficialMethods() {
        E2bConnectRpcTransport transport = mock(E2bConnectRpcTransport.class);
        E2bProcessConnectClient client = new E2bProcessConnectClient(transport);
        stubUnary(transport, "Update", ProcessOuterClass.UpdateResponse.getDefaultInstance());
        stubUnary(transport, "SendInput", ProcessOuterClass.SendInputResponse.getDefaultInstance());
        stubUnary(transport, "SendSignal", ProcessOuterClass.SendSignalResponse.getDefaultInstance());
        stubUnary(transport, "CloseStdin", ProcessOuterClass.CloseStdinResponse.getDefaultInstance());
        stubUnary(transport, "List", ProcessOuterClass.ListResponse.getDefaultInstance());
        when(transport.clientStreaming(eq(ENDPOINT), eq("process.Process"), eq("StreamInput"),
                any(), any(), eq(DEADLINE))).thenReturn(ProcessOuterClass.StreamInputResponse.getDefaultInstance());

        client.resize(ENDPOINT, 17, 132, 42, DEADLINE);
        client.sendInput(ENDPOINT, 17, ByteString.copyFromUtf8("hello\n").toByteArray(), true, DEADLINE);
        client.sendSignal(ENDPOINT, 17, ProcessOuterClass.Signal.SIGNAL_SIGTERM, DEADLINE);
        client.closeStdin(ENDPOINT, 17, DEADLINE);
        client.streamInput(ENDPOINT, 17, List.of("one".getBytes(), "two".getBytes()), false, DEADLINE);
        client.list(ENDPOINT, DEADLINE);

        ArgumentCaptor<com.google.protobuf.MessageLite> captor = ArgumentCaptor.forClass(
                com.google.protobuf.MessageLite.class);
        verify(transport).unary(eq(ENDPOINT), eq("process.Process"), eq("Update"), captor.capture(), any(), eq(DEADLINE));
        ProcessOuterClass.UpdateRequest update = (ProcessOuterClass.UpdateRequest) captor.getValue();
        verify(transport).unary(eq(ENDPOINT), eq("process.Process"), eq("SendInput"), captor.capture(), any(), eq(DEADLINE));
        ProcessOuterClass.SendInputRequest input = (ProcessOuterClass.SendInputRequest) captor.getValue();
        verify(transport).unary(eq(ENDPOINT), eq("process.Process"), eq("SendSignal"), captor.capture(), any(), eq(DEADLINE));
        ProcessOuterClass.SendSignalRequest signal = (ProcessOuterClass.SendSignalRequest) captor.getValue();
        verify(transport).unary(eq(ENDPOINT), eq("process.Process"), eq("CloseStdin"), any(), any(), eq(DEADLINE));
        verify(transport).clientStreaming(eq(ENDPOINT), eq("process.Process"), eq("StreamInput"),
                any(), any(), eq(DEADLINE));
        verify(transport).unary(eq(ENDPOINT), eq("process.Process"), eq("List"), any(), any(), eq(DEADLINE));

        assertThat(update.getPty().getSize().getCols()).isEqualTo(132);
        assertThat(input.getInput().getPty().toStringUtf8()).isEqualTo("hello\n");
        assertThat(signal.getSignal()).isEqualTo(ProcessOuterClass.Signal.SIGNAL_SIGTERM);
    }

    private static <T extends com.google.protobuf.MessageLite> void stubUnary(
            E2bConnectRpcTransport transport, String method, T result) {
        when(transport.unary(eq(ENDPOINT), eq("process.Process"), eq(method), any(), any(), eq(DEADLINE)))
                .thenReturn(result);
    }
}
