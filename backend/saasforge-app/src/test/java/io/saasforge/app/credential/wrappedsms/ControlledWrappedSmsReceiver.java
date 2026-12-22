package io.saasforge.app.credential.wrappedsms;

import io.saasforge.testsupport.ControlledHttpsIdentity;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

final class ControlledWrappedSmsReceiver implements AutoCloseable {
    record Request(String path, JsonNode payload, boolean authorization) { }

    private static final JsonMapper JSON = new JsonMapper();
    private final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of("sms-fixture.test"));
    private final SSLServerSocket listener;
    private final Thread thread;
    private final AtomicInteger connections = new AtomicInteger();
    private final LinkedBlockingQueue<Request> requests = new LinkedBlockingQueue<>();
    private volatile String responseCode = "200";
    private final java.util.concurrent.atomic.AtomicReference<Runnable> beforeReply =
            new java.util.concurrent.atomic.AtomicReference<>(() -> { });

    ControlledWrappedSmsReceiver() throws IOException {
        listener = (SSLServerSocket) identity.sslContext().getServerSocketFactory()
                .createServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        thread = Thread.ofVirtual().start(this::serve);
    }

    private void serve() {
        while (!listener.isClosed()) {
            try (var socket = listener.accept()) {
                connections.incrementAndGet();
                socket.setSoTimeout(4_000);
                var input = new BufferedInputStream(socket.getInputStream());
                String[] request = line(input).split(" ");
                int length = 0;
                boolean authorization = false;
                for (String header = line(input); !header.isEmpty(); header = line(input)) {
                    if (header.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                        length = Integer.parseInt(header.substring(15).trim());
                    } else if (header.regionMatches(true, 0, "Authorization:", 0, 14)) {
                        authorization = true;
                    }
                }
                var payload = JSON.readTree(input.readNBytes(length));
                requests.add(new Request(request[1], payload, authorization));
                beforeReply.getAndSet(() -> { }).run();
                String code = responseCode;
                if (code == null) continue;
                byte[] reply = JSON.writeValueAsBytes(java.util.Map.of("code", code,
                        "message", payload.path("token").asString(), "cause", payload.path("message").asString()));
                var output = socket.getOutputStream();
                output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: "
                        + reply.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                output.write(reply);
                output.flush();
            } catch (IOException ignored) {
                // A closed peer has no usable receipt. Tests separately count each accepted socket.
            }
        }
    }

    private static String line(BufferedInputStream input) throws IOException {
        var text = new StringBuilder();
        for (int next = input.read(); next >= 0; next = input.read()) {
            if (next == '\n') return text.toString().stripTrailing();
            text.append((char) next);
        }
        throw new IOException("Fixture peer closed");
    }

    URI uri(String path) { return URI.create("https://sms-fixture.test:" + listener.getLocalPort() + path); }
    SSLContext sslContext() { return identity.sslContext(); }
    int connections() { return connections.get(); }
    Request next() throws InterruptedException { return requests.poll(5, TimeUnit.SECONDS); }
    void beforeReply(Runnable action) { beforeReply.set(action); }
    void responseCode(String value) { responseCode = value; }

    @Override
    public void close() throws Exception {
        listener.close();
        thread.join();
        identity.close();
    }
}
