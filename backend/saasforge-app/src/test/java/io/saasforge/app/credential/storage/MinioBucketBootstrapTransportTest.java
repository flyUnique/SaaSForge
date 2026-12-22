package io.saasforge.app.credential.storage;

import io.saasforge.credential.core.model.CredentialMaterial.AwsAccessKey;
import io.saasforge.credential.core.service.CredentialUsePermit;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import okhttp3.Dns;
import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.saasforge.app.credential.storage.MinioBucketBootstrapTransport.Action.CREATE;
import static io.saasforge.app.credential.storage.MinioBucketBootstrapTransport.Action.EXISTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MinioBucketBootstrapTransportTest {
    private static final AwsAccessKey MATERIAL = new AwsAccessKey("fixture-key", "fixture-secret", null, null);

    @Test void wallRollbackCannotRenewTheCreateCallAndItsStalledPeerSeesEof() throws Exception {
        var clock = new AdjustableClock();
        var resolutions = new AtomicInteger();
        var headPermit = mock(CredentialUsePermit.class);
        var putPermit = mock(CredentialUsePermit.class);
        try (var peer = listen(); var worker = Executors.newVirtualThreadPerTaskExecutor();
                var transport = new MinioBucketBootstrapTransport(clock, hostname -> {
                    resolutions.incrementAndGet();
                    return Dns.SYSTEM.lookup(hostname);
                })) {
            var target = target("http://127.0.0.1", peer.getLocalPort());
            var invocation = transport.invocation(Duration.ofMillis(1500));
            var peerSawEof = worker.submit(() -> {
                try (var head = peer.accept()) {
                    head.setSoTimeout(3000);
                    var headers = request(new BufferedInputStream(head.getInputStream()));
                    assertThat(headers).startsWith("HEAD /deadline-fixture HTTP/1.1");
                    head.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
                }
                try (var put = peer.accept()) {
                    put.setSoTimeout(2800);
                    var input = new BufferedInputStream(put.getInputStream());
                    var headers = request(input);
                    assertThat(headers).startsWith("PUT /deadline-fixture HTTP/1.1");
                    int length = headers.lines().filter(line -> line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:"))
                            .mapToInt(line -> Integer.parseInt(line.substring(line.indexOf(':') + 1).trim())).findFirst().orElse(0);
                    assertThat(input.readNBytes(length)).hasSize(length);
                    try {
                        return input.read() == -1;
                    } catch (SocketTimeoutException stillOpen) {
                        return false;
                    }
                }
            });

            when(headPermit.expiresAt()).thenReturn(invocation.wallDeadline());
            when(putPermit.expiresAt()).thenReturn(invocation.wallDeadline());
            assertThat(invocation.execute(target, EXISTS, MATERIAL, headPermit)).isFalse();
            clock.offset = Duration.ofMinutes(-1);
            assertThatThrownBy(() -> invocation.execute(target, CREATE, MATERIAL, putPermit)).isInstanceOf(FileStorageException.class);
            assertThat(peerSawEof.get(4, TimeUnit.SECONDS)).isTrue();
            assertThat(resolutions).hasValue(1);
        }
    }

    @Test void refusedFirstAddressCannotDialTheAlternativeAddress() throws Exception {
        try (var alternate = listen();
                var transport = new MinioBucketBootstrapTransport(Clock.systemUTC(),
                        host -> List.of(InetAddress.getByName("::1"), InetAddress.getByName("127.0.0.1")))) {
            var invocation = transport.invocation(Duration.ofSeconds(3));
            var target = target("https://bootstrap-dns.test", alternate.getLocalPort());
            assertThatThrownBy(() -> invocation.execute(target, EXISTS, MATERIAL, permit(invocation.wallDeadline())))
                    .isInstanceOf(FileStorageException.class);
            alternate.setSoTimeout(300);
            assertThatThrownBy(() -> {
                try (var unexpected = alternate.accept()) {
                    assertThat(unexpected.isConnected()).isTrue();
                }
            }).isInstanceOf(SocketTimeoutException.class);
        }
    }

    @Test void pinnedTlsDialRetainsTheRegisteredServerName() throws Exception {
        try (var peer = listen(); var worker = Executors.newVirtualThreadPerTaskExecutor();
                var transport = new MinioBucketBootstrapTransport(Clock.systemUTC(),
                        host -> List.of(InetAddress.getByName("127.0.0.1")))) {
            var clientHello = worker.submit(() -> {
                try (var socket = peer.accept()) {
                    socket.setSoTimeout(2000);
                    var input = socket.getInputStream();
                    byte[] header = input.readNBytes(5);
                    assertThat(header).hasSize(5);
                    assertThat(header[0]).isEqualTo((byte) 22);
                    int length = Byte.toUnsignedInt(header[3]) * 256 + Byte.toUnsignedInt(header[4]);
                    return new String(input.readNBytes(length), StandardCharsets.US_ASCII);
                }
            });
            var invocation = transport.invocation(Duration.ofSeconds(3));
            assertThatThrownBy(() -> invocation.execute(target("https://bootstrap-dns.test", peer.getLocalPort()),
                    EXISTS, MATERIAL, permit(invocation.wallDeadline()))).isInstanceOf(FileStorageException.class);
            assertThat(clientHello.get(4, TimeUnit.SECONDS)).contains("bootstrap-dns.test");
        }
    }

    private static ServerSocket listen() throws IOException {
        var socket = new ServerSocket();
        socket.bind(new InetSocketAddress("127.0.0.1", 0));
        socket.setSoTimeout(4000);
        return socket;
    }

    private static Target target(String authority, int port) {
        return new Target(1L, "MINIO", "deadline-fixture", authority + ":" + port, "bootstrap-region", "bounded-read-region");
    }

    private static CredentialUsePermit permit(Instant expiresAt) {
        var permit = mock(CredentialUsePermit.class);
        when(permit.expiresAt()).thenReturn(expiresAt);
        return permit;
    }

    private static String request(BufferedInputStream input) throws IOException {
        var headers = new ByteArrayOutputStream();
        int suffix = 0;
        for (int next; (next = input.read()) != -1 && headers.size() < 8192; ) {
            headers.write(next);
            suffix = (suffix << 8) | next;
            if (suffix == 0x0d0a0d0a) return headers.toString(StandardCharsets.US_ASCII);
        }
        throw new IOException("Incomplete fixture HTTP headers");
    }

    static final class AdjustableClock extends Clock {
        volatile Duration offset = Duration.ZERO;

        @Override public Instant instant() { return Instant.now().plus(offset); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
    }
}
