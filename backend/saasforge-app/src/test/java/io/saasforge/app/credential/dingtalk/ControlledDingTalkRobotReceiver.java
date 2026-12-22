package io.saasforge.app.credential.dingtalk;

import io.saasforge.testsupport.ControlledHttpsIdentity;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static io.saasforge.app.credential.upgrade.DingTalkRobotAdoptionFixture.SIGNING;
import static io.saasforge.app.credential.upgrade.DingTalkRobotAdoptionFixture.TOKEN;

final class ControlledDingTalkRobotReceiver implements AutoCloseable {
    record Request(boolean targetMatches, boolean tokenMatches, boolean signatureMatches, boolean rotatedSignatureMatches,
            boolean unsigned, boolean authorizationHeader, JsonNode payload) { }

    static final int MALFORMED_RECEIPT = -9999;
    static final String ROTATED_SIGNING = "SEC-synthetic-rotated";
    private static final JsonMapper JSON = new JsonMapper();
    private final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of("robot-fixture.test"));
    private final SSLServerSocket listener;
    private final Thread worker;
    private final AtomicInteger connections = new AtomicInteger();
    private final LinkedBlockingQueue<Request> requests = new LinkedBlockingQueue<>();
    private final AtomicReference<Runnable> beforeReply = new AtomicReference<>(() -> { });
    private volatile Integer code = 0;

    ControlledDingTalkRobotReceiver() throws IOException {
        listener = (SSLServerSocket) identity.sslContext().getServerSocketFactory()
                .createServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        worker = Thread.ofVirtual().start(this::serve);
    }

    private void serve() {
        while (!listener.isClosed()) {
            try (var socket = listener.accept()) {
                connections.incrementAndGet();
                socket.setSoTimeout(4_000);
                var input = new BufferedInputStream(socket.getInputStream());
                String[] requestLine = line(input).split(" ");
                int length = 0;
                boolean authorization = false;
                for (String header = line(input); !header.isEmpty(); header = line(input)) {
                    if (header.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                        length = Integer.parseInt(header.substring(15).trim());
                    } else if (header.regionMatches(true, 0, "Authorization:", 0, 14)) {
                        authorization = true;
                    }
                }
                URI uri = URI.create(requestLine[1]);
                var query = new HashMap<String, String>();
                for (String part : uri.getRawQuery().split("&")) {
                    String[] pair = part.split("=", 2);
                    query.put(pair[0], URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
                }
                var payload = JSON.readTree(input.readNBytes(length));
                boolean unsigned = !query.containsKey("timestamp") && !query.containsKey("sign");
                requests.add(new Request("POST".equals(requestLine[0]) && "/robot/proxy".equals(uri.getRawPath())
                        && "two".equals(query.get("site")) && query.size() == (unsigned ? 2 : 4),
                        TOKEN.equals(query.get("access_token")), signed(query, SIGNING), signed(query, ROTATED_SIGNING),
                        unsigned, authorization, payload));
                beforeReply.getAndSet(() -> { }).run();
                Integer responseCode = code;
                if (responseCode == null) continue;
                if (responseCode == 302 || responseCode == 503) {
                    var output = socket.getOutputStream();
                    String status = responseCode == 302 ? "302 Found\r\nLocation: " + endpoint() : "503 Service Unavailable";
                    byte[] body = JSON.writeValueAsBytes(Map.of("errcode", responseCode));
                    output.write(("HTTP/1.1 " + status + "\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: "
                            + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    output.write(body);
                    output.flush();
                    continue;
                }
                byte[] reply = responseCode == MALFORMED_RECEIPT
                        ? "{\"errcode\":0}{\"errcode\":310000}".getBytes(StandardCharsets.US_ASCII)
                        : JSON.writeValueAsBytes(Map.of("errcode", responseCode, "errmsg",
                                query.get("access_token") + " " + query.get("sign")));
                var output = socket.getOutputStream();
                output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: "
                        + reply.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                output.write(reply);
                output.flush();
            } catch (IOException ignored) {
                // A closed peer has no receipt. Each accepted socket is counted independently.
            }
        }
    }

    private static boolean signed(Map<String, String> query, String signingSecret) {
        try {
            String timestamp = query.get("timestamp");
            if (Math.abs(Instant.now().toEpochMilli() - Long.parseLong(timestamp)) > 60_000) return false;
            byte[] key = signingSecret.getBytes(StandardCharsets.UTF_8);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            String sign = Base64.getEncoder().encodeToString(mac.doFinal((timestamp + "\n" + signingSecret)
                    .getBytes(StandardCharsets.UTF_8)));
            return sign.equals(query.get("sign"));
        } catch (Exception invalid) {
            return false;
        }
    }

    private static String line(BufferedInputStream input) throws IOException {
        var text = new StringBuilder();
        for (int next = input.read(); next >= 0; next = input.read()) {
            if (next == '\n') return text.toString().stripTrailing();
            text.append((char) next);
        }
        throw new IOException("Controlled peer closed");
    }

    URI endpoint() { return URI.create("https://robot-fixture.test:" + listener.getLocalPort() + "/robot/proxy?site=two"); }
    SSLContext sslContext() { return identity.sslContext(); }
    int connections() { return connections.get(); }
    Request next() throws InterruptedException { return requests.poll(5, TimeUnit.SECONDS); }
    void responseCode(Integer value) { code = value; }
    void beforeReply(Runnable callback) { beforeReply.set(callback); }

    @Override
    public void close() throws Exception {
        listener.close();
        worker.join();
        identity.close();
    }
}
