package io.saasforge.testsupport;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Loopback SMTP AUTH and DATA receiver using exclusively synthetic fixture material. */
public final class ControlledSmtpServer implements AutoCloseable {
    public static final String USERNAME = "smtp-fixture-user";
    public static final String PASSWORD = "smtp-fixture-password";
    private final ServerSocket server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
    private final BlockingQueue<byte[]> messages = new LinkedBlockingQueue<>();
    private final AtomicInteger connections = new AtomicInteger();
    private final AtomicInteger authenticated = new AtomicInteger();
    private final Thread worker;
    private volatile boolean loseReceipt;
    private volatile Duration receiptDelay = Duration.ZERO;
    private final AtomicInteger authAttempts = new AtomicInteger();
    private volatile Runnable beforeEhloReply = () -> { };
    private volatile Runnable afterAuth = () -> { };

    private final AtomicInteger loginUsernames = new AtomicInteger();
    private final AtomicInteger loginPasswords = new AtomicInteger();
    private volatile boolean loginEnabled;
    private volatile Runnable beforeUsernameChallenge = () -> { };
    private volatile Runnable beforePasswordChallenge = () -> { };

    public void loginEnabled(boolean enabled) { loginEnabled = enabled; }
    public int loginUsernames() { return loginUsernames.get(); }
    public int loginPasswords() { return loginPasswords.get(); }
    public void beforeUsernameChallenge(Runnable action) { beforeUsernameChallenge = action; }
    public void beforePasswordChallenge(Runnable action) { beforePasswordChallenge = action; }

    public ControlledSmtpServer() throws IOException {
        worker = Thread.ofVirtual().name("controlled-smtp-server").start(this::serve);
    }

    public int port() { return server.getLocalPort(); }
    public int connections() { return connections.get(); }
    public int authenticated() { return authenticated.get(); }
    public int authAttempts() { return authAttempts.get(); }
    public void beforeEhloReply(Runnable action) { beforeEhloReply = action; }
    public void loseReceipt(boolean loseReceipt) { this.loseReceipt = loseReceipt; }
    public void delayReceipt(Duration delay) { receiptDelay = delay; }
    public void afterAuth(Runnable action) { afterAuth = action; }

    public byte[] awaitMessage(Duration timeout) throws InterruptedException {
        return messages.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void serve() {
        while (!server.isClosed()) {
            try (var socket = server.accept()) {
                connections.incrementAndGet();
                receive(socket);
            } catch (IOException closedOrDisconnected) {
                if (server.isClosed()) return;
            }
        }
    }

    private void receive(Socket socket) throws IOException {
        socket.setSoTimeout(5000);
        var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
        var writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.US_ASCII));
        boolean authorized = false;
        reply(writer, "220 fixture.example ESMTP");
        for (String line; (line = reader.readLine()) != null;) {
            String command = line.toUpperCase(Locale.ROOT);
            if (command.startsWith("EHLO ") || command.startsWith("HELO ")) {
                beforeEhloReply.run();
                reply(writer, "250-fixture.example\r\n250 AUTH " + (loginEnabled ? "LOGIN" : "PLAIN"));
            } else if (command.equals("AUTH LOGIN") && loginEnabled) {
                authAttempts.incrementAndGet();
                challenge(writer, "334 VXNlcm5hbWU6", beforeUsernameChallenge);
                if (!encoded(USERNAME).equals(reader.readLine())) return;
                loginUsernames.incrementAndGet();
                challenge(writer, "334 UGFzc3dvcmQ6", beforePasswordChallenge);
                if (!encoded(PASSWORD).equals(reader.readLine())) return;
                loginPasswords.incrementAndGet();
                authenticated.incrementAndGet();
                authorized = true;
                reply(writer, "235 2.7.0 Authentication successful");
            } else if (command.startsWith("AUTH PLAIN")) {
                authAttempts.incrementAndGet();
                String token = line.length() > 11 ? line.substring(11) : null;
                if (token == null) {
                    reply(writer, "334 ");
                    token = reader.readLine();
                }
                authorized = valid(token);
                if (authorized) {
                    authenticated.incrementAndGet();
                    afterAuth.run();
                }
                reply(writer, authorized ? "235 2.7.0 Authentication successful" : "535 5.7.8 Authentication rejected");
            } else if (command.equals("QUIT")) {
                reply(writer, "221 bye");
                return;
            } else if (!authorized) {
                reply(writer, "530 Authentication required");
            } else if (command.startsWith("MAIL FROM:") || command.startsWith("RCPT TO:") || command.equals("RSET")) {
                reply(writer, "250 OK");
            } else if (command.equals("DATA")) {
                reply(writer, "354 End with dot");
                var data = new StringBuilder();
                while ((line = reader.readLine()) != null && !line.equals(".")) {
                    data.append(line.startsWith("..") ? line.substring(1) : line).append("\r\n");
                }
                if (line == null) return;
                messages.add(data.toString().getBytes(StandardCharsets.ISO_8859_1));
                if (loseReceipt) return;
                try {
                    Thread.sleep(receiptDelay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
                reply(writer, "250 2.0.0 queued");
            } else {
                reply(writer, "500 unexpected command");
            }
        }
    }

    private static boolean valid(String token) {
        if (token == null) return false;
        String material = new String(Base64.getDecoder().decode(token), StandardCharsets.UTF_8);
        return material.equals("\0" + USERNAME + "\0" + PASSWORD) || material.equals(USERNAME + "\0" + USERNAME + "\0" + PASSWORD);
    }

    private static String encoded(String fixtureValue) {
        return Base64.getEncoder().encodeToString(fixtureValue.getBytes(StandardCharsets.UTF_8));
    }

    private static void challenge(BufferedWriter writer, String response, Runnable duringRead) throws IOException {
        writer.write(response);
        writer.flush();
        duringRead.run();
        reply(writer, "");
    }

    private static void reply(BufferedWriter writer, String reply) throws IOException {
        writer.write(reply);
        writer.write("\r\n");
        writer.flush();
    }

    @Override
    public void close() throws IOException {
        server.close();
        worker.interrupt();
    }
}
