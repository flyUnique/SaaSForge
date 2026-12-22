package io.saasforge.file.adapter.storage.minio;

import io.saasforge.file.adapter.storage.BoundedStorageDns;
import io.saasforge.file.adapter.storage.BoundedStorageInputStream;
import io.saasforge.file.adapter.storage.ClasspathObjectStorageObjects;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.adapter.storage.ManagedNativeObjectStorage;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.LegacyStorageReadPin;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.LegacyUploadVerification;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.file.port.VerifiedUploadVersion;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.Http.Method;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.Utils;
import io.minio.credentials.StaticProvider;
import okhttp3.Call;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.scheduling.TaskScheduler;

import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Explicit native capability, not an ObjectStoragePort bean. Each call obtains fresh owner/vault
 * admission and owns one immutable SDK generation. No cross-call client or secret cache exists.
 * The host's existing TaskScheduler bounds admitted streams; no new maintenance loop is created.
 */
public final class ManagedMinioObjectStorage implements ManagedNativeObjectStorage {
    private static final String CHECKSUM = "checksum-sha256";
    private static final String S3_VERSION = "x-amz-version-id";
    private static final String S3_CHECKSUM = "x-amz-checksum-sha256";
    private static final int MAX_BUFFER = 16 * 1024 * 1024;
    private static final int MAX_STREAM = 128 * 1024 * 1024;
    private final Target target;
    private final URI endpoint;
    private final boolean legacyReads;
    private final boolean loopbackHostname;
    private final StorageManagedCredentialPort credentials;
    private final Clock clock;
    private final TaskScheduler scheduler;
    private final BoundedStorageDns dns;
    private final AtomicBoolean closed = new AtomicBoolean();
    private int resolverUsers;

    public ManagedMinioObjectStorage(Target target, StorageManagedCredentialPort credentials, Clock clock, TaskScheduler scheduler) {
        this(target, credentials, clock, scheduler, Dns.SYSTEM);
    }

    public ManagedMinioObjectStorage(Target target, StorageManagedCredentialPort credentials, Clock clock, TaskScheduler scheduler, Dns resolver) {
        this(target, credentials, clock, scheduler, resolver, false);
    }

    public static ManagedMinioObjectStorage forLegacyReads(Target target, StorageManagedCredentialPort credentials,
            Clock clock, TaskScheduler scheduler) {
        return new ManagedMinioObjectStorage(target, credentials, clock, scheduler, Dns.SYSTEM, true);
    }

    private ManagedMinioObjectStorage(Target target, StorageManagedCredentialPort credentials, Clock clock,
            TaskScheduler scheduler, Dns resolver, boolean legacyReads) {
        this.target = Objects.requireNonNull(target);
        this.endpoint = URI.create(target.endpoint());
        this.legacyReads = legacyReads;
        this.loopbackHostname = legacyReads && "http".equals(endpoint.getScheme()) && "localhost".equalsIgnoreCase(endpoint.getHost());
        this.credentials = Objects.requireNonNull(credentials);
        this.clock = Objects.requireNonNull(clock);
        this.scheduler = Objects.requireNonNull(scheduler);
        if (!"MINIO".equals(target.provider()) || !target.region().matches("[a-z0-9-]{1,64}")
                || (target.boundedReadRegion() == null ? !legacyReads : !target.boundedReadRegion().matches("[a-z0-9-]{1,64}"))
                || !(endpoint.getRawPath().isEmpty() || endpoint.getRawPath().equals("/"))
                || !("https".equals(endpoint.getScheme()) || "http".equals(endpoint.getScheme())
                && (endpoint.getHost().equals("127.0.0.1") || endpoint.getHost().equals("[::1]") || loopbackHostname)))
            throw new IllegalArgumentException("Exact HTTPS or loopback MinIO target required");
        this.dns = new BoundedStorageDns(loopbackHostname ? hostname -> {
            if (!endpoint.getHost().equalsIgnoreCase(hostname)) throw new UnknownHostException("storage host mismatch");
            var addresses = resolver.lookup(hostname);
            if (addresses.isEmpty() || !addresses.stream().allMatch(InetAddress::isLoopbackAddress))
                throw new UnknownHostException("storage loopback required");
            return addresses;
        } : resolver, Duration.ofSeconds(2));
    }

    public void putObject(StorageCredentialExecution execution, FileStorageOperation operation, PutObjectRequest request) {
        require(operation, FileStorageOperation.Action.WRITE, request.objectKey());
        var id = operation.identity();
        if (!Objects.equals(id.fileCode(), request.fileCode()) || !Objects.equals(id.contentType(), request.contentType())
                || !Objects.equals(id.sizeBytes(), request.sizeBytes()) || !Objects.equals(id.checksumSha256(), request.checksumSha256()))
            throw denied();
        use(execution, operation, handle -> {
            handle.client.putObject(PutObjectArgs.builder().bucket(target.bucket()).object(request.objectKey())
                    .contentType(request.contentType()).userMetadata(Map.of(CHECKSUM, request.checksumSha256()))
                    .stream(request.inputStream(), request.sizeBytes(), -1L).build());
            return null;
        });
    }

    @Override public LegacyUploadVerification verifyLegacyUpload(StorageCredentialExecution execution, FileStorageOperation operation) {
        String key = operation.objectKey();
        require(operation, FileStorageOperation.Action.VERIFY_LEGACY_UPLOAD, key);
        var asset = operation.legacyRead().asset();
        if (asset.sizeBytes() > MAX_STREAM) throw denied();
        return lease(execution, operation).verifyLegacyMinioUpload(closingHandle(operation, handle -> {
            var stat = handle.client.statObject(StatObjectArgs.builder().bucket(target.bucket()).object(key).build());
            String version = stat.versionId();
            if (!LegacyStorageReadPin.nativeVersion(version) || stat.size() != asset.sizeBytes()
                    || !asset.contentType().equals(stat.contentType())) throw new IOException("Immutable predecessor upload required");
            handle.nativeVersion = version;
            var digest = MessageDigest.getInstance("SHA-256");
            try (var stream = handle.open(key)) {
                if (!asset.contentType().equals(stream.headers().get("Content-Type")))
                    throw new IOException("Predecessor upload content type changed");
                byte[] buffer = new byte[8192];
                for (long left = asset.sizeBytes(); left > 0;) {
                    int length = (int) Math.min(left, buffer.length);
                    if (stream.readNBytes(buffer, 0, length) != length) throw new IOException("Predecessor upload size changed");
                    digest.update(buffer, 0, length);
                    left -= length;
                }
                if (stream.read() != -1 || !asset.checksumSha256().equalsIgnoreCase(HexFormat.of().formatHex(digest.digest())))
                    throw new IOException("Predecessor upload bytes differ from saved checksum");
            }
            handle.requireLiveRead();
            return version;
        }));
    }

    public ObjectMetadata getObjectMetadata(StorageCredentialExecution execution, FileStorageOperation operation, String key) {
        if (ClasspathObjectStorageObjects.supports(key)) return ClasspathObjectStorageObjects.getObjectMetadata(key);
        require(operation, FileStorageOperation.Action.STAT, key);
        return use(execution, operation, handle -> {
            var request = StatObjectArgs.builder().bucket(target.bucket()).object(key);
            String expected = operation.legacyRead() == null ? operation.identity().checksumSha256() : null;
            boolean completingCheckedUpload = expected != null && operation.validatedBinding() == null
                    && operation.identity().mode() == Mode.PRESIGNED;
            if (completingCheckedUpload) request.extraHeaders(Map.of("x-amz-checksum-mode", "ENABLED"));
            if (handle.nativeVersion != null) request.versionId(handle.nativeVersion);
            var stat = handle.client.statObject(request.build());
            handle.requireVersion(stat.versionId());
            if (completingCheckedUpload && !nativeChecksum(expected).equals(stat.headers().get(S3_CHECKSUM)))
                throw new IOException("S3 upload checksum unavailable or different");
            String checksum = stat.userMetadata().getFirst(CHECKSUM);
            if (checksum == null) checksum = stat.userMetadata().getFirst("x-amz-meta-" + CHECKSUM);
            return new ObjectMetadata(key, stat.contentType(), stat.size(), handle.servedChecksum(checksum));
        });
    }

    public GetObjectResponse getObject(StorageCredentialExecution execution, FileStorageOperation operation, String key) {
        if (ClasspathObjectStorageObjects.supports(key)) return ClasspathObjectStorageObjects.getObject(key);
        require(operation, FileStorageOperation.Action.READ, key);
        return use(execution, operation, handle -> {
            var request = StatObjectArgs.builder().bucket(target.bucket()).object(key);
            if (handle.nativeVersion != null) request.versionId(handle.nativeVersion);
            var stat = handle.client.statObject(request.build());
            handle.requireVersion(stat.versionId());
            var legacy = operation.legacyRead();
            int expected = legacy == null ? -1 : Math.toIntExact(legacy.asset().sizeBytes());
            if (legacy != null && (stat.size() != expected || expected == Integer.MAX_VALUE))
                throw new IOException("Predecessor object size mismatch");
            try (var stream = handle.open(key)) {
                String checksum = stat.userMetadata().getFirst(CHECKSUM);
                if (checksum == null) checksum = stat.userMetadata().getFirst("x-amz-meta-" + CHECKSUM);
                byte[] bytes = legacy == null ? stream.readAllBytes() : stream.readNBytes(expected + 1);
                if (legacy != null && bytes.length != expected) throw new IOException("Predecessor object size mismatch");
                handle.requireLiveRead();
                return new GetObjectResponse(key, stat.contentType(), stat.size(), handle.servedChecksum(checksum), bytes);
            }
        });
    }

    @Override
    public VerifiedUploadVersion verifyUploadVersion(StorageCredentialExecution execution, FileStorageOperation operation, String key) {
        requireBoundedReader();
        require(operation, FileStorageOperation.Action.VERIFY_UPLOAD_VERSION, key);
        var expected = operation.boundedUploadVerification();
        if (expected == null || operation.identity().mode() != Mode.BOUNDED_PRESIGNED || operation.objectVersion() != null)
            throw denied();
        int size = Math.toIntExact(expected.sizeBytes());
        limit(size, MAX_STREAM);
        return use(execution, operation, handle -> {
            try (var response = handle.read(key, size)) {
                String version = response.header(S3_VERSION);
                String contentType = response.header("Content-Type");
                String range = response.header("Content-Range");
                long contentLength = response.body().contentLength();
                if (version == null || version.isBlank() || "null".equalsIgnoreCase(version)
                        || !expected.contentType().equals(contentType)
                        || contentLength >= 0 && contentLength != size
                        || (response.code() == 206 ? !("bytes 0-" + (size - 1) + "/" + size).equals(range) : range != null))
                    throw new IOException("MinIO upload version or representation mismatch");
                var digest = java.security.MessageDigest.getInstance("SHA-256");
                byte[] buffer = new byte[Math.min(size, 8192)];
                try (var bytes = response.body().byteStream()) {
                    int remaining = size;
                    while (remaining > 0) {
                        handle.requireLiveRead();
                        int read = bytes.read(buffer, 0, Math.min(remaining, buffer.length));
                        if (read < 0) throw new IOException("MinIO upload shorter than declared");
                        digest.update(buffer, 0, read);
                        remaining -= read;
                    }
                    if (bytes.read() != -1) throw new IOException("MinIO upload exceeds declared size");
                    handle.requireLiveRead();
                }
                String actualChecksum = HexFormat.of().formatHex(digest.digest());
                if (!actualChecksum.equals(expected.checksumSha256()))
                    throw new IOException("MinIO upload checksum mismatch");
                return new VerifiedUploadVersion(new ObjectMetadata(key, contentType, (long) size, actualChecksum),
                        version, handle.validity.credentialRevision());
            }
        });
    }

    public GetObjectResponse getObjectBounded(StorageCredentialExecution execution, FileStorageOperation operation, String key, int maxBytes) {
        requireBoundedReader();
        limit(maxBytes, MAX_BUFFER);
        return read(execution, operation, key, maxBytes);
    }

    private GetObjectResponse read(StorageCredentialExecution execution, FileStorageOperation operation, String key, int maxBytes) {
        require(operation, FileStorageOperation.Action.READ, key);
        return use(execution, operation, handle -> {
            try (var response = handle.read(key, maxBytes)) {
                byte[] bytes = response.body().byteStream().readNBytes(maxBytes + 1);
                handle.requireLiveRead();
                if (bytes.length > maxBytes) throw new IOException("storage limit exceeded");
                return new GetObjectResponse(key, response.header("Content-Type"), (long) bytes.length,
                        handle.servedChecksum(response.header("x-amz-meta-" + CHECKSUM)), bytes);
            }
        });
    }

    public InputStream openObjectBounded(StorageCredentialExecution execution, FileStorageOperation operation, String key, int maxBytes) {
        requireBoundedReader();
        limit(maxBytes, MAX_STREAM);
        require(operation, FileStorageOperation.Action.READ, key);
        return admitted(execution, operation, handle -> {
            try {
                Response response = handle.read(key, maxBytes);
                var bounded = new BoundedStorageInputStream(response.body().byteStream(), maxBytes, () -> {
                    handle.close(); response.close();
                });
                return new InputStream() {
                    private final byte[] buffer = new byte[Math.min(8192, maxBytes)];

                    @Override public int read() throws IOException {
                        return readChecked(1) < 0 ? -1 : buffer[0] & 255;
                    }

                    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                        Objects.checkFromIndexSize(offset, length, bytes.length);
                        int count = readChecked(Math.min(length, buffer.length));
                        if (count > 0) System.arraycopy(buffer, 0, bytes, offset, count);
                        return count;
                    }

                    private int readChecked(int length) throws IOException {
                        try {
                            handle.requireLiveRead();
                            int count = bounded.read(buffer, 0, length);
                            // OkHttp may deliver buffered data or finish a read across the deadline.
                            handle.requireLiveRead();
                            if (count < 0) close();
                            return count;
                        } catch (IOException failure) { close(); throw failure; }
                    }

                    @Override public void close() throws IOException { bounded.close(); }
                };
            } catch (Exception failure) { handle.close(); throw failed(); }
        });
    }

    public PresignedUploadResponse createPresignedUpload(StorageCredentialExecution execution, FileStorageOperation operation,
            PresignedUploadRequest request) {
        require(operation, FileStorageOperation.Action.SIGN_UPLOAD, request.objectKey());
        var id = operation.identity();
        if (!Objects.equals(id.fileCode(), request.fileCode()) || !Objects.equals(id.sizeBytes(), request.sizeBytes())
                || !Objects.equals(id.checksumSha256(), request.checksumSha256()) || !Objects.equals(operation.uploadContentType(), request.contentType()))
            throw denied();
        Instant ownerExpiry = operation.signingPermit() == null ? id.presignExpiresAt() : operation.signingPermit().expiresAt();
        if (ownerExpiry == null) throw denied();
        Map<String, String> headers = id.checksumSha256() == null ? Map.of("Content-Type", request.contentType())
                : Map.of("Content-Type", request.contentType(), "x-amz-meta-" + CHECKSUM, id.checksumSha256(),
                        S3_CHECKSUM, nativeChecksum(id.checksumSha256()));
        return use(execution, operation, handle -> {
            var signed = handle.sign(request.objectKey(), Method.PUT, earlier(request.expiresAt(), ownerExpiry), target.region(), headers);
            return new PresignedUploadResponse(signed.url(), "PUT", headers, signed.expiresAt());
        });
    }

    public PresignedAccessResponse createPresignedAccess(StorageCredentialExecution execution, FileStorageOperation operation,
            PresignedAccessRequest request) {
        require(operation, FileStorageOperation.Action.SIGN_ACCESS, request.objectKey());
        return use(execution, operation, handle -> {
            var signed = handle.sign(request.objectKey(), Method.GET, request.expiresAt(), target.region(), Map.of());
            return new PresignedAccessResponse(signed.url(), "GET", Map.of(), signed.expiresAt());
        });
    }

    public void deleteObject(StorageCredentialExecution execution, FileStorageOperation operation, String key) {
        require(operation, FileStorageOperation.Action.DELETE, key);
        String version = operation.objectVersion();
        if (version != null && !LegacyStorageReadPin.nativeVersion(version)) throw denied();
        use(execution, operation, handle -> {
            var request = RemoveObjectArgs.builder().bucket(target.bucket()).object(key);
            if (version != null) request.versionId(version);
            handle.client.removeObject(request.build());
            return null;
        });
    }

    private <T> T use(StorageCredentialExecution execution, FileStorageOperation operation, Use<T> action) {
        return lease(execution, operation).withAws(closingHandle(operation, action));
    }

    private <T> StorageManagedCredentialPort.AwsUse<T> closingHandle(FileStorageOperation operation, Use<T> action) {
        return awsUse(operation, handle -> {
            try (handle) { return action.run(handle); }
            catch (Exception unavailable) { throw failed(); }
        });
    }

    private <T> T admitted(StorageCredentialExecution execution, FileStorageOperation operation, Use<T> action) {
        return lease(execution, operation).withAws(awsUse(operation, action));
    }

    private StorageManagedCredentialPort.Lease lease(StorageCredentialExecution execution, FileStorageOperation operation) {
        if (closed.get()) throw denied();
        var lease = credentials.authorize(execution, operation, target);
        Objects.requireNonNull(lease.generation());
        return lease;
    }

    private <T> StorageManagedCredentialPort.AwsUse<T> awsUse(FileStorageOperation operation, Use<T> action) {
        return (key, secret, token, validity) -> {
            if (closed.get() || !validity.useDeadline().isAfter(clock.instant())
                    || !validity.grantExpiresAt().isAfter(clock.instant())) throw denied();
            Handle handle = null;
            try {
                handle = new Handle(key, secret, token, validity, operation);
                handle.startDeadline();
                if (closed.get()) { handle.close(); throw denied(); }
                return action.run(handle);
            } catch (Exception unavailable) {
                if (handle != null) handle.close();
                throw failed();
            }
        };
    }

    private void requireBoundedReader() {
        if (target.boundedReadRegion() == null) throw denied();
    }

    private void require(FileStorageOperation operation, FileStorageOperation.Action action, String key) {
        if (operation == null || operation.action() != action || !target.equals(operation.target())
                || !target.revisionId().equals(operation.targetRevisionId()) || !operation.objectKey().equals(key)
                || legacyReads != (operation.legacyRead() != null) || ClasspathObjectStorageObjects.supports(key)) throw denied();
        if (legacyReads) {
            String originalPath = "/" + Utils.encode(target.bucket()) + "/" + Utils.encodePath(key);
            if (!originalPath.equals(operation.legacyRead().pin().nativeObjectPath())) throw denied();
        }
    }

    /** Shutdown retires admission immediately; already started calls drain only until their fixed deadline. */
    @Override public synchronized void close() {
        if (closed.compareAndSet(false, true) && resolverUsers == 0) dns.close();
    }

    private synchronized void retainResolver() {
        if (closed.get()) throw denied();
        resolverUsers++;
    }

    private synchronized void releaseResolver() {
        if (--resolverUsers == 0 && closed.get()) dns.close();
    }

    private interface Use<T> { T run(Handle handle) throws Exception; }
    private record Signed(URI url, Instant expiresAt) { }
    private record WireStep(String method, String query) { }

    private static String nativeChecksum(String hex) {
        return Base64.getEncoder().encodeToString(HexFormat.of().parseHex(hex));
    }

    private final class Handle implements AutoCloseable {
        private final StorageManagedCredentialPort.Validity validity;
        private final Instant drainDeadline;
        private final long drainDeadlineNanos;
        private final String path;
        private final FileStorageOperation operation;
        private final AtomicBoolean ended = new AtomicBoolean();
        private final Set<Call> calls = ConcurrentHashMap.newKeySet();
        private final Set<WireStep> dispatched = ConcurrentHashMap.newKeySet();
        private final OkHttpClient sdkHttp;
        private final OkHttpClient nativeReads;
        private volatile String nativeVersion;
        private MinioClient client;
        private MinioClient nativeReadSigner;
        private ScheduledFuture<?> expiry;
        private boolean resolverRetained;

        Handle(String key, char[] secret, char[] token, StorageManagedCredentialPort.Validity validity, FileStorageOperation operation) {
            this.validity = validity;
            this.operation = operation;
            this.nativeVersion = legacyReads ? operation.legacyRead().asset().objectVersion() : operation.objectVersion();
            long nowNanos = System.nanoTime();
            Instant now = clock.instant();
            this.drainDeadline = earlier(validity.useDeadline(), now.plusSeconds(30));
            this.drainDeadlineNanos = nowNanos + Duration.between(now, drainDeadline).toNanos();
            this.path = legacyReads ? operation.legacyRead().pin().nativeObjectPath()
                    : "/" + encode(target.bucket()) + "/" + encode(operation.objectKey());
            this.sdkHttp = transport();
            this.nativeReads = transport();
            try {
                var provider = new StaticProvider(key, new String(secret), token == null ? null : new String(token));
                client = MinioClient.builder().endpoint(target.endpoint()).region(target.region())
                        .credentialsProvider(provider).httpClient(sdkHttp, true).build();
                client.disableVirtualStyleEndpoint();
                // MinIO rejects a request region different from its client's pinned region.
                // A separate local signer preserves the independent native-read identity.
                if (target.boundedReadRegion() != null) {
                    nativeReadSigner = MinioClient.builder().endpoint(target.endpoint()).region(target.boundedReadRegion())
                            .credentialsProvider(provider).httpClient(nativeReads, true).build();
                    nativeReadSigner.disableVirtualStyleEndpoint();
                }
            } catch (RuntimeException failure) { close(); throw failure; }
        }

        void startDeadline() {
            retainResolver();
            resolverRetained = true;
            expiry = scheduler.schedule(this::close, drainDeadline);
            if (ended.get() && expiry != null) expiry.cancel(false);
        }

        private OkHttpClient transport() {
            var builder = new OkHttpClient.Builder().dns(dns).proxy(Proxy.NO_PROXY)
                    .connectionPool(new okhttp3.ConnectionPool(0, 1, TimeUnit.SECONDS))
                    .connectTimeout(Duration.ofSeconds(2)).readTimeout(Duration.ofSeconds(5))
                    .writeTimeout(Duration.ofSeconds(5)).callTimeout(Duration.ofSeconds(30))
                    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                    .addNetworkInterceptor(chain -> {
                        if (expired()) {
                            chain.call().cancel(); throw new IOException("storage generation ended");
                        }
                        URI wireUrl = chain.request().url().uri();
                        verifyUrl(wireUrl);
                        var version = nativeVersion;
                        if (version != null && !List.of(version).equals(chain.request().url().queryParameterValues("versionId")))
                            throw new IOException("Exact predecessor native version required");
                        if (loopbackHostname && (chain.connection() == null || !chain.connection().socket().getInetAddress().isLoopbackAddress()))
                            throw new IOException("storage loopback peer required");
                        // The SDK also retries embedded multipart completion errors, beyond HTTP retry settings.
                        // Distinct upload/part/complete/abort protocol steps remain allowed; a step is never replayed.
                        String query = wireUrl.getRawQuery() == null ? "" : String.join("&",
                                java.util.Arrays.stream(wireUrl.getRawQuery().split("&")).sorted().toList());
                        if (!dispatched.add(new WireStep(chain.request().method(), query)))
                            throw new IOException("storage step replay refused");
                        operation.requireNativeWriteHandoff();
                        Response response = chain.proceed(chain.request());
                        // OkHttp's 503 + Retry-After: 0 follow-up is independent of retryOnConnectionFailure.
                        // Reject at the network boundary, before follow-up or SDK retry logic can replay it.
                        if (response.code() >= 300 && response.code() < 400 || response.code() == 408
                                || response.code() == 421 || response.code() == 503) {
                            response.close(); throw new IOException("storage follow-up refused");
                        }
                        return response;
                    });
            return new OkHttpClient(builder) {
                @Override public Call newCall(Request request) {
                    Call call = super.newCall(request);
                    // Set the absolute limit before either SDK enqueue or direct execute starts.
                    call.timeout().deadlineNanoTime(drainDeadlineNanos);
                    calls.add(call);
                    if (expired()) {
                        call.cancel();
                        calls.remove(call);
                    }
                    return call;
                }
            };
        }

        private boolean expired() {
            return ended.get() || drainDeadlineNanos - System.nanoTime() <= 0 || !drainDeadline.isAfter(clock.instant());
        }

        private void requireLiveRead() throws IOException {
            if (expired()) throw new IOException("Storage stream deadline reached");
        }

        private void verifyUrl(URI url) throws IOException {
            if (!endpoint.getScheme().equals(url.getScheme()) || !endpoint.getHost().equalsIgnoreCase(url.getHost())
                    || port(endpoint) != port(url) || !path.equals(url.getRawPath())) throw new IOException("storage target mismatch");
        }

        Signed sign(String key, Method method, Instant requested, String region, Map<String, String> headers) throws Exception {
            if (ended.get() || !validity.useDeadline().isAfter(clock.instant())) throw denied();
            Instant now = clock.instant();
            Instant until = earlier(earlier(requested, validity.grantExpiresAt()), now.plusSeconds(7 * 24 * 3600)).truncatedTo(ChronoUnit.SECONDS);
            long seconds = Duration.between(now, until).getSeconds();
            if (seconds < 1) throw denied();
            var request = GetPresignedObjectUrlArgs.builder().bucket(target.bucket()).object(key)
                    .region(region).method(method).extraHeaders(headers).expiry(Math.toIntExact(seconds));
            if (method == Method.GET && nativeVersion != null) request.versionId(nativeVersion);
            String value = (region.equals(target.boundedReadRegion()) ? nativeReadSigner : client).getPresignedObjectUrl(request.build());
            URI url = URI.create(value);
            verifyUrl(url);
            String signedDate = java.util.Arrays.stream(url.getRawQuery().split("&"))
                    .filter(part -> part.startsWith("X-Amz-Date=")).map(part -> part.substring("X-Amz-Date=".length()))
                    .findFirst().orElseThrow(() -> new IOException("storage signature timestamp missing"));
            Instant actualExpiry = java.time.LocalDateTime.parse(signedDate,
                    java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'"))
                    .toInstant(java.time.ZoneOffset.UTC).plusSeconds(seconds);
            if (actualExpiry.isAfter(until) || !actualExpiry.isAfter(clock.instant())
                    || !validity.useDeadline().isAfter(clock.instant())) throw denied();
            return new Signed(url, actualExpiry);
        }

        private io.minio.GetObjectResponse open(String key) throws Exception {
            var request = GetObjectArgs.builder().bucket(target.bucket()).object(key);
            if (nativeVersion != null) request.versionId(nativeVersion);
            var stream = client.getObject(request.build());
            try {
                requireVersion(stream.headers().get(S3_VERSION));
                return stream;
            } catch (IOException mismatch) {
                stream.close();
                throw mismatch;
            }
        }

        private String servedChecksum(String userMetadata) {
            return legacyReads && nativeVersion != null ? operation.legacyRead().asset().checksumSha256() : userMetadata;
        }

        private void requireVersion(String actual) throws IOException {
            if (nativeVersion != null && !nativeVersion.equals(actual))
                throw new IOException("Predecessor response version differs");
        }

        Response read(String key, int maxBytes) throws Exception {
            var signed = sign(key, Method.GET, validity.useDeadline(), target.boundedReadRegion(), Map.of());
            var call = nativeReads.newCall(new Request.Builder().url(signed.url().toString()).header("Range", "bytes=0-" + maxBytes).build());
            Response response = call.execute();
            if (expired() || (response.code() != 200 && response.code() != 206) || response.body() == null
                    || nativeVersion != null && !nativeVersion.equals(response.header(S3_VERSION))) {
                response.close(); throw new IOException("storage read refused");
            }
            return response;
        }

        @Override public synchronized void close() {
            if (!ended.compareAndSet(false, true)) return;
            if (expiry != null) expiry.cancel(false);
            // Synchronous calls leave OkHttp's dispatcher after response headers, before body drain.
            // Keep the actual calls so a forgotten stream is physically aborted at the deadline.
            calls.forEach(Call::cancel); calls.clear(); dispatched.clear();
            sdkHttp.dispatcher().cancelAll(); nativeReads.dispatcher().cancelAll();
            if (client != null) {
                try { client.close(); } catch (Exception ignored) { /* Never retain signed request details. */ }
                client = null;
            }
            if (nativeReadSigner != null) {
                try { nativeReadSigner.close(); } catch (Exception ignored) { /* Redacted close. */ }
                nativeReadSigner = null;
            }
            try {
                closeHttp(sdkHttp);
                closeHttp(nativeReads);
            } finally {
                if (resolverRetained) releaseResolver();
            }
        }
    }

    private static void closeHttp(OkHttpClient client) {
        client.connectionPool().evictAll(); client.dispatcher().executorService().shutdown();
    }
    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20").replace("%2F", "/")
                .replace("%7E", "~").replace("*", "%2A");
    }
    private static int port(URI url) { return url.getPort() < 0 ? (url.getScheme().equals("https") ? 443 : 80) : url.getPort(); }
    private static Instant earlier(Instant first, Instant second) { return first.isBefore(second) ? first : second; }
    private static void limit(int value, int maximum) { if (value < 1 || value > maximum) throw new IllegalArgumentException("invalid storage read limit"); }
    private static FileStorageException denied() { return new FileStorageException("managed MinIO operation denied", null); }
    private static FileStorageException failed() { return new FileStorageException("managed MinIO operation failed", null); }
}
