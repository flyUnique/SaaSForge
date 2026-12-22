package io.saasforge.app.credential.storage;

import io.saasforge.credential.core.model.CredentialMaterial.AwsAccessKey;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.core.service.CredentialUsePermit;
import io.saasforge.error.ErrorType;
import io.saasforge.file.adapter.storage.BoundedStorageDns;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.minio.BucketExistsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.credentials.StaticProvider;
import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Request;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.earlier;

/** Only the two native bucket actions admitted by the owning PLATFORM service. */
final class MinioBucketBootstrapTransport implements AutoCloseable {
    enum Action {
        EXISTS("HEAD"), CREATE("PUT");

        private final String method;
        Action(String method) { this.method = method; }
    }

    private record Cutoff(Instant wall, long nano) {
        boolean expired(Clock clock) { return nano - System.nanoTime() <= 0 || !wall.isAfter(clock.instant()); }

        long remainingNanos(Clock clock, long nowNanos) {
            long remaining = nano - nowNanos;
            var wallRemaining = Duration.between(clock.instant(), wall);
            if (remaining <= 0 || wallRemaining.isZero() || wallRemaining.isNegative()) throw expiredExecution();
            return wallRemaining.compareTo(Duration.ofNanos(remaining)) < 0 ? wallRemaining.toNanos() : remaining;
        }

        Cutoff earlierThan(Cutoff other) {
            return new Cutoff(earlier(wall, other.wall), nano - other.nano < 0 ? nano : other.nano);
        }
    }

    private record Peer(Target target, URI endpoint, InetAddress address) {
        List<InetAddress> lookup(String hostname) throws UnknownHostException {
            String host = endpoint.getHost();
            if (!host.equalsIgnoreCase(hostname)
                    && !(host.startsWith("[") && host.substring(1, host.length() - 1).equalsIgnoreCase(hostname))) {
                throw new UnknownHostException("MinIO bucket hostname mismatch");
            }
            return List.of(address);
        }
    }

    private final Clock clock;
    private final BoundedStorageDns dns;

    MinioBucketBootstrapTransport(Clock clock) { this(clock, Dns.SYSTEM); }

    MinioBucketBootstrapTransport(Clock clock, Dns resolver) {
        this.clock = clock;
        this.dns = new BoundedStorageDns(resolver, Duration.ofSeconds(2));
    }

    Invocation invocation(Duration budget) { return new Invocation(budget); }

    final class Invocation {
        private final long startedNanos = System.nanoTime();
        private final Instant startedAt = clock.instant();
        private final Cutoff limit;
        private Peer pinned;

        private Invocation(Duration budget) {
            limit = new Cutoff(startedAt.plus(budget), startedNanos + budget.toNanos());
        }

        Instant wallDeadline() { return limit.wall(); }

        long remainingNanos() { return limit.remainingNanos(clock, System.nanoTime()); }

        boolean execute(Target target, Action action, AwsAccessKey key, CredentialUsePermit permit) {
            var beforeAdmission = credentialCutoff(key, permit);
            permit.consume();
            var deadline = beforeAdmission.earlierThan(credentialCutoff(key, permit));
            final Peer peer;
            try {
                peer = pin(target, deadline);
            } catch (UnknownHostException unavailable) {
                throw failed();
            }
            if (deadline.expired(clock)) throw expiredExecution();
            return wire(peer, action, key, deadline);
        }

        private Cutoff credentialCutoff(AwsAccessKey key, CredentialUsePermit permit) {
            Instant wall = earlier(limit.wall(), permit.expiresAt());
            if (key.expiresAt() != null) wall = earlier(wall, key.expiresAt());
            if (!wall.isAfter(startedAt)) throw expiredExecution();

            // Absolute credential expiry maps to the invocation's original wall/monotonic pair.
            // A newer wall reading may only tighten that mapping.
            var absolute = new Cutoff(wall, startedNanos + Duration.between(startedAt, wall).toNanos());
            long nowNanos = System.nanoTime();
            return new Cutoff(wall, nowNanos + absolute.remainingNanos(clock, nowNanos));
        }

        private Peer pin(Target target, Cutoff deadline) throws UnknownHostException {
            if (pinned != null) {
                if (!pinned.target().equals(target)) throw new UnknownHostException("MinIO bucket target changed");
                return pinned;
            }
            URI endpoint = URI.create(target.endpoint());
            String host = endpoint.getHost();
            var addresses = dns.lookup(host, Duration.ofNanos(deadline.remainingNanos(clock, System.nanoTime())));
            if (addresses.isEmpty()) throw new UnknownHostException("MinIO bucket address unavailable");
            InetAddress selected = addresses.getFirst();
            if (selected.isAnyLocalAddress() || selected.isMulticastAddress()
                    || "http".equals(endpoint.getScheme()) && !exactLoopback(host, selected)) {
                throw new UnknownHostException("MinIO bucket address refused");
            }
            pinned = new Peer(target, endpoint, selected);
            return pinned;
        }
    }

    private boolean wire(Peer peer, Action action, AwsAccessKey key, Cutoff deadline) {
        Target target = peer.target();
        URI endpoint = peer.endpoint();
        String path = "/" + target.bucket();
        var sent = new AtomicBoolean();
        var builder = new OkHttpClient.Builder().dns(peer::lookup).proxy(Proxy.NO_PROXY).fastFallback(false)
                .connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS))
                .connectTimeout(Duration.ofSeconds(2)).readTimeout(Duration.ofSeconds(5)).writeTimeout(Duration.ofSeconds(5))
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .addInterceptor(chain -> {
                    requireRequest(chain.request(), endpoint, path, action);
                    if (deadline.expired(clock)) throw new IOException("MinIO bucket dispatch expired");
                    return chain.proceed(chain.request());
                })
                .addNetworkInterceptor(chain -> {
                    requireRequest(chain.request(), endpoint, path, action);
                    if (deadline.expired(clock) || !peer.address().equals(chain.connection().route().socketAddress().getAddress())
                            || !sent.compareAndSet(false, true)) throw new IOException("MinIO bucket dispatch refused");
                    var response = chain.proceed(chain.request());
                    // Only an absent bucket is an actionable SDK error. Refuse other responses before
                    // SDK error-body parsing or OkHttp status follow-ups (including 503 + Retry-After: 0).
                    int code = response.code();
                    if (response.isSuccessful() || action == Action.EXISTS && code == 404) return response;
                    response.close();
                    throw new IOException("MinIO bucket response refused");
                });
        var http = new OkHttpClient(builder) {
            @Override public Call newCall(Request request) {
                var call = super.newCall(request);
                call.timeout().deadlineNanoTime(deadline.nano());
                return call;
            }
        };
        // The URL and SDK retain the registered hostname for Host, SigV4 and TLS verification.
        try (var client = MinioClient.builder().endpoint(target.endpoint()).region(target.region())
                .credentialsProvider(new StaticProvider(key.accessKeyId(), key.secretAccessKey(), key.sessionToken()))
                .httpClient(http, true).build()) {
            client.disableVirtualStyleEndpoint();
            if (action == Action.EXISTS) {
                return client.bucketExists(BucketExistsArgs.builder().bucket(target.bucket()).region(target.region()).build());
            }
            client.makeBucket(MakeBucketArgs.builder().bucket(target.bucket()).region(target.region()).build());
            return true;
        } catch (Exception unavailable) {
            throw failed();
        } finally {
            http.dispatcher().cancelAll();
            http.connectionPool().evictAll();
            http.dispatcher().executorService().shutdown();
        }
    }

    private static boolean exactLoopback(String host, InetAddress address) {
        return "127.0.0.1".equals(host) && host.equals(address.getHostAddress())
                || "[::1]".equals(host) && address instanceof Inet6Address && address.isLoopbackAddress();
    }

    private static void requireRequest(Request request, URI endpoint, String path, Action action) throws IOException {
        URI url = request.url().uri();
        if (!action.method.equals(request.method()) || !endpoint.getScheme().equals(url.getScheme())
                || !endpoint.getHost().equalsIgnoreCase(url.getHost()) || port(endpoint) != port(url)
                || !path.equals(url.getRawPath()) || url.getRawQuery() != null) {
            throw new IOException("MinIO bucket target mismatch");
        }
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equals(uri.getScheme()) ? 443 : 80;
    }

    private static CredentialException expiredExecution() {
        return new CredentialException(ErrorType.CONFLICT, "FILE_STORAGE_BOOTSTRAP_EXPIRED");
    }

    private static FileStorageException failed() {
        return new FileStorageException("Managed MinIO bucket bootstrap failed", null);
    }

    @Override public void close() { dns.close(); }
}
