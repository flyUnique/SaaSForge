package io.saasforge.sandbox.e2b;

import filesystem.FilesystemOuterClass;

import java.time.Instant;
import java.util.Objects;

public final class E2bFilesystemConnectClient {

    private static final String SERVICE = "filesystem.Filesystem";

    private final E2bConnectRpcTransport transport;

    public E2bFilesystemConnectClient(E2bConnectRpcTransport transport) {
        this.transport = Objects.requireNonNull(transport, "transport must not be null");
    }

    public FilesystemOuterClass.StatResponse stat(
            E2bConnectRpcTransport.Endpoint endpoint, String path, Instant deadline) {
        return transport.unary(endpoint, SERVICE, "Stat",
                FilesystemOuterClass.StatRequest.newBuilder().setPath(requirePath(path)).build(),
                FilesystemOuterClass.StatResponse.parser(), deadline);
    }

    public FilesystemOuterClass.MakeDirResponse mkdir(
            E2bConnectRpcTransport.Endpoint endpoint, String path, Instant deadline) {
        return transport.unary(endpoint, SERVICE, "MakeDir",
                FilesystemOuterClass.MakeDirRequest.newBuilder().setPath(requirePath(path)).build(),
                FilesystemOuterClass.MakeDirResponse.parser(), deadline);
    }

    public FilesystemOuterClass.MoveResponse move(
            E2bConnectRpcTransport.Endpoint endpoint, String source, String destination, Instant deadline) {
        return transport.unary(endpoint, SERVICE, "Move", FilesystemOuterClass.MoveRequest.newBuilder()
                        .setSource(requirePath(source)).setDestination(requirePath(destination)).build(),
                FilesystemOuterClass.MoveResponse.parser(), deadline);
    }

    public FilesystemOuterClass.ListDirResponse list(
            E2bConnectRpcTransport.Endpoint endpoint, String path, int depth, Instant deadline) {
        if (depth < 0) {
            throw new IllegalArgumentException("depth must be non-negative");
        }
        return transport.unary(endpoint, SERVICE, "ListDir", FilesystemOuterClass.ListDirRequest.newBuilder()
                        .setPath(requirePath(path)).setDepth(depth).build(),
                FilesystemOuterClass.ListDirResponse.parser(), deadline);
    }

    public FilesystemOuterClass.RemoveResponse remove(
            E2bConnectRpcTransport.Endpoint endpoint, String path, Instant deadline) {
        return transport.unary(endpoint, SERVICE, "Remove",
                FilesystemOuterClass.RemoveRequest.newBuilder().setPath(requirePath(path)).build(),
                FilesystemOuterClass.RemoveResponse.parser(), deadline);
    }

    public java.util.List<FilesystemOuterClass.WatchDirResponse> watch(
            E2bConnectRpcTransport.Endpoint endpoint,
            String path,
            boolean recursive,
            Instant deadline
    ) {
        FilesystemOuterClass.WatchDirRequest request = FilesystemOuterClass.WatchDirRequest.newBuilder()
                .setPath(requirePath(path))
                .setRecursive(recursive)
                .setIncludeEntry(true)
                .setAllowNetworkMounts(false)
                .build();
        return transport.serverStreaming(endpoint, SERVICE, "WatchDir", request,
                FilesystemOuterClass.WatchDirResponse.parser(), deadline);
    }

    public FilesystemOuterClass.CreateWatcherResponse createWatcher(
            E2bConnectRpcTransport.Endpoint endpoint, String path, boolean recursive, Instant deadline) {
        FilesystemOuterClass.CreateWatcherRequest request = FilesystemOuterClass.CreateWatcherRequest.newBuilder()
                .setPath(requirePath(path))
                .setRecursive(recursive)
                .setIncludeEntry(true)
                .setAllowNetworkMounts(false)
                .build();
        return transport.unary(endpoint, SERVICE, "CreateWatcher", request,
                FilesystemOuterClass.CreateWatcherResponse.parser(), deadline);
    }

    public FilesystemOuterClass.GetWatcherEventsResponse watcherEvents(
            E2bConnectRpcTransport.Endpoint endpoint, String watcherId, Instant deadline) {
        return transport.unary(endpoint, SERVICE, "GetWatcherEvents",
                FilesystemOuterClass.GetWatcherEventsRequest.newBuilder()
                        .setWatcherId(requireText(watcherId, "watcherId")).build(),
                FilesystemOuterClass.GetWatcherEventsResponse.parser(), deadline);
    }

    public FilesystemOuterClass.RemoveWatcherResponse removeWatcher(
            E2bConnectRpcTransport.Endpoint endpoint, String watcherId, Instant deadline) {
        return transport.unary(endpoint, SERVICE, "RemoveWatcher",
                FilesystemOuterClass.RemoveWatcherRequest.newBuilder()
                        .setWatcherId(requireText(watcherId, "watcherId")).build(),
                FilesystemOuterClass.RemoveWatcherResponse.parser(), deadline);
    }

    private static String requirePath(String path) {
        String value = requireText(path, "path");
        if (!value.startsWith("/") || value.contains("/../") || value.endsWith("/..")) {
            throw new IllegalArgumentException("path must be an absolute canonical workspace path");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
