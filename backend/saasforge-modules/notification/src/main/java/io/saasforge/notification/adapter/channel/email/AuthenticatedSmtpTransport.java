package io.saasforge.notification.adapter.channel.email;

import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageResult;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.URLName;
import jakarta.mail.internet.MimeMessage;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPTransport;

import javax.net.SocketFactory;
import javax.net.ssl.SSLSocketFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** One Angus SMTP transport per admitted send. Neither the Spring MIME factory nor a shared Session holds material. */
final class AuthenticatedSmtpTransport {
    private final SmtpConnection connection;
    private final Clock clock;

    AuthenticatedSmtpTransport(SmtpConnection connection, Clock clock) {
        this.connection = connection;
        this.clock = clock;
    }

    SendMessageResult send(MimeMessage message, String messageId, String username, String password,
            Instant deadline, Runnable beforeAuth, Runnable beforeAuthResponse, Runnable beforeData) {
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isNegative() || remaining.isZero()) {
            return failure("EMAIL_SEND_DEADLINE", SendFailureDisposition.RETRYABLE);
        }
        var sockets = new DeadlineSocketFactory(connection.tls() == SmtpConnection.Tls.IMPLICIT
                ? SSLSocketFactory.getDefault() : SocketFactory.getDefault());
        var properties = mailProperties(remaining);
        properties.put(connection.tls() == SmtpConnection.Tls.IMPLICIT
                ? "mail.smtp.ssl.socketFactory" : "mail.smtp.socketFactory", sockets);
        properties.setProperty("mail.smtp.socketFactory.fallback", "false");
        var transport = new Attempt(Session.getInstance(properties), beforeAuth, beforeAuthResponse, beforeData, deadline);
        var alarm = new CompletableFuture<Void>();
        alarm.orTimeout(Math.max(1, remaining.toMillis()), TimeUnit.MILLISECONDS).exceptionally(failure -> {
            sockets.close();
            return null;
        });
        try {
            String header = message.getMessageID();
            message.saveChanges();
            message.setHeader("Message-ID", header);
            if (!clock.instant().isBefore(deadline)) {
                return failure("EMAIL_SEND_DEADLINE", SendFailureDisposition.RETRYABLE);
            }
            transport.connect(connection.host(), connection.port(), username, password);
            if (!transport.authenticated) {
                return failure("EMAIL_SMTP_AUTH_UNAVAILABLE", SendFailureDisposition.PERMANENT);
            }
            transport.sendMessage(message, message.getAllRecipients());
            return new SendMessageResult(true, messageId, "ACCEPTED", null, null);
        } catch (AuthenticationFailedException refused) {
            // Angus may replace a local admission exception while unwinding its authentication state.
            if (transport.authAdmissionFailure != null) throw transport.authAdmissionFailure;
            if (transport.authDeadlineExpired) {
                return failure("EMAIL_SEND_DEADLINE", SendFailureDisposition.RETRYABLE);
            }
            return failure("EMAIL_SMTP_AUTH_REJECTED", SendFailureDisposition.PERMANENT);
        } catch (SMTPSendFailedException refused) {
            int code = refused.getReturnCode();
            if (code >= 400 && code < 600) {
                return failure("EMAIL_SMTP_REJECTED", code < 500 ? SendFailureDisposition.RETRYABLE : SendFailureDisposition.PERMANENT);
            }
            return uncertain(transport);
        } catch (MessagingException failure) {
            return uncertain(transport);
        } finally {
            try {
                transport.close();
            } catch (MessagingException closing) {
                // QUIT occurs after the decision and cannot change a DATA receipt.
            } finally {
                alarm.complete(null);
                sockets.close();
            }
        }
    }

    private static SendMessageResult uncertain(Attempt transport) {
        return transport.dataStarted ? failure("EMAIL_ACCEPTANCE_UNKNOWN", SendFailureDisposition.UNKNOWN)
                : failure("EMAIL_SEND_FAILED", SendFailureDisposition.RETRYABLE);
    }

    static SendMessageResult failure(String code, SendFailureDisposition disposition) {
        String status = disposition == SendFailureDisposition.UNKNOWN ? "UNKNOWN" : "REJECTED";
        return new SendMessageResult(false, null, status, code,
                disposition == SendFailureDisposition.UNKNOWN ? "SMTP acceptance is unknown" : "SMTP message was not accepted",
                null, disposition);
    }

    private Properties mailProperties(Duration remaining) {
        var properties = new Properties();
        properties.setProperty("mail.smtp.auth", "true");
        properties.setProperty("mail.smtp.sasl.enable", "false");
        properties.setProperty("mail.smtp.ssl.enable", String.valueOf(connection.tls() == SmtpConnection.Tls.IMPLICIT));
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        properties.setProperty("mail.smtp.starttls.enable", String.valueOf(connection.tls() == SmtpConnection.Tls.STARTTLS));
        properties.setProperty("mail.smtp.starttls.required", String.valueOf(connection.tls() == SmtpConnection.Tls.STARTTLS));
        properties.setProperty("mail.smtp.connectiontimeout", timeout(connection.connectionTimeout(), remaining));
        properties.setProperty("mail.smtp.timeout", timeout(connection.readTimeout(), remaining));
        properties.setProperty("mail.smtp.writetimeout", timeout(connection.writeTimeout(), remaining));
        properties.setProperty("mail.smtp.quitwait", "false");
        return properties;
    }

    private static String timeout(Duration configured, Duration remaining) {
        Duration budget = configured.compareTo(remaining) < 0 ? configured : remaining;
        return Long.toString(Math.max(1, Math.min(Integer.MAX_VALUE, budget.toMillis())));
    }

    /** Angus borrows the unconnected socket and applies its own connect, read, write and TLS options. */
    private static final class DeadlineSocketFactory extends SocketFactory {
        private final SocketFactory delegate;
        private Socket socket;
        private boolean closed;

        private DeadlineSocketFactory(SocketFactory delegate) {
            this.delegate = delegate;
        }

        @Override
        public synchronized Socket createSocket() throws IOException {
            if (closed) throw new SocketTimeoutException("SMTP deadline expired");
            socket = delegate.createSocket();
            return socket;
        }

        @Override public Socket createSocket(String host, int port) { throw new UnsupportedOperationException(); }
        @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) { throw new UnsupportedOperationException(); }
        @Override public Socket createSocket(InetAddress host, int port) { throw new UnsupportedOperationException(); }
        @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) { throw new UnsupportedOperationException(); }

        synchronized void close() {
            closed = true;
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException closing) {
                    // There is no reusable connection after the deadline or normal completion.
                }
            }
        }
    }

    private final class Attempt extends SMTPTransport {
        private final Runnable beforeAuth;
        private final Runnable beforeAuthResponse;
        private final Runnable beforeData;
        private final Instant deadline;
        private boolean authStarted;
        private boolean awaitingAuthResponse;
        private boolean authenticated;
        private boolean authDeadlineExpired;
        private RuntimeException authAdmissionFailure;
        private boolean dataStarted;

        private Attempt(Session session, Runnable beforeAuth, Runnable beforeAuthResponse, Runnable beforeData, Instant deadline) {
            super(session, new URLName("smtp", connection.host(), connection.port(), null, null, null));
            this.beforeAuth = beforeAuth;
            this.beforeAuthResponse = beforeAuthResponse;
            this.beforeData = beforeData;
            this.deadline = deadline;
        }

        @Override
        public synchronized int simpleCommand(String command) throws MessagingException {
            // Angus sends its initial AUTH here and uses this overload for some continuations.
            if (command.regionMatches(true, 0, "AUTH ", 0, 5)) {
                if (authStarted) throw new AuthenticationFailedException("SMTP_AUTH_REPEATED");
                admitAuthFrame(beforeAuth);
                authStarted = true;
                return recordAuthReply(super.simpleCommand(command));
            }
            if (!awaitingAuthResponse) return super.simpleCommand(command);
            admitAuthFrame(beforeAuthResponse);
            return recordAuthReply(super.simpleCommand(command));
        }

        @Override
        protected int simpleCommand(byte[] command) throws MessagingException {
            // Angus LOGIN and DIGEST-MD5 send their challenge responses through this overload.
            if (!awaitingAuthResponse) throw new AuthenticationFailedException("SMTP_AUTH_CHALLENGE_REQUIRED");
            admitAuthFrame(beforeAuthResponse);
            return recordAuthReply(super.simpleCommand(command));
        }

        private void admitAuthFrame(Runnable admission) throws MessagingException {
            awaitingAuthResponse = false;
            requireAuthDeadline();
            try {
                admission.run();
            } catch (RuntimeException denied) {
                authAdmissionFailure = denied;
                throw denied;
            }
            requireAuthDeadline();
        }

        private void requireAuthDeadline() throws MessagingException {
            authDeadlineExpired = !clock.instant().isBefore(deadline);
            if (authDeadlineExpired) throw new MessagingException("SMTP_SEND_DEADLINE");
        }

        private int recordAuthReply(int reply) {
            awaitingAuthResponse = reply == 334;
            authenticated = reply == 235;
            return reply;
        }

        @Override
        protected void mailFrom() throws MessagingException {
            requireAuthenticated();
            super.mailFrom();
        }

        private void requireAuthenticated() throws MessagingException {
            if (!authenticated) throw new AuthenticationFailedException("SMTP_AUTH_FENCE_REQUIRED");
            requireDeadline();
        }

        private void requireDeadline() throws MessagingException {
            if (!clock.instant().isBefore(deadline)) throw new MessagingException("SMTP_SEND_DEADLINE");
        }

        @Override
        protected OutputStream data() throws MessagingException {
            requireAuthenticated();
            beforeData.run();
            requireDeadline();
            dataStarted = true;
            return super.data();
        }
    }
}
