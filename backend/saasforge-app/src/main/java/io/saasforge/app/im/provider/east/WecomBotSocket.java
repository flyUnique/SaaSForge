package io.saasforge.app.im.provider.east;

import io.saasforge.app.im.provider.ImProviderAdapter.Config;
import io.saasforge.app.im.provider.ImProviderAdapter.Inbound;
import io.saasforge.app.im.provider.ImProviderAdapter.Mode;
import io.saasforge.app.im.provider.ImProviderAdapter.Receiver;
import io.saasforge.app.im.provider.ImProviderAdapter.SendResult;
import io.saasforge.app.im.provider.ImProviderAdapter.Transport;
import java.io.IOException;
import java.net.URI;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static io.saasforge.app.im.provider.east.EastImProtocol.INVALID_TARGET;
import static io.saasforge.app.im.provider.east.EastImProtocol.JSON;
import static io.saasforge.app.im.provider.east.EastImProtocol.NO_RECEIPT;
import static io.saasforge.app.im.provider.east.EastImProtocol.REJECTED;
import static io.saasforge.app.im.provider.east.EastImProtocol.value;
import static io.saasforge.app.im.provider.east.WecomImProviderAdapter.APP_SECRET;

final class WecomBotSocket {
    private static final String BOT_ID = "bot_id";
    private static final URI GATEWAY = URI.create("wss://openws.work.weixin.qq.com");
    private static final Duration SOCKET_POLL = Duration.ofSeconds(1);
    private static final long PING_NANOS = Duration.ofSeconds(30).toNanos();
    private static final long ACK_NANOS = Duration.ofSeconds(8).toNanos();
    private static final String UNAVAILABLE = "IM_WECOM_BOT_SOCKET_UNAVAILABLE";
    private static final String SUBSCRIBE = "aibot_subscribe";
    private static final String MESSAGE = "aibot_msg_callback";
    private static final String RESPONSE = "aibot_respond_msg";
    private static final String SEND = "aibot_send_msg";
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    static void verify(Transport transport, String bot, String secret) throws IOException, InterruptedException {
        var inbox = new EastSocketInbox(256 * 1024, false);
        WebSocket socket = transport.socket(GATEWAY, inbox);
        var config = new Config(bot, Mode.STREAM, Map.of(), Map.of(APP_SECRET, secret));
        var session = new Session(config, socket, inbox);
        try {
            session.authenticate(bot, secret);
        } finally {
            session.close();
        }
    }

    void listen(Config config, Transport transport, Receiver receiver) throws InterruptedException {
        String bot = config.accountId();
        String secret = config.secret(APP_SECRET);
        if (!EastImProtocol.id(bot) || secret.isBlank()) {
            throw new IllegalStateException(UNAVAILABLE);
        }
        String key = config.connectionKey();
        try {
            var inbox = new EastSocketInbox(256 * 1024, false);
            WebSocket socket = transport.socket(GATEWAY, inbox);
            Session session = new Session(config, socket, inbox);
            try {
                session.authenticate(bot, secret);
                if (!receiver.isActive()) {
                    return;
                }
                if (sessions.putIfAbsent(key, session) != null) {
                    throw new IOException(UNAVAILABLE);
                }
                session.read(receiver, bot);
            } finally {
                sessions.remove(key, session);
                session.close();
            }
        } catch (IOException | JacksonException failure) {
            throw new IllegalStateException(UNAVAILABLE);
        }
    }

    SendResult send(Config config, JsonNode address, String text, Runnable admit) {
        String recipient = value(address, "recipient");
        if (!EastImProtocol.id(recipient) || "@all".equalsIgnoreCase(recipient) || text.isBlank()
                || !config.accountId().equals(value(address, BOT_ID))) {
            return SendResult.rejected(INVALID_TARGET);
        }
        Session session = sessions.get(config.connectionKey());
        if (session == null || !session.config.equals(config)) {
            return SendResult.retryable(UNAVAILABLE);
        }
        return session.send(recipient, text, admit);
    }

    private static final class Session {
        private final Config config;
        private final WebSocket socket;
        private final EastSocketInbox inbox;
        private final ReentrantLock writer = new ReentrantLock();
        private final Semaphore requests = new Semaphore(32);
        private final Map<String, CompletableFuture<Long>> replies = new ConcurrentHashMap<>();
        private volatile boolean closed;

        private Session(Config config, WebSocket socket, EastSocketInbox inbox) {
            this.config = config;
            this.socket = socket;
            this.inbox = inbox;
        }

        private void authenticate(String bot, String secret) throws IOException, InterruptedException {
            String request = requestId(SUBSCRIBE);
            if (!write(SUBSCRIBE, request, Map.of("bot_id", bot, "secret", secret))) {
                throw new IOException(UNAVAILABLE);
            }
            byte[] payload = inbox.poll(socket, Duration.ofSeconds(5));
            if (payload == null) {
                throw new IOException(UNAVAILABLE);
            }
            JsonNode response = JSON.readTree(payload);
            JsonNode code = response.path("errcode");
            if (!request.equals(requestId(response)) || !code.isIntegralNumber() || code.longValue() != 0) {
                throw new IOException(UNAVAILABLE);
            }
        }

        private void read(Receiver receiver, String bot) throws IOException, InterruptedException {
            String pingRequest = null;
            long pingAt = System.nanoTime();
            while (receiver.isActive() && !inbox.isClosed()) {
                byte[] payload = inbox.poll(socket, SOCKET_POLL);
                if (payload != null) {
                    JsonNode frame = JSON.readTree(payload);
                    String command = value(frame, "cmd");
                    String request = requestId(frame);
                    JsonNode code = frame.path("errcode");
                    if (MESSAGE.equals(command)) {
                        receive(receiver, frame.path("body"), request, bot);
                    } else if ("aibot_event_callback".equals(command)
                            && "disconnected_event".equals(value(frame.path("body").path("event"), "eventtype"))) {
                        return;
                    } else if (command.isEmpty() && code.isIntegralNumber()) {
                        if (request.equals(pingRequest)) {
                            if (code.longValue() != 0) {
                                throw new IOException(UNAVAILABLE);
                            }
                            pingRequest = null;
                        } else {
                            CompletableFuture<Long> waiting = replies.get(request);
                            if (waiting != null) {
                                waiting.complete(code.longValue());
                            }
                        }
                    }
                }
                long now = System.nanoTime();
                if (pingRequest != null && now - pingAt > ACK_NANOS) {
                    throw new IOException(UNAVAILABLE);
                }
                if (pingRequest == null && now - pingAt >= PING_NANOS) {
                    pingRequest = requestId("ping");
                    if (!write("ping", pingRequest, null)) {
                        return;
                    }
                    pingAt = now;
                }
            }
        }

        private void receive(Receiver receiver, JsonNode body, String request, String bot)
                throws IOException, InterruptedException {
            if (request.isEmpty() || request.length() > 512 || !bot.equals(value(body, "aibotid"))
                    || !"single".equals(value(body, "chattype")) || !"text".equals(value(body, "msgtype"))) {
                return;
            }
            String sender = value(body.path("from"), "userid");
            ObjectNode address = JSON.createObjectNode().put("recipient", sender).put(BOT_ID, bot);
            Inbound incoming = EastImProtocol.text(sender, sender, value(body, "msgid"), null,
                    value(body.path("text"), "content"), address);
            if (incoming == null) {
                return;
            }
            if (!receiver.accept(incoming)) {
                throw new IOException("IM_WECOM_STREAM_INBOX_REJECTED");
            }
            if (receiver.isActive()) {
                write(RESPONSE, request, Map.of("msgtype", "stream",
                        "stream", Map.of("id", UUID.randomUUID().toString(), "finish", true, "content", "")));
            }
        }

        private SendResult send(String recipient, String text, Runnable admit) {
            if (!requests.tryAcquire()) {
                return SendResult.retryable(UNAVAILABLE);
            }
            String request = requestId(SEND);
            CompletableFuture<Long> receipt = new CompletableFuture<>();
            replies.put(request, receipt);
            try {
                if (!write(SEND, request,
                        Map.of("chatid", recipient, "msgtype", "markdown", "markdown", Map.of("content", text)), admit)) {
                    return SendResult.retryable(UNAVAILABLE);
                }
                return receipt.get(8, TimeUnit.SECONDS) == 0
                        ? SendResult.accepted(null) : SendResult.rejected(REJECTED);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return SendResult.unknown(NO_RECEIPT);
            } catch (ExecutionException | TimeoutException | IOException failure) {
                return SendResult.unknown(NO_RECEIPT);
            } finally {
                replies.remove(request);
                requests.release();
            }
        }

        private boolean write(String command, String request, @Nullable Object payload)
                throws IOException, InterruptedException {
            return write(command, request, payload, () -> { });
        }

        private boolean write(String command, String request, @Nullable Object payload, Runnable admit)
                throws IOException, InterruptedException {
            ObjectNode frame = JSON.createObjectNode().put("cmd", command);
            frame.putObject("headers").put("req_id", request);
            if (payload != null) {
                frame.set("body", JSON.valueToTree(payload));
            }
            String raw = JSON.writeValueAsString(frame);
            writer.lockInterruptibly();
            try {
                if (closed || inbox.isClosed() || socket.isOutputClosed()) {
                    return false;
                }
                admit.run();
                EastSocketInbox.sent(socket.sendText(raw, true));
                return true;
            } finally {
                writer.unlock();
            }
        }

        private void close() {
            closed = true;
            socket.abort();
            replies.values().forEach(reply -> reply.completeExceptionally(new IOException(UNAVAILABLE)));
        }
    }

    private static String requestId(String command) {
        return command + "_" + UUID.randomUUID();
    }

    private static String requestId(JsonNode frame) {
        return value(frame.path("headers"), "req_id");
    }
}
