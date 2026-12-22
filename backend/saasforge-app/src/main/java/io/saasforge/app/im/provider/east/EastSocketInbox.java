package io.saasforge.app.im.provider.east;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

final class EastSocketInbox implements WebSocket.Listener {
    private static final long WRITE_TIMEOUT_SECONDS = 3;
    private final int limit;
    private final boolean binary;
    private final ArrayBlockingQueue<byte[]> frames = new ArrayBlockingQueue<>(4);
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final StringBuilder text = new StringBuilder();
    private volatile boolean closed;
    private volatile long activity = System.nanoTime();

    EastSocketInbox(int limit, boolean binary) {
        this.limit = limit;
        this.binary = binary;
    }

    @Override
    public void onOpen(WebSocket socket) {
        socket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
        if (binary || text.length() + (long) data.length() > limit) {
            fail(socket);
        } else {
            text.append(data);
            if (last) {
                byte[] raw = EastImProtocol.bytes(text.toString());
                text.setLength(0);
                complete(socket, raw);
            } else {
                socket.request(1);
            }
        }
        return null;
    }

    @Override
    public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer data, boolean last) {
        if (!binary || bytes.size() + (long) data.remaining() > limit) {
            fail(socket);
        } else {
            byte[] part = new byte[data.remaining()];
            data.get(part);
            bytes.writeBytes(part);
            if (last) {
                byte[] raw = bytes.toByteArray();
                bytes.reset();
                complete(socket, raw);
            } else {
                socket.request(1);
            }
        }
        return null;
    }

    @Override
    public CompletionStage<?> onPing(WebSocket socket, ByteBuffer message) {
        activity = System.nanoTime();
        socket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onPong(WebSocket socket, ByteBuffer message) {
        activity = System.nanoTime();
        socket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket socket, int status, String reason) {
        closed = true;
        return null;
    }

    @Override
    public void onError(WebSocket socket, Throwable error) {
        closed = true;
    }

    boolean isClosed() {
        return closed;
    }

    long activity() {
        return activity;
    }

    @Nullable byte[] poll(WebSocket socket, Duration duration) throws InterruptedException {
        byte[] frame = frames.poll(duration.toMillis(), TimeUnit.MILLISECONDS);
        if (frame != null && !closed) {
            socket.request(1);
        }
        return frame;
    }

    private void complete(WebSocket socket, byte[] frame) {
        activity = System.nanoTime();
        if (frame.length > limit || !frames.offer(frame)) {
            fail(socket);
        }
    }

    private void fail(WebSocket socket) {
        closed = true;
        socket.abort();
    }

    static void sent(CompletableFuture<WebSocket> send) throws IOException, InterruptedException {
        try {
            send.get(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException unavailable) {
            throw new IOException("IM_PROVIDER_SOCKET_WRITE_FAILED");
        }
    }
}
