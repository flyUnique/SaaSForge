package io.saasforge.sandbox.e2b;

import filesystem.FilesystemOuterClass;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.ArgumentCaptor;

class E2bFilesystemConnectClientTest {

    private static final Instant DEADLINE = Instant.parse("2026-09-11T00:00:30Z");
    private static final E2bConnectRpcTransport.Endpoint ENDPOINT = new E2bConnectRpcTransport.Endpoint(
            java.net.URI.create("https://49983-sandbox-123.e2b.app"),
            "sandbox-123", "envd-secret", "traffic-secret");

    @Test
    void mapsEveryPollingFilesystemMethodToOfficialRpc() {
        E2bConnectRpcTransport transport = mock(E2bConnectRpcTransport.class);
        E2bFilesystemConnectClient client = new E2bFilesystemConnectClient(transport);
        stub(transport, "Stat", FilesystemOuterClass.StatResponse.getDefaultInstance());
        stub(transport, "MakeDir", FilesystemOuterClass.MakeDirResponse.getDefaultInstance());
        stub(transport, "Move", FilesystemOuterClass.MoveResponse.getDefaultInstance());
        stub(transport, "ListDir", FilesystemOuterClass.ListDirResponse.getDefaultInstance());
        stub(transport, "Remove", FilesystemOuterClass.RemoveResponse.getDefaultInstance());
        stub(transport, "CreateWatcher", FilesystemOuterClass.CreateWatcherResponse.newBuilder()
                .setWatcherId("watcher-1").build());
        stub(transport, "GetWatcherEvents", FilesystemOuterClass.GetWatcherEventsResponse.getDefaultInstance());
        stub(transport, "RemoveWatcher", FilesystemOuterClass.RemoveWatcherResponse.getDefaultInstance());
        when(transport.serverStreaming(eq(ENDPOINT), eq("filesystem.Filesystem"), eq("WatchDir"),
                any(), any(), eq(DEADLINE))).thenReturn(List.of());

        client.stat(ENDPOINT, "/workspace/a.txt", DEADLINE);
        client.mkdir(ENDPOINT, "/workspace/reports", DEADLINE);
        client.move(ENDPOINT, "/workspace/a.txt", "/workspace/b.txt", DEADLINE);
        client.list(ENDPOINT, "/workspace", 2, DEADLINE);
        client.remove(ENDPOINT, "/workspace/b.txt", DEADLINE);
        client.watch(ENDPOINT, "/workspace", true, DEADLINE);
        assertThat(client.createWatcher(ENDPOINT, "/workspace", true, DEADLINE).getWatcherId())
                .isEqualTo("watcher-1");
        client.watcherEvents(ENDPOINT, "watcher-1", DEADLINE);
        client.removeWatcher(ENDPOINT, "watcher-1", DEADLINE);

        for (String method : new String[]{"Stat", "MakeDir", "Move", "ListDir", "Remove",
                "CreateWatcher", "GetWatcherEvents", "RemoveWatcher"}) {
            verify(transport).unary(eq(ENDPOINT), eq("filesystem.Filesystem"), eq(method),
                    any(), any(), eq(DEADLINE));
        }
        verify(transport).serverStreaming(eq(ENDPOINT), eq("filesystem.Filesystem"), eq("WatchDir"),
                any(), any(), eq(DEADLINE));
        ArgumentCaptor<com.google.protobuf.MessageLite> captor = ArgumentCaptor.forClass(
                com.google.protobuf.MessageLite.class);
        verify(transport).unary(eq(ENDPOINT), eq("filesystem.Filesystem"), eq("CreateWatcher"),
                captor.capture(), any(), eq(DEADLINE));
        FilesystemOuterClass.CreateWatcherRequest watcher =
                (FilesystemOuterClass.CreateWatcherRequest) captor.getValue();
        assertThat(watcher.getRecursive()).isTrue();
        assertThat(watcher.getIncludeEntry()).isTrue();
    }

    private static <T extends com.google.protobuf.MessageLite> void stub(
            E2bConnectRpcTransport transport, String method, T response) {
        when(transport.unary(eq(ENDPOINT), eq("filesystem.Filesystem"), eq(method), any(), any(), eq(DEADLINE)))
                .thenReturn(response);
    }
}
