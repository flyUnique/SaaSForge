package io.saasforge.file.adapter.storage.tencent;

import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.Headers;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.auth.BasicSessionCredentials;
import com.qcloud.cos.auth.COSCredentials;
import com.qcloud.cos.auth.COSSigner;
import com.qcloud.cos.endpoint.UserSpecifiedEndpointBuilder;
import com.qcloud.cos.http.CosHttpRequest;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.http.HttpProtocol;
import com.qcloud.cos.internal.BucketNameUtils;
import com.qcloud.cos.internal.MD5DigestCalculatingInputStream;
import com.qcloud.cos.internal.SkipMd5CheckStrategy;
import com.qcloud.cos.model.CannedAccessControlList;
import com.qcloud.cos.model.GeneratePresignedUrlRequest;
import com.qcloud.cos.region.Region;
import com.qcloud.cos.utils.BinaryUtils;
import com.qcloud.cos.utils.Md5Utils;
import com.qcloud.cos.utils.StringUtils;
import com.qcloud.cos.utils.UrlEncoderUtils;
import io.saasforge.file.adapter.storage.BoundedStorageDns;
import io.saasforge.file.adapter.storage.BoundedStorageInputStream;
import io.saasforge.file.adapter.storage.ClasspathObjectStorageObjects;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.adapter.storage.ManagedNativeObjectStorage;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.FileStorageOperation.Action;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.file.port.VerifiedUploadVersion;
import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.Buffer;
import okio.BufferedSink;
import okio.HashingSource;
import okio.Okio;
import org.apache.commons.codec.DecoderException;

import java.io.IOException;
import java.io.InputStream;
import java.net.Proxy;
import java.net.URI;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** Native COS capability for one registered target revision. Every operation re-enters the vault. */
public final class ManagedTencentCosObjectStorage implements ManagedNativeObjectStorage {

    private static final String CONTENT_TYPE = "Content-Type";
    private static final String CHECKSUM = "x-cos-meta-checksum-sha256";
    private static final String VERSION_HEADER = "x-cos-version-id";
    private static final String VERSION_QUERY = "versionId";
    private static final String ACL = "x-cos-acl";
    private static final String PRIVATE = CannedAccessControlList.Private.toString();
    private static final int MAX_BUFFER = 16 * 1024 * 1024;
    private static final int MAX_STREAM = 128 * 1024 * 1024;
    private static final Duration MAX_CALL = Duration.ofSeconds(30);
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes 0-([0-9]{1,10})/([0-9]{1,19}|\\*)");

    // The resolver's eight slots are shared by all managed COS revisions and operations.
    // Its virtual-thread executor owns no idle worker, and the native resolver can ignore interrupts.
    private static final BoundedStorageDns DNS = new BoundedStorageDns();

    private final Target target;
    private final URI endpoint;
    private final HttpUrl origin;
    private final UserSpecifiedEndpointBuilder sdkEndpoint;
    private final StorageManagedCredentialPort credentials;
    private final Clock clock;
    private final OkHttpClient http;
    private final AtomicBoolean closed = new AtomicBoolean();

    public ManagedTencentCosObjectStorage(Target target, StorageManagedCredentialPort credentials, Clock clock) {
        this(target, credentials, clock, new OkHttpClient.Builder().dns(DNS));
    }

    ManagedTencentCosObjectStorage(Target target, StorageManagedCredentialPort credentials, Clock clock,
            OkHttpClient.Builder transport) {
        this.target = Objects.requireNonNull(target);
        this.credentials = Objects.requireNonNull(credentials);
        this.clock = Objects.requireNonNull(clock);
        this.endpoint = URI.create(target.endpoint());
        if (!"COS".equals(target.provider()) || !"https".equals(endpoint.getScheme())
                || endpoint.getPort() == 0 || endpoint.getPort() > 65535 || endpoint.getHost().endsWith(".")
                || !(endpoint.getRawPath().isEmpty() || "/".equals(endpoint.getRawPath()))
                || !target.region().matches("[a-z0-9-]{1,64}")) {
            throw new IllegalArgumentException("exact HTTPS COS origin required");
        }
        BucketNameUtils.validateBucketName(target.bucket());
        this.origin = HttpUrl.get(endpoint.toString());
        this.sdkEndpoint = new UserSpecifiedEndpointBuilder(endpoint.getRawAuthority(), endpoint.getRawAuthority());
        this.http = transport.proxy(Proxy.NO_PROXY)
                .protocols(List.of(Protocol.HTTP_1_1))
                .connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS))
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(Duration.ofSeconds(2))
                .readTimeout(Duration.ofSeconds(5))
                .addNetworkInterceptor(chain -> {
                    var request = chain.request();
                    var dispatch = request.tag(Dispatch.class);
                    if (dispatch == null || !request.url().equals(dispatch.url)
                            || !request.method().equals(dispatch.method)
                            || !endpoint.getRawAuthority().equals(request.header("Host"))
                            || !dispatch.expiresAt.isAfter(this.clock.instant())
                            || System.nanoTime() - dispatch.deadline >= 0
                            || !dispatch.started.compareAndSet(false, true) || closed.get()) {
                        throw new IOException("COS request denied");
                    }
                    dispatch.operation().requireNativeWriteHandoff();
                    return chain.proceed(request);
                })
                .build();
    }

    /** Effective endpoint of the predecessor SDK configuration, derived independently of any generic endpoint. */
    public static URI legacyRegionalEndpoint(String bucket, String region) {
        BucketNameUtils.validateBucketName(bucket);
        var config = new ClientConfig(new Region(region));
        return URI.create("https://" + config.getEndpointBuilder().buildGeneralApiEndpoint(bucket));
    }

    public void putObject(StorageCredentialExecution execution, FileStorageOperation operation, PutObjectRequest request) {
        var url = require(operation, Action.WRITE, request.objectKey());
        requireUploadIdentity(operation, request.fileCode(), request.contentType(), request.sizeBytes(), request.checksumSha256());
        use(execution, operation, material -> {
            var headers = uploadHeaders(request.contentType(), request.checksumSha256());
            headers.put("Content-Length", request.sizeBytes().toString());
            var input = new MD5DigestCalculatingInputStream(request.inputStream());
            try (var exchange = exchange(material, HttpMethodName.PUT, url, headers, uploadBody(request, input))) {
                requireStatus(exchange.response(), 200);
                verifyEtag(exchange.response(), true, input::getMd5Digest);
            }
            return null;
        });
    }

    public ObjectMetadata getObjectMetadata(StorageCredentialExecution execution, FileStorageOperation operation, String key) {
        if (ClasspathObjectStorageObjects.supports(key)) return ClasspathObjectStorageObjects.getObjectMetadata(key);
        var url = require(operation, Action.STAT, key);
        return use(execution, operation, material -> {
            try (var exchange = exchange(material, HttpMethodName.HEAD, url, Map.of(), null)) {
                var response = exchange.response();
                requireStatus(response, 200);
                requireResponseVersion(response, operation.objectVersion());
                return new ObjectMetadata(key, response.header(CONTENT_TYPE),
                        Long.parseLong(response.header("Content-Length", "0")), response.header(CHECKSUM));
            }
        });
    }

    @Override
    public VerifiedUploadVersion verifyUploadVersion(StorageCredentialExecution execution, FileStorageOperation operation, String key) {
        var url = require(operation, Action.VERIFY_UPLOAD_VERSION, key);
        if (operation.identity().mode() != Mode.PRESIGNED || operation.objectVersion() != null) throw denied();
        return use(execution, operation, material -> {
            // COS PUT has no native SHA-256 check. Hash the complete representation that names this version.
            try (var exchange = exchange(material, HttpMethodName.GET, url, Map.of(), null)) {
                var response = exchange.response();
                requireStatus(response, 200);
                String version = immutableVersion(response);
                long expected = operation.identity().sizeBytes();
                String contentType = response.header(CONTENT_TYPE);
                long contentLength = response.body().contentLength();
                if (!operation.identity().contentType().equals(contentType)
                        || response.header("Content-Range") != null
                        || (contentLength >= 0 && contentLength != expected)) {
                    throw new IOException("COS upload representation does not match its declaration");
                }
                var hashing = HashingSource.sha256(response.body().source());
                var buffer = new Buffer();
                long remaining = expected;
                while (remaining > 0) {
                    long read = hashing.read(buffer, Math.min(remaining, 8192));
                    if (read < 0) throw new IOException("COS upload is shorter than declared");
                    remaining -= read;
                    buffer.clear();
                }
                if (hashing.read(buffer, 1) != -1) throw new IOException("COS upload is longer than declared");
                requireReadDeadline(clock, material.useUntil(), material.deadline());
                return new VerifiedUploadVersion(new ObjectMetadata(key, contentType, expected, hashing.hash().hex()), version);
            }
        });
    }

    public GetObjectResponse getObject(StorageCredentialExecution execution, FileStorageOperation operation, String key) {
        if (ClasspathObjectStorageObjects.supports(key)) return ClasspathObjectStorageObjects.getObject(key);
        var url = require(operation, Action.READ, key);
        return use(execution, operation, material -> {
            try (var exchange = exchange(material, HttpMethodName.GET, url, Map.of(), null)) {
                var response = exchange.response();
                requireStatus(response, 200);
                requireResponseVersion(response, operation.objectVersion());
                var body = response.body();
                var legacy = operation.legacyRead();
                int expected = legacy == null ? -1 : Math.toIntExact(legacy.asset().sizeBytes());
                if (legacy != null && (expected == Integer.MAX_VALUE || body.contentLength() >= 0 && body.contentLength() != expected))
                    throw new IOException("Predecessor object size mismatch");
                var bytes = legacy == null ? body.byteStream().readAllBytes() : body.byteStream().readNBytes(expected + 1);
                if (legacy != null && bytes.length != expected) throw new IOException("Predecessor object size mismatch");
                verifyEtag(response, false, () -> Md5Utils.computeMD5Hash(bytes));
                requireReadDeadline(clock, material.useUntil(), material.deadline());
                long size = body.contentLength() < 0 ? bytes.length : body.contentLength();
                return new GetObjectResponse(key, response.header(CONTENT_TYPE), size, response.header(CHECKSUM), bytes);
            }
        });
    }

    public GetObjectResponse getObjectBounded(StorageCredentialExecution execution, FileStorageOperation operation,
            String key, int maxBytes) {
        requireLimit(maxBytes, MAX_BUFFER);
        var url = require(operation, Action.READ, key);
        return use(execution, operation, material -> {
            try (var exchange = range(material, url, maxBytes)) {
                var response = exchange.response();
                var bytes = response.body().byteStream().readNBytes(maxBytes + 1);
                requireReadDeadline(clock, material.useUntil(), material.deadline());
                if (bytes.length > maxBytes) throw new IOException("COS object exceeds read limit");
                return new GetObjectResponse(key, response.header(CONTENT_TYPE), (long) bytes.length, response.header(CHECKSUM), bytes);
            }
        });
    }

    public InputStream openObjectBounded(StorageCredentialExecution execution, FileStorageOperation operation,
            String key, int maxBytes) {
        requireLimit(maxBytes, MAX_STREAM);
        var url = require(operation, Action.READ, key);
        return use(execution, operation, material -> {
            var exchange = range(material, url, maxBytes);
            var bounded = new BoundedStorageInputStream(exchange.response().body().byteStream(), maxBytes, exchange::close);
            return new CosStream(bounded, clock, material.useUntil(), material.deadline());
        });
    }

    public PresignedUploadResponse createPresignedUpload(StorageCredentialExecution execution, FileStorageOperation operation,
            PresignedUploadRequest request) {
        var url = require(operation, Action.SIGN_UPLOAD, request.objectKey());
        requireUploadIdentity(operation, request.fileCode(), request.contentType(), request.sizeBytes(), request.checksumSha256());
        Instant originalExpiry = operation.identity().presignExpiresAt();
        if (originalExpiry == null) throw denied();
        Instant ownerExpiry = operation.signingPermit() == null ? originalExpiry
                : earlier(originalExpiry, operation.signingPermit().expiresAt());
        return use(execution, operation, material -> {
            var headers = uploadHeaders(request.contentType(), request.checksumSha256());
            var signed = presign(material, url, request.objectKey(), HttpMethodName.PUT,
                    earlier(request.expiresAt(), ownerExpiry), headers);
            return new PresignedUploadResponse(signed.url(), "PUT", Map.copyOf(headers), signed.expiry());
        });
    }

    public PresignedAccessResponse createPresignedAccess(StorageCredentialExecution execution, FileStorageOperation operation,
            PresignedAccessRequest request) {
        var url = require(operation, Action.SIGN_ACCESS, request.objectKey());
        if (!operation.identity().fileCode().equals(request.fileCode())) throw denied();
        return use(execution, operation, material -> {
            var signed = presign(material, url, request.objectKey(), HttpMethodName.GET, request.expiresAt(), Map.of());
            return new PresignedAccessResponse(signed.url(), "GET", Map.of(), signed.expiry());
        });
    }

    public void deleteObject(StorageCredentialExecution execution, FileStorageOperation operation, String key) {
        var url = require(operation, Action.DELETE, key);
        use(execution, operation, material -> {
            try (var exchange = exchange(material, HttpMethodName.DELETE, url, Map.of(), null)) {
                if (exchange.response().code() != 204) requireStatus(exchange.response(), 200);
                requireResponseVersion(exchange.response(), operation.objectVersion());
            }
            return null;
        });
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) http.connectionPool().evictAll();
    }

    private HttpUrl require(FileStorageOperation operation, Action action, String key) {
        if (operation == null || operation.action() != action || !target.equals(operation.target())
                || !target.revisionId().equals(operation.targetRevisionId())
                || !Objects.equals(key, operation.objectKey()) || key.startsWith("/")
                || ClasspathObjectStorageObjects.supports(key)) {
            throw denied();
        }
        String rawPath = UrlEncoderUtils.encodeUrlPath("/" + key);
        if (operation.legacyRead() != null && !rawPath.equals(operation.legacyRead().pin().nativeObjectPath())) throw denied();
        HttpUrl url = origin.newBuilder().encodedPath(rawPath).build();
        // OkHttp normalizes dot segments. Never let that change the authorized key.
        if (!url.encodedPath().equals(rawPath) || !url.uri().getPath().equals("/" + key)) throw denied();
        if (operation.objectVersion() == null) return url;
        if (action == Action.WRITE || action == Action.SIGN_UPLOAD || action == Action.VERIFY_UPLOAD_VERSION) throw denied();
        return url.newBuilder().addQueryParameter(VERSION_QUERY, operation.objectVersion()).build();
    }

    private static void requireUploadIdentity(FileStorageOperation operation, String code, String contentType,
            Long size, String checksum) {
        var identity = operation.identity();
        if (!Objects.equals(identity.fileCode(), code) || !Objects.equals(operation.uploadContentType(), contentType)
                || !Objects.equals(identity.sizeBytes(), size) || !Objects.equals(identity.checksumSha256(), checksum)) {
            throw denied();
        }
    }

    private <T> T use(StorageCredentialExecution execution, FileStorageOperation operation, CosUse<T> action) {
        if (closed.get()) throw denied();
        var lease = credentials.authorize(execution, operation, target);
        Objects.requireNonNull(lease.generation());
        return lease.withTencent((id, secret, token, validity) -> {
            Instant now = clock.instant();
            Instant useUntil = earlier(earlier(validity.useDeadline(), validity.grantExpiresAt()), now.plus(MAX_CALL));
            if (closed.get() || !useUntil.isAfter(now)) throw denied();
            long deadline = System.nanoTime() + Duration.between(now, useUntil).toNanos();
            try {
                COSCredentials sdk = token == null ? new BasicCOSCredentials(id, new String(secret))
                        : new BasicSessionCredentials(id, new String(secret), new String(token));
                return action.run(new Material(sdk, useUntil, validity.grantExpiresAt(), deadline, operation));
            } catch (IOException | RuntimeException unavailable) {
                // The supplier response, request and credential may all appear in SDK exception text.
                throw new FileStorageException("managed Tencent COS operation failed", null);
            }
        });
    }

    private Exchange exchange(Material material, HttpMethodName method, HttpUrl url, Map<String, String> headers,
            RequestBody body) throws IOException {
        var signing = new CosHttpRequest<>(new GeneratePresignedUrlRequest(target.bucket(), url.uri().getPath(), method));
        signing.setHttpMethod(method);
        signing.setResourcePath(url.uri().getPath());
        signing.addHeader("Host", sdkEndpoint.buildGeneralApiEndpoint(target.bucket()));
        headers.forEach(signing::addHeader);
        String version = url.queryParameter(VERSION_QUERY);
        if (version != null) signing.addParameter(VERSION_QUERY, version);
        Instant expiresAt = material.useUntil().truncatedTo(ChronoUnit.SECONDS);
        if (!expiresAt.isAfter(clock.instant())) throw denied();
        new COSSigner().sign(signing, material.sdk(), Date.from(expiresAt));

        // COS SDK 5.6.271's maxErrorRetry only controls its own loop. Apache can replay DELETE
        // after response loss, and the SDK cancels its timeout after headers. Use its official signer
        // with a single admitted HTTPS exchange whose deadline includes consumption of the body.
        var dispatch = new Dispatch(url, method.name(), expiresAt, material.deadline(), new AtomicBoolean(), material.operation());
        var builder = new Request.Builder().url(url).method(method.name(), body).tag(Dispatch.class, dispatch);
        signing.getHeaders().forEach(builder::header);
        // Retain the object representation and never follow HTTP protocol retries on another connection.
        builder.header("Accept-Encoding", "identity").header("Connection", "close");
        Call call = http.newCall(builder.build());
        call.timeout().deadlineNanoTime(material.deadline());
        return new Exchange(call, call.execute());
    }

    private Exchange range(Material material, HttpUrl url, int maxBytes) throws IOException {
        var exchange = exchange(material, HttpMethodName.GET, url, Map.of("Range", "bytes=0-" + maxBytes), null);
        int status = exchange.response().code();
        if ((status == 200 || status == 206 && validContentRange(exchange.response(), maxBytes))
                && responseVersionMatches(exchange.response(), material.operation().objectVersion())) {
            return exchange;
        }
        exchange.close();
        throw new IOException("COS range refused");
    }

    private static String immutableVersion(Response response) throws IOException {
        var versions = response.headers(VERSION_HEADER);
        if (versions.size() != 1) throw new IOException("COS immutable version required");
        String version = versions.getFirst();
        if (version.isEmpty() || version.length() > 160 || "null".equalsIgnoreCase(version)
                || version.chars().anyMatch(character -> character <= ' ' || character >= 127 || character == '"' || character == ',')) {
            throw new IOException("COS immutable version required");
        }
        return version;
    }

    private static boolean responseVersionMatches(Response response, String version) {
        return version == null || response.headers(VERSION_HEADER).equals(List.of(version));
    }

    private static void requireResponseVersion(Response response, String version) throws IOException {
        if (!responseVersionMatches(response, version)) throw new IOException("COS returned a different object version");
    }

    private static boolean validContentRange(Response response, int maxBytes) {
        var range = CONTENT_RANGE.matcher(response.header("Content-Range", ""));
        if (!range.matches()) return false;
        long end = Long.parseLong(range.group(1));
        long length = response.body().contentLength();
        if (end > maxBytes || length >= 0 && length != end + 1) return false;
        try {
            return "*".equals(range.group(2)) || Long.parseLong(range.group(2)) > end;
        } catch (NumberFormatException malformed) {
            return false;
        }
    }

    private static void verifyEtag(Response response, boolean upload, Supplier<byte[]> digest) throws IOException {
        var metadata = new com.qcloud.cos.model.ObjectMetadata();
        metadata.setETag(StringUtils.removeQuotes(response.header(Headers.ETAG)));
        metadata.setSSECustomerAlgorithm(response.header(Headers.SERVER_SIDE_ENCRYPTION_CUSTOMER_ALGORITHM));
        metadata.setSSECustomerKeyMd5(response.header(Headers.SERVER_SIDE_ENCRYPTION_CUSTOMER_KEY_MD5));
        var skips = SkipMd5CheckStrategy.INSTANCE;
        if (upload ? skips.skipClientSideValidationPerPutResponse(metadata) : skips.skipClientSideValidationPerGetResponse(metadata)) {
            return;
        }

        byte[] expected;
        try {
            expected = BinaryUtils.fromHex(metadata.getETag());
        } catch (DecoderException malformed) {
            // The pinned SDK rejects an ordinary malformed PUT ETag but skips an undecodable GET ETag.
            if (upload) throw new IOException("COS upload ETag is invalid");
            return;
        }
        if (!MessageDigest.isEqual(expected, digest.get())) throw new IOException("COS body checksum mismatch");
    }

    private Signed presign(Material material, HttpUrl url, String key, HttpMethodName method, Instant requested,
            Map<String, String> headers) throws IOException {
        Instant expiresAt = earlier(requested, material.grantUntil()).truncatedTo(ChronoUnit.SECONDS);
        if (Duration.between(clock.instant(), expiresAt).compareTo(Duration.ofSeconds(1)) < 0) throw denied();
        var config = new ClientConfig(new Region(target.region()));
        config.setHttpProtocol(HttpProtocol.https);
        config.setEndpointBuilder(sdkEndpoint);
        config.setRedirectsEnabled(false);
        config.setChangeEndpointRetry(false);
        config.setMaxErrorRetry(0);
        config.setPrintShutdownStackTrace(false);
        var sdk = new COSClient(material.sdk(), config);
        try {
            var request = new GeneratePresignedUrlRequest(target.bucket(), key, method);
            request.setExpiration(Date.from(expiresAt));
            String version = url.queryParameter(VERSION_QUERY);
            if (version != null) request.setVersionId(version);
            headers.forEach(request::putCustomRequestHeader);
            URI signed = URI.create(sdk.generatePresignedUrl(request, true).toExternalForm());
            if (closed.get() || !endpoint.getScheme().equals(signed.getScheme())
                    || !endpoint.getRawAuthority().equals(signed.getRawAuthority())
                    || !url.encodedPath().equals(signed.getRawPath())
                    || (version != null && !HttpUrl.get(signed.toString()).queryParameterValues(VERSION_QUERY).equals(List.of(version)))
                    || !material.useUntil().isAfter(clock.instant()) || !expiresAt.isAfter(clock.instant())
                    || System.nanoTime() - material.deadline() >= 0) {
                throw new IOException("COS signed target refused");
            }
            return new Signed(signed, expiresAt);
        } finally {
            sdk.shutdown();
        }
    }

    private static Map<String, String> uploadHeaders(String contentType, String checksum) {
        var headers = new LinkedHashMap<String, String>();
        headers.put(CONTENT_TYPE, contentType);
        headers.put(ACL, PRIVATE);
        if (checksum != null) headers.put(CHECKSUM, checksum);
        return headers;
    }

    private static RequestBody uploadBody(PutObjectRequest request, InputStream input) {
        return new RequestBody() {
            @Override public MediaType contentType() { return MediaType.get(request.contentType()); }
            @Override public long contentLength() { return request.sizeBytes(); }
            @Override public boolean isOneShot() { return true; }

            @Override public void writeTo(BufferedSink sink) throws IOException {
                try (var source = Okio.source(input)) {
                    sink.write(source, request.sizeBytes());
                    if (source.read(new Buffer(), 1) != -1) throw new IOException("COS upload exceeds declared size");
                }
            }
        };
    }

    private static void requireReadDeadline(Clock clock, Instant useUntil, long deadline) throws IOException {
        if (!useUntil.isAfter(clock.instant()) || System.nanoTime() - deadline >= 0) {
            throw new IOException("COS stream deadline reached");
        }
    }

    private static void requireLimit(int size, int max) {
        if (size < 1 || size > max) throw new IllegalArgumentException("invalid COS read limit");
    }

    private static void requireStatus(Response response, int expected) throws IOException {
        if (response.code() != expected) throw new IOException("COS request failed");
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private static FileStorageException denied() {
        return new FileStorageException("managed Tencent COS operation denied", null);
    }

    @FunctionalInterface
    private interface CosUse<T> {
        T run(Material material) throws IOException;
    }

    private record Material(COSCredentials sdk, Instant useUntil, Instant grantUntil, long deadline, FileStorageOperation operation) { }

    private record Signed(URI url, Instant expiry) { }

    private record Dispatch(HttpUrl url, String method, Instant expiresAt, long deadline, AtomicBoolean started,
                            FileStorageOperation operation) { }

    private static final class CosStream extends InputStream {
        private final AtomicReference<BoundedStorageInputStream> source;
        private final Clock clock;
        private final Instant useUntil;
        private final long deadline;
        private final byte[] staging = new byte[8192];

        private CosStream(BoundedStorageInputStream source, Clock clock, Instant useUntil, long deadline) {
            this.source = new AtomicReference<>(source);
            this.clock = clock;
            this.useUntil = useUntil;
            this.deadline = deadline;
        }

        @Override public int read() throws IOException {
            return readChecked(1) < 0 ? -1 : staging[0] & 255;
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            int count = readChecked(Math.min(length, staging.length));
            if (count > 0) System.arraycopy(staging, 0, bytes, offset, count);
            return count;
        }

        private int readChecked(int length) throws IOException {
            var active = source.get();
            if (active == null) throw new IOException("COS stream closed");
            try {
                requireReadDeadline(clock, useUntil, deadline);
                int result = active.read(staging, 0, length);
                requireReadDeadline(clock, useUntil, deadline);
                if (result < 0) close();
                return result;
            } catch (IOException failure) {
                close();
                throw failure;
            }
        }

        @Override public void close() throws IOException {
            var active = source.getAndSet(null);
            if (active != null) active.close();
        }
    }

    private record Exchange(Call call, Response response) implements AutoCloseable {
        @Override public void close() {
            // Cancel before closing the body so an oversized or hostile body is never drained.
            call.cancel();
            response.close();
        }
    }
}
