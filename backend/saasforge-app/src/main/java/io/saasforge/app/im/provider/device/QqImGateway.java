package io.saasforge.app.im.provider.device;

import java.io.IOException;
import java.net.URI;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import io.saasforge.app.im.provider.ImProviderAdapter.Config;
import io.saasforge.app.im.provider.ImProviderAdapter.Inbound;
import io.saasforge.app.im.provider.ImProviderAdapter.Receiver;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import tools.jackson.databind.JsonNode;

import static io.saasforge.app.im.provider.device.DeviceImProtocol.JSON;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.opaque;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.parse;
import static io.saasforge.app.im.provider.device.DeviceImProtocol.string;

final class QqImGateway {
    static final String UNAVAILABLE = "IM_QQ_GATEWAY_UNAVAILABLE";
    private static final String ORIGIN = "https://api.sgroup.qq.com";
    private static final String HOST = "api.sgroup.qq.com";
    private static final int MESSAGE_INTENT = 1 << 25;
    private static final int MAX_FRAME = 256 * 1024;
    private static final long ACTIVE_CHECK = Duration.ofSeconds(1).toNanos();
    private static final Cursor START = new Cursor("", null);

    private QqImGateway() { }

    static void listen(Config config, Transport transport, Receiver receiver) throws IOException, InterruptedException {
        if (receiver.isActive()) {
            connect(config, transport, receiver);
        }
    }

    static boolean verify(Config config, Transport transport) throws IOException, InterruptedException {
        return connect(config, transport, null);
    }

    private static boolean connect(Config config, Transport transport, Receiver receiver) throws IOException, InterruptedException {
        Cursor cursor = receiver == null ? START : cursor(receiver.checkpoint());
        String auth = "QQBot " + QqImProviderAdapter.accessToken(config, transport);
        var response = transport.exchange("GET", URI.create(ORIGIN + "/gateway"), Map.of("Authorization", auth), new byte[0]);
        if (response.status() != 200) {
            throw new IOException(UNAVAILABLE);
        }
        var input = new SocketInput();
        WebSocket socket = transport.socket(endpoint(string(parse(response.body()), "url")), input);
        try {
            long heartbeat = handshake(socket, input, auth, cursor);
            return dispatch(socket, input, heartbeat, receiver, cursor);
        } finally {
            socket.abort();
        }
    }

    private static URI endpoint(String target) throws IOException {
        try {
            URI uri = URI.create(target);
            if (target.length() <= 8192 && uri.normalize().equals(uri) && "wss".equals(uri.getScheme()) && HOST.equals(uri.getHost())
                    && ("/websocket".equals(uri.getRawPath()) || "/websocket/".equals(uri.getRawPath()))
                    && uri.getUserInfo() == null && uri.getRawFragment() == null && (uri.getPort() == -1 || uri.getPort() == 443)) {
                return uri;
            }
        } catch (IllegalArgumentException invalid) {
            throw new IOException(UNAVAILABLE);
        }
        throw new IOException(UNAVAILABLE);
    }

    private static long handshake(WebSocket socket, SocketInput input, String auth, Cursor current)
            throws IOException, InterruptedException {
        Wire hello = input.frames.poll(8, TimeUnit.SECONDS);
        if (hello == null || hello.closed()) {
            throw new IOException(UNAVAILABLE);
        }
        var frame = parse(hello.text());
        JsonNode interval = frame.path("d").path("heartbeat_interval");
        if (opcode(frame) != 10 || !interval.isIntegralNumber() || !interval.canConvertToInt()
                || interval.asInt() < 1000 || interval.asInt() > 120_000) {
            throw new IOException(UNAVAILABLE);
        }
        if (current.sequence() == null) {
            write(socket, 2, Map.of("token", auth, "intents", MESSAGE_INTENT, "shard", List.of(0, 1)));
        } else {
            write(socket, 6, Map.of("token", auth, "session_id", current.session(), "seq", current.sequence()));
        }
        socket.request(1);
        return TimeUnit.MILLISECONDS.toNanos(interval.asInt() * 4L / 5L);
    }

    private static boolean dispatch(WebSocket socket, SocketInput input, long interval, Receiver receiver, Cursor checkpoint)
            throws IOException, InterruptedException {
        boolean verifying = receiver == null;
        boolean ready = false;
        boolean heartbeatPending = false;
        long nextBeat = System.nanoTime() + interval;
        Cursor current = checkpoint;
        while (verifying || receiver.isActive()) {
            long delay = Math.max(0, nextBeat - System.nanoTime());
            Wire wire = input.frames.poll(Math.min(ACTIVE_CHECK, delay), TimeUnit.NANOSECONDS);
            if (wire != null) {
                if (wire.closed()) {
                    if (!verifying && resetsSession(wire.closeCode())) {
                        receiver.checkpoint(null);
                    }
                    return false;
                }
                var frame = parse(wire.text());
                int op = opcode(frame);
                if (op == 7 || op == 9) {
                    if (!verifying && op == 9 && !frame.path("d").asBoolean(false)) {
                        receiver.checkpoint(null);
                    }
                    return false;
                }
                if (op == 11) {
                    heartbeatPending = false;
                } else if (op == 1) {
                    write(socket, 1, current.sequence());
                    heartbeatPending = true;
                    nextBeat = System.nanoTime() + interval;
                } else if (op == 0) {
                    String type = string(frame, "t");
                    if ("READY".equals(type) || "RESUMED".equals(type)) {
                        Cursor handshake = acknowledgedSession(frame, current, "READY".equals(type));
                        if (verifying) {
                            return "READY".equals(type);
                        }
                        if (!handshake.equals(current) && !receiver.checkpoint(handshake.encode())) {
                            return false;
                        }
                        current = handshake;
                        ready = true;
                    } else if (ready) {
                        Cursor next = advance(receiver, frame, type, current);
                        if (next == null) {
                            return false;
                        }
                        current = next;
                    } else {
                        return false;
                    }
                } else if (op < 0) {
                    throw new IOException(UNAVAILABLE);
                }
            }
            if (System.nanoTime() - nextBeat >= 0) {
                if (heartbeatPending) {
                    return false;
                }
                write(socket, 1, current.sequence());
                heartbeatPending = true;
                nextBeat = System.nanoTime() + interval;
            }
            if (wire != null) {
                socket.request(1);
            }
        }
        return false;
    }

    private static Cursor acknowledgedSession(JsonNode frame, Cursor current, boolean ready) throws IOException {
        if (!ready && current.sequence() != null) {
            return current;
        }
        String session = string(frame.path("d"), "session_id");
        Long sequence = sequence(frame.path("s"));
        if (!ready || !opaque(session, 512) || sequence == null) {
            throw new IOException(UNAVAILABLE);
        }
        return new Cursor(session, sequence);
    }

    private static Cursor advance(Receiver receiver, JsonNode frame, String type, Cursor current) throws IOException {
        Long sequence = sequence(frame.path("s"));
        if (sequence == null) {
            throw new IOException(UNAVAILABLE);
        }
        if (sequence <= current.sequence()) {
            return current;
        }
        Inbound event = QqImProviderAdapter.normalize(type, frame.path("d"));
        if (event != null && !receiver.accept(event)) {
            return null;
        }
        var next = new Cursor(current.session(), sequence);
        return receiver.checkpoint(next.encode()) ? next : null;
    }

    private static Cursor cursor(String raw) throws IOException {
        if (raw == null || raw.isEmpty()) {
            return START;
        }
        var value = parse(raw);
        String session = string(value, "session");
        Long sequence = sequence(value.path("seq"));
        if (!opaque(session, 512) || sequence == null) {
            throw new IOException(UNAVAILABLE);
        }
        return new Cursor(session, sequence);
    }

    private static Long sequence(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() >= 0 ? value.asLong() : null;
    }

    private static int opcode(JsonNode frame) {
        JsonNode value = frame.path("op");
        return value.isIntegralNumber() && value.canConvertToInt() ? value.asInt() : -1;
    }

    private static boolean resetsSession(int code) {
        return code == 4006 || code == 4007 || code >= 4900 && code <= 4913;
    }

    private static void write(WebSocket socket, int op, Object body) throws IOException, InterruptedException {
        var payload = JSON.createObjectNode().put("op", op);
        payload.set("d", JSON.valueToTree(body));
        try {
            socket.sendText(JSON.writeValueAsString(payload), true).get(3, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException failure) {
            throw new IOException(UNAVAILABLE);
        }
    }

    private record Cursor(String session, Long sequence) {
        String encode() {
            return JSON.writeValueAsString(Map.of("session", session, "seq", sequence));
        }
        @Override public String toString() { return "QqGatewayCursor[REDACTED]"; }
    }

    private record Wire(String text, int closeCode) {
        boolean closed() { return text == null; }
        @Override public String toString() { return "QqGatewayWire[REDACTED]"; }
    }

    private static final class SocketInput implements WebSocket.Listener {
        private final ArrayBlockingQueue<Wire> frames = new ArrayBlockingQueue<>(2);
        private final StringBuilder fragmented = new StringBuilder();

        @Override
        public void onOpen(WebSocket socket) {
            socket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence part, boolean last) {
            if (part.length() > MAX_FRAME - fragmented.length()) {
                stop(socket);
            } else {
                fragmented.append(part);
                if (last) {
                    String complete = fragmented.toString();
                    fragmented.setLength(0);
                    if (complete.getBytes(StandardCharsets.UTF_8).length > MAX_FRAME || !frames.offer(new Wire(complete, 0))) {
                        stop(socket);
                    }
                } else {
                    socket.request(1);
                }
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket socket, ByteBuffer part, boolean last) {
            stop(socket);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int code, String message) {
            frames.offer(new Wire(null, code));
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket socket, Throwable error) {
            stop(socket);
        }

        private void stop(WebSocket socket) {
            frames.offer(new Wire(null, 1006));
            socket.abort();
        }
    }
}
