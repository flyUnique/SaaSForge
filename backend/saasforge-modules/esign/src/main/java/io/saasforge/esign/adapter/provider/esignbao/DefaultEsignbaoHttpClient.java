package io.saasforge.esign.adapter.provider.esignbao;

import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.common.http.HttpsOrigins;
import io.saasforge.common.http.PublicNetworkAddress;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.command.EsignKeywordQuery;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerType;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.config.TlsConfig;
import org.apache.hc.client5.http.impl.DefaultSchemePortResolver;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.impl.routing.DefaultRoutePlanner;
import org.apache.hc.client5.http.ssl.DefaultHostnameVerifier;
import org.apache.hc.client5.http.ssl.SSLConnectionSocketFactoryBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.util.Timeout;

import javax.net.ssl.SSLContext;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.IDN;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class DefaultEsignbaoHttpClient implements EsignbaoHttpClient {

    private static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String PDF_CONTENT_TYPE = "application/pdf";
    private static final String OCTET_STREAM_CONTENT_TYPE = "application/octet-stream";
    private static final int PROVIDER_ERROR_MESSAGE_MAX_LENGTH = 240;

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final EsignbaoProperties properties;
    private final EsignbaoRequestAuthorization openApiAuthorization;
    private final EsignbaoOpenApiTransport openApiTransport;
    private final EsignbaoSignFieldPositionMapper positionMapper;
    private final Clock clock;
    private final HostResolver hostResolver;
    private final TransferTransport transferTransport;

    public DefaultEsignbaoHttpClient(EsignbaoProperties properties) {
        this(HttpClient.newBuilder().connectTimeout(properties.requestTimeout()).build(), new tools.jackson.databind.json.JsonMapper(), properties,
                Clock.systemUTC(), InetAddress::getAllByName, new ApachePinnedTransferTransport());
    }

    DefaultEsignbaoHttpClient(HttpClient httpClient, ObjectMapper objectMapper, EsignbaoProperties properties, Clock clock) {
        this(httpClient, objectMapper, properties, clock, InetAddress::getAllByName,
                new ApachePinnedTransferTransport());
    }

    DefaultEsignbaoHttpClient(
            HttpClient httpClient,
            ObjectMapper objectMapper,
            EsignbaoProperties properties,
            Clock clock,
            HostResolver hostResolver
    ) {
        this(httpClient, objectMapper, properties, clock, hostResolver, new JdkTestTransferTransport(httpClient));
    }

    DefaultEsignbaoHttpClient(
            HttpClient httpClient,
            ObjectMapper objectMapper,
            EsignbaoProperties properties,
            Clock clock,
            HostResolver hostResolver,
            TransferTransport transferTransport
    ) {
        this(httpClient, objectMapper, properties, clock, hostResolver, transferTransport,
                legacyAuthorization(properties), null);
    }

    public DefaultEsignbaoHttpClient(EsignbaoProperties properties, Clock clock,
            EsignbaoRequestAuthorization authorization, EsignbaoOpenApiTransport transport) {
        this(properties, clock, authorization, transport, new EsignbaoPresignedTransfer());
    }

    public DefaultEsignbaoHttpClient(EsignbaoProperties properties, Clock clock, EsignbaoRequestAuthorization authorization,
            EsignbaoOpenApiTransport transport, EsignbaoPresignedTransfer presigned) {
        this(null, new tools.jackson.databind.json.JsonMapper(), properties, clock, presigned.resolver(),
                presigned.transport(), authorization, java.util.Objects.requireNonNull(transport));
        HttpsOrigins.requireOrigin(properties.baseUrl());
    }

    private DefaultEsignbaoHttpClient(HttpClient httpClient, ObjectMapper objectMapper, EsignbaoProperties properties,
            Clock clock, HostResolver hostResolver, TransferTransport transferTransport,
            EsignbaoRequestAuthorization openApiAuthorization, EsignbaoOpenApiTransport openApiTransport) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.openApiAuthorization = java.util.Objects.requireNonNull(openApiAuthorization);
        this.openApiTransport = openApiTransport;
        positionMapper = new EsignbaoSignFieldPositionMapper();
        this.clock = clock;
        this.hostResolver = hostResolver;
        this.transferTransport = transferTransport;
    }

    @Override
    public EsignbaoUploadFileResult uploadLocalFile(
            String filename,
            String contentType,
            byte[] content,
            boolean convertToPdf
    ) {
        UploadAllocation allocation = allocateFile(filename, contentType, content, convertToPdf);
        putAllocatedFile(allocation.url(), contentType, content, properties.requestTimeout(), () -> { });
        return new EsignbaoUploadFileResult(allocation.fileId());
    }

    public UploadAllocation allocateFile(String filename, String contentType, byte[] content, boolean convertToPdf) {
        Map<String, Object> payload = Map.of(
                "contentMd5", EsignbaoRequestSigner.bodyMd5(content),
                "contentType", contentType,
                "fileName", filename,
                "fileSize", content.length,
                "convertToPDF", convertToPdf
        );
        JsonNode response = sendOpenApiJson("POST", "/v3/files/file-upload-url", writeJson(payload));
        return new UploadAllocation(requiredText(response, "/data/fileId"), URI.create(requiredText(response, "/data/fileUploadUrl")));
    }

    public record UploadAllocation(String fileId, URI url) {
        @Override public String toString() { return "UploadAllocation[url=<redacted>]"; }
    }

    @Override
    public EsignbaoFileStatusResult queryFileStatus(String providerFileId) {
        JsonNode data = sendOpenApiJson("GET", "/v3/files/" + encode(providerFileId), new byte[0]).at("/data");
        return new EsignbaoFileStatusResult(
                requiredText(data, "/fileId"),
                requiredInt(data, "/fileStatus"),
                optionalText(data, "/fileDownloadUrl").orElse(null),
                optionalInt(data, "/fileTotalPageCount")
        );
    }

    @Override
    public EsignbaoCreateFlowResult createFlow(EsignbaoCreateFlowRequest request) {
        Map<String, JsonNode> keywordPositions = resolveSignFieldKeywordPositions(
                request.providerFileId(), request.signFields());
        Map<String, Object> signFlowConfig = new LinkedHashMap<>();
        signFlowConfig.put("signFlowTitle", request.flowName());
        signFlowConfig.put("autoStart", true);
        signFlowConfig.put("autoFinish", true);
        if (properties.notifyUrl() != null) {
            signFlowConfig.put("notifyUrl", properties.notifyUrl().toString());
        }
        Map<String, Object> payload = Map.of(
                "signFlowConfig", signFlowConfig,
                "docs", List.of(Map.of("fileId", request.providerFileId())),
                "signers", request.signers().stream()
                        .map(signer -> providerSigner(request.providerFileId(), request.signMode(), signer,
                                request.smsNoticeEnabled(), request.signFields(), keywordPositions))
                        .toList()
        );
        JsonNode response = sendOpenApiJson("POST", "/v3/sign-flow/create-by-file", writeJson(payload));
        return new EsignbaoCreateFlowResult(requiredText(response, "/data/signFlowId"));
    }

    @Override
    public EsignbaoSignUrlResult fetchSignUrl(String providerFlowId, EsignSigner signer) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("urlType", 2);
        payload.put("clientType", "ALL");
        payload.put("needLogin", false);
        payload.put("operator", operator(signer));
        if (signer.signerType() != EsignSignerType.PERSON) {
            payload.put("organization", organizationIdentity(signer, operatorUsesPsnAccount(signer)));
        }
        String path = "/v3/sign-flow/" + encode(providerFlowId) + "/sign-url";
        JsonNode response = sendOpenApiJson("POST", path, writeJson(payload));
        return new EsignbaoSignUrlResult(
                URI.create(requiredText(response, "/data/url", "/data/shortUrl")),
                clock.instant().plus(properties.signUrlTtl()));
    }

    @Override
    public EsignbaoSignedFileResult downloadSignedFile(String providerFlowId) {
        JsonNode envelope = sendOpenApiJson("GET", "/v3/sign-flow/" + encode(providerFlowId) + "/file-download-url", new byte[0]);
        JsonNode firstFile = envelope.at("/data/files/0");
        URI downloadUrl = URI.create(requiredText(firstFile, "/downloadUrl"));
        DownloadedResponse response = downloadProviderReturnedFile(downloadUrl);
        String filename = optionalText(firstFile, "/fileName", "/filename")
                .or(() -> Optional.ofNullable(response.contentDisposition())
                        .map(DefaultEsignbaoHttpClient::filenameFromContentDisposition))
                .orElse("signed-" + providerFlowId + ".pdf");
        return new EsignbaoSignedFileResult(filename, response.contentType(), response.content());
    }

    @Override
    public EsignbaoDownloadedFileResult downloadFile(URI downloadUri) {
        DownloadedResponse response = downloadProviderFile(
                java.util.Objects.requireNonNull(downloadUri, "downloadUri must not be null"));
        return new EsignbaoDownloadedFileResult(response.contentType(), response.content());
    }

    @Override
    public List<EsignbaoKeywordPositionResult> resolveKeywordPositions(
            String providerFileId,
            List<EsignKeywordQuery> queries
    ) {
        List<EsignKeywordQuery> requiredQueries = List.copyOf(queries);
        if (requiredQueries.isEmpty()) {
            return List.of();
        }
        List<String> keywords = requiredQueries.stream().map(EsignKeywordQuery::keyword).distinct().toList();
        JsonNode nodes = requestKeywordPositionNodes(providerFileId, keywords);
        Map<String, JsonNode> nodesByKeyword = validatedPreviewKeywordNodes(nodes, keywords);
        List<EsignbaoKeywordPositionResult> results = new java.util.ArrayList<>();
        for (EsignKeywordQuery query : requiredQueries) {
            JsonNode keywordNode = nodesByKeyword.get(query.keyword());
            if (keywordNode == null) {
                continue;
            }
            for (EsignbaoSignFieldPositionMapper.KeywordPosition position
                    : positionMapper.enumerateKeywordPositions(keywordNode)) {
                results.add(new EsignbaoKeywordPositionResult(
                        query.fieldKey(), position.pageNo(), position.x(), position.y()));
            }
        }
        return List.copyOf(results);
    }

    @Override
    public void revokeFlow(String providerFlowId) {
        String path = "/v3/sign-flow/" + encode(providerFlowId) + "/revoke";
        sendOpenApiJson("POST", path, writeJson(Map.of("revokeReason", "业务方取消合同")));
    }

    private DownloadedResponse downloadProviderFile(URI downloadUrl) {
        return downloadProviderFile(downloadUrl, trustedDownloadHostsIncluding(downloadUrl), true);
    }

    private DownloadedResponse downloadProviderReturnedFile(URI downloadUrl) {
        return downloadProviderFile(downloadUrl, trustedDownloadHostsIncluding(downloadUrl), false);
    }

    private DownloadedResponse downloadProviderFile(
            URI downloadUrl,
            Set<String> trustedHosts,
            boolean requirePdfContent
    ) {
        try {
            long deadlineNanos = deadlineAfter(properties.requestTimeout());
            List<InetAddress> approvedAddresses = validateTransferUri(
                    downloadUrl, trustedHosts, deadlineNanos);
            TransferRequest request = TransferRequest.get(
                    downloadUrl, approvedAddresses, properties.requestTimeout(), properties.tlsHandshakeTimeout(),
                    deadlineNanos);
            return transferTransport.execute(request, (
                    statusCode, contentType, contentLength, contentDisposition, contentEncoding, body
            ) -> {
                try (InputStream input = body) {
                    classify(statusCode);
                    validateIdentityContentEncoding(contentEncoding);
                    String effectiveContentType = contentType;
                    if (requirePdfContent) {
                        validatePdfContentType(effectiveContentType);
                    } else if (effectiveContentType == null || effectiveContentType.isBlank()) {
                        effectiveContentType = OCTET_STREAM_CONTENT_TYPE;
                    }
                    validateContentLength(contentLength, properties.maxDownloadBytes());
                    byte[] content = readBounded(input, properties.maxDownloadBytes());
                    return new DownloadedResponse(
                            effectiveContentType, contentDisposition, content);
                }
            });
        } catch (EsignException exception) {
            throw exception;
        } catch (Exception exception) {
            throw EsignException.providerUnavailable();
        }
    }

    private List<InetAddress> validateTransferUri(URI uri, Set<String> trustedHosts, long deadlineNanos) {
        String host = uri.getHost();
        String normalizedHost = normalizeHost(host);
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getRawUserInfo() != null
                || host == null
                || normalizedHost == null
                || isLocalhostName(normalizedHost)
                || uri.getPort() != -1 && uri.getPort() != 443
                || uri.getRawFragment() != null
                || !trustedHosts.contains(normalizedHost)) {
            throw EsignException.providerRejected();
        }
        return resolvePublicAddresses(normalizedHost, deadlineNanos);
    }

    private static boolean isLocalhostName(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        return "localhost".equals(normalized) || normalized.endsWith(".localhost");
    }

    private Set<String> trustedDownloadHosts() {
        java.util.HashSet<String> hosts = new java.util.HashSet<>(properties.allowedDownloadHosts());
        if (properties.baseUrl() != null && properties.baseUrl().getHost() != null) {
            hosts.add(properties.baseUrl().getHost().toLowerCase(Locale.ROOT));
        }
        return Set.copyOf(hosts);
    }

    private Set<String> trustedDownloadHostsIncluding(URI providerReturnedUrl) {
        java.util.HashSet<String> hosts = new java.util.HashSet<>(trustedDownloadHosts());
        String normalized = normalizeHost(providerReturnedUrl.getHost());
        if (normalized != null) {
            hosts.add(normalized);
        }
        return Set.copyOf(hosts);
    }

    private Set<String> trustedUploadHosts() {
        java.util.HashSet<String> hosts = new java.util.HashSet<>(properties.allowedUploadHosts());
        if (properties.baseUrl() != null && properties.baseUrl().getHost() != null) {
            String normalized = normalizeHost(properties.baseUrl().getHost());
            if (normalized != null) {
                hosts.add(normalized);
            }
        }
        return Set.copyOf(hosts);
    }

    private Set<String> trustedUploadHostsIncluding(URI providerReturnedUrl) {
        java.util.HashSet<String> hosts = new java.util.HashSet<>(trustedUploadHosts());
        String normalized = normalizeHost(providerReturnedUrl.getHost());
        if (normalized != null) {
            hosts.add(normalized);
        }
        return Set.copyOf(hosts);
    }

    private List<InetAddress> resolvePublicAddresses(String host, long deadlineNanos) {
        FutureTask<InetAddress[]> resolution = new FutureTask<>(() -> hostResolver.resolve(host));
        Thread.startVirtualThread(resolution);
        try {
            InetAddress[] addresses = resolution.get(remainingNanos(deadlineNanos), TimeUnit.NANOSECONDS);
            if (addresses == null || addresses.length == 0) {
                throw EsignException.providerRejected();
            }
            for (InetAddress address : addresses) {
                if (address == null || !isPublicTransferAddress(address)) {
                    throw EsignException.providerRejected();
                }
            }
            return List.copyOf(Arrays.asList(addresses.clone()));
        } catch (TimeoutException exception) {
            resolution.cancel(true);
            throw EsignException.providerUnavailable();
        } catch (InterruptedException exception) {
            resolution.cancel(true);
            Thread.currentThread().interrupt();
            throw EsignException.providerUnavailable();
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof UnknownHostException) {
                throw EsignException.providerRejected();
            }
            if (exception.getCause() instanceof EsignException esignException) {
                throw esignException;
            }
            throw EsignException.providerUnavailable();
        }
    }

    private static long deadlineAfter(Duration timeout) {
        long now = System.nanoTime();
        try {
            return Math.addExact(now, timeout.toNanos());
        } catch (ArithmeticException exception) {
            return Long.MAX_VALUE;
        }
    }

    private static long remainingNanos(long deadlineNanos) throws TimeoutException {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            throw new TimeoutException("transfer deadline exceeded");
        }
        return remaining;
    }

    private static boolean isPublicTransferAddress(InetAddress address) {
        if (!PublicNetworkAddress.isPublicAddress(address)) {
            return false;
        }
        // Provider-supplied file URLs have additional transfer-specific exclusions.
        byte[] raw = address.getAddress();
        if (raw.length == 4) {
            int first = raw[0] & 0xff;
            int second = raw[1] & 0xff;
            int third = raw[2] & 0xff;
            return !(first == 192 && second == 31 && third == 196)
                    && !(first == 192 && second == 52 && third == 193)
                    && !(first == 192 && second == 175 && third == 48);
        }
        return !hasPrefix(raw, new byte[] {0x26, 0x20, 0x00, 0x4f, (byte) 0x80, 0x00}, 48)
                && !hasPrefix(raw, new byte[] {0x3f, (byte) 0xfe}, 16);
    }

    private static boolean hasPrefix(byte[] address, byte[] prefix, int bitLength) {
        for (int bit = 0; bit < bitLength; bit++) {
            int mask = 1 << (7 - bit % 8);
            if ((address[bit / 8] & mask) != (prefix[bit / 8] & mask)) {
                return false;
            }
        }
        return true;
    }

    private static String normalizeHost(String host) {
        if (host == null || host.isBlank()) {
            return null;
        }
        try {
            return IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static void validateContentLength(String contentLength, long maxDownloadBytes) {
        if (contentLength == null) {
            return;
        }
        try {
            long length = Long.parseLong(contentLength);
            if (length < 0 || length > maxDownloadBytes) {
                throw EsignException.providerRejected();
            }
        } catch (NumberFormatException exception) {
            throw EsignException.providerRejected();
        }
    }

    private static void validatePdfContentType(String contentType) {
        if (contentType == null) {
            throw EsignException.providerRejected();
        }
        String mediaType = mediaType(contentType);
        if (!PDF_CONTENT_TYPE.equalsIgnoreCase(mediaType)) {
            throw EsignException.providerRejected();
        }
    }

    private static String mediaType(String contentType) {
        int parameter = contentType.indexOf(';');
        return (parameter < 0 ? contentType : contentType.substring(0, parameter)).trim();
    }

    private static void validateIdentityContentEncoding(List<String> contentEncodings) {
        for (String headerValue : contentEncodings) {
            if (headerValue == null || headerValue.isBlank()) {
                throw EsignException.providerRejected();
            }
            for (String coding : headerValue.split(",", -1)) {
                if (!"identity".equalsIgnoreCase(coding.trim())) {
                    throw EsignException.providerRejected();
                }
            }
        }
    }

    private static byte[] readBounded(InputStream input, long maxDownloadBytes) throws java.io.IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long total = 0;
        for (int read; (read = input.read(buffer)) != -1; ) {
            total += read;
            if (total > maxDownloadBytes) {
                throw EsignException.providerRejected();
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    @FunctionalInterface
    interface HostResolver {

        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    record DownloadedResponse(String contentType, String contentDisposition, byte[] content) {

        @Override
        public String toString() {
            return "DownloadedResponse[contentType=" + contentType
                    + ", contentDisposition=<redacted>, content=<redacted>]";
        }
    }

    public void putAllocatedFile(URI uploadUrl, String contentType, byte[] content, Duration timeout, Runnable admit) {
        try {
            long deadlineNanos = deadlineAfter(timeout);
            List<InetAddress> approvedAddresses = validateTransferUri(
                    uploadUrl, trustedUploadHostsIncluding(uploadUrl), deadlineNanos);
            TransferRequest request = TransferRequest.put(
                    uploadUrl, approvedAddresses, timeout, properties.tlsHandshakeTimeout(), contentType,
                    EsignbaoRequestSigner.bodyMd5(content), content, deadlineNanos, admit
            );
            transferTransport.execute(request, (
                    statusCode, ignoredType, ignoredLength, ignoredDisposition, contentEncoding, body
            ) -> {
                try (InputStream ignored = body) {
                    classify(statusCode);
                    return new DownloadedResponse(null, null, new byte[0]);
                }
            });
        } catch (EsignException exception) {
            throw exception;
        } catch (io.saasforge.error.ApplicationException rejected) {
            if (rejected.errorType() == io.saasforge.error.ErrorType.FORBIDDEN
                    || rejected.errorType() == io.saasforge.error.ErrorType.CONFLICT) throw EsignException.fileAccessDenied();
            throw EsignException.providerUnavailable();
        } catch (Exception exception) {
            throw EsignException.providerUnavailable();
        }
    }

    record TransferRequest(
            String method,
            URI uri,
            List<InetAddress> approvedAddresses,
            Duration requestTimeout,
            Duration tlsHandshakeTimeout,
            String contentType,
            String contentMd5,
            byte[] content,
            long deadlineNanos,
            Runnable beforeDispatch
    ) {

        TransferRequest {
            approvedAddresses = List.copyOf(approvedAddresses);
            content = content == null ? new byte[0] : content.clone();
        }

        static TransferRequest get(
                URI uri,
                List<InetAddress> approvedAddresses,
                Duration requestTimeout,
                Duration tlsHandshakeTimeout
        ) {
            return new TransferRequest(
                    "GET", uri, approvedAddresses, requestTimeout, tlsHandshakeTimeout, null, null, new byte[0],
                    deadlineAfter(requestTimeout), () -> { });
        }

        static TransferRequest get(
                URI uri,
                List<InetAddress> approvedAddresses,
                Duration requestTimeout,
                Duration tlsHandshakeTimeout,
                long deadlineNanos
        ) {
            return new TransferRequest(
                    "GET", uri, approvedAddresses, requestTimeout, tlsHandshakeTimeout, null, null, new byte[0],
                    deadlineNanos, () -> { });
        }

        static TransferRequest put(
                URI uri,
                List<InetAddress> approvedAddresses,
                Duration requestTimeout,
                Duration tlsHandshakeTimeout,
                String contentType,
                String contentMd5,
                byte[] content
        ) {
            return new TransferRequest(
                    "PUT", uri, approvedAddresses, requestTimeout, tlsHandshakeTimeout,
                    contentType, contentMd5, content, deadlineAfter(requestTimeout), () -> { });
        }

        static TransferRequest put(URI uri, List<InetAddress> approvedAddresses, Duration requestTimeout,
                Duration tlsHandshakeTimeout, String contentType, String contentMd5, byte[] content, long deadlineNanos) {
            return put(uri, approvedAddresses, requestTimeout, tlsHandshakeTimeout, contentType, contentMd5, content,
                    deadlineNanos, () -> { });
        }

        static TransferRequest put(
                URI uri,
                List<InetAddress> approvedAddresses,
                Duration requestTimeout,
                Duration tlsHandshakeTimeout,
                String contentType,
                String contentMd5,
                byte[] content,
                long deadlineNanos,
                Runnable beforeDispatch
        ) {
            return new TransferRequest(
                    "PUT", uri, approvedAddresses, requestTimeout, tlsHandshakeTimeout,
                    contentType, contentMd5, content, deadlineNanos, beforeDispatch);
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public String toString() {
            return "TransferRequest[method=" + method + ", uri=<redacted>, approvedAddressCount="
                    + approvedAddresses.size() + ", requestTimeout=" + requestTimeout
                    + ", tlsHandshakeTimeout=" + tlsHandshakeTimeout + ", contentType=" + contentType
                    + ", contentMd5=<redacted>, content=<redacted>, deadline=<redacted>]";
        }
    }

    @FunctionalInterface
    interface TransferTransport {

        DownloadedResponse execute(TransferRequest request, TransferResponseReader responseReader) throws java.io.IOException;
    }

    @FunctionalInterface
    interface TransferResponseReader {

        DownloadedResponse read(
                int statusCode,
                String contentType,
                String contentLength,
                String contentDisposition,
                List<String> contentEncodings,
                InputStream body
        ) throws java.io.IOException;
    }

    static final class ApachePinnedTransferTransport implements TransferTransport {

        private final SSLContext sslContext;

        ApachePinnedTransferTransport() {
            this(null);
        }

        ApachePinnedTransferTransport(SSLContext sslContext) {
            this.sslContext = sslContext;
        }

        @Override
        public DownloadedResponse execute(TransferRequest request, TransferResponseReader responseReader)
                throws java.io.IOException {
            TransferCancellation cancellation = new TransferCancellation();
            FutureTask<DownloadedResponse> transfer = new FutureTask<>(
                    () -> executeBlocking(request, responseReader, cancellation));
            Thread.startVirtualThread(transfer);
            try {
                return transfer.get(remainingNanos(request.deadlineNanos()), TimeUnit.NANOSECONDS);
            } catch (TimeoutException exception) {
                cancellation.cancel();
                transfer.cancel(true);
                throw new java.net.SocketTimeoutException("transfer deadline exceeded");
            } catch (InterruptedException exception) {
                cancellation.cancel();
                transfer.cancel(true);
                Thread.currentThread().interrupt();
                throw new java.io.IOException("transfer interrupted", exception);
            } catch (ExecutionException exception) {
                Throwable cause = exception.getCause();
                if (cause instanceof java.io.IOException ioException) {
                    throw ioException;
                }
                if (cause instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                throw new java.io.IOException("transfer failed", cause);
            }
        }

        private DownloadedResponse executeBlocking(
                TransferRequest request,
                TransferResponseReader responseReader,
                TransferCancellation cancellation
        ) throws java.io.IOException {
            String expectedHost = normalizeHost(request.uri().getHost());
            DnsResolver pinnedResolver = new PinnedDnsResolver(expectedHost, request.approvedAddresses());
            SSLConnectionSocketFactoryBuilder sslBuilder = SSLConnectionSocketFactoryBuilder.create()
                    .setHostnameVerifier(new DefaultHostnameVerifier());
            if (sslContext != null) {
                sslBuilder.setSslContext(sslContext);
            }
            var sslSocketFactory = sslBuilder.build();
            var connectionManager = PoolingHttpClientConnectionManagerBuilder.create()
                    .setDnsResolver(pinnedResolver)
                    .setSSLSocketFactory(sslSocketFactory)
                    .setDefaultTlsConfig(TlsConfig.custom()
                            .setHandshakeTimeout(Timeout.of(request.tlsHandshakeTimeout()))
                            .build())
                    .setMaxConnTotal(1)
                    .setMaxConnPerRoute(1)
                    .build();
            RequestConfig requestConfig = RequestConfig.custom()
                    .setRedirectsEnabled(false)
                    .setConnectionRequestTimeout(Timeout.of(request.requestTimeout()))
                    .setConnectTimeout(Timeout.of(request.requestTimeout()))
                    .setResponseTimeout(Timeout.of(request.requestTimeout()))
                    .build();
            try (CloseableHttpClient client = HttpClients.custom()
                    .setConnectionManager(connectionManager)
                    .setRoutePlanner(new DefaultRoutePlanner(DefaultSchemePortResolver.INSTANCE))
                    .setDefaultRequestConfig(requestConfig)
                    .addExecInterceptorBefore(org.apache.hc.client5.http.impl.ChainElement.MAIN_TRANSPORT.name(),
                            "esignbao-presigned-admission", (message, scope, next) -> {
                                request.beforeDispatch().run();
                                return next.proceed(message, scope);
                            })
                    .disableRedirectHandling()
                    .disableAutomaticRetries()
                    .disableCookieManagement()
                    .disableAuthCaching()
                    .disableContentCompression()
                    .disableConnectionState()
                    .build()) {
                cancellation.register(client);
                HttpUriRequestBase transfer = new HttpUriRequestBase(request.method(), request.uri());
                if ("PUT".equals(request.method())) {
                    transfer.setHeader(EsignbaoRequestSigner.HEADER_CONTENT_MD5, request.contentMd5());
                    transfer.setHeader(EsignbaoRequestSigner.HEADER_CONTENT_TYPE, request.contentType());
                    transfer.setEntity(new ByteArrayEntity(request.content(), ContentType.parse(request.contentType())));
                }
                return client.execute(transfer, response -> responseReader.read(
                        response.getCode(),
                        headerValue(response, "Content-Type"),
                        headerValue(response, "Content-Length"),
                        headerValue(response, "Content-Disposition"),
                        headerValues(response, "Content-Encoding"),
                        response.getEntity() == null ? InputStream.nullInputStream() : response.getEntity().getContent()
                ));
            }
        }

        private static String headerValue(org.apache.hc.core5.http.HttpMessage response, String name) {
            org.apache.hc.core5.http.Header header = response.getFirstHeader(name);
            return header == null ? null : header.getValue();
        }

        private static List<String> headerValues(org.apache.hc.core5.http.HttpMessage response, String name) {
            return Arrays.stream(response.getHeaders(name))
                    .map(org.apache.hc.core5.http.Header::getValue)
                    .toList();
        }

        private static final class TransferCancellation {

            private CloseableHttpClient client;
            private boolean cancelled;

            private synchronized void register(CloseableHttpClient activeClient) throws java.io.IOException {
                if (cancelled) {
                    activeClient.close(org.apache.hc.core5.io.CloseMode.IMMEDIATE);
                    throw new java.io.InterruptedIOException("transfer cancelled");
                }
                client = activeClient;
            }

            private synchronized void cancel() {
                cancelled = true;
                if (client != null) {
                    client.close(org.apache.hc.core5.io.CloseMode.IMMEDIATE);
                }
            }
        }
    }

    static final class PinnedDnsResolver implements DnsResolver {

        private final String expectedHost;
        private final InetAddress approvedAddress;

        PinnedDnsResolver(String expectedHost, List<InetAddress> approvedAddresses) {
            this.expectedHost = normalizeHost(expectedHost);
            this.approvedAddress = approvedAddresses.isEmpty() ? null : approvedAddresses.getFirst();
            if (this.expectedHost == null || this.approvedAddress == null) {
                throw new IllegalArgumentException("pinned DNS requires a host and approved addresses");
            }
        }

        @Override
        public InetAddress[] resolve(String host) throws UnknownHostException {
            requireExpectedHost(host);
            return new InetAddress[] {approvedAddress};
        }

        @Override
        public String resolveCanonicalHostname(String host) throws UnknownHostException {
            requireExpectedHost(host);
            return expectedHost;
        }

        private void requireExpectedHost(String host) throws UnknownHostException {
            if (!java.util.Objects.equals(expectedHost, normalizeHost(host))) {
                throw new UnknownHostException("unapproved transfer host");
            }
        }
    }

    private static final class JdkTestTransferTransport implements TransferTransport {

        private final HttpClient client;

        private JdkTestTransferTransport(HttpClient client) {
            this.client = client;
        }

        @Override
        public DownloadedResponse execute(TransferRequest request, TransferResponseReader reader) throws java.io.IOException {
            HttpRequest.Builder builder = HttpRequest.newBuilder(request.uri()).timeout(request.requestTimeout());
            HttpResponse<InputStream> response;
            if ("PUT".equals(request.method())) {
                builder.header(EsignbaoRequestSigner.HEADER_CONTENT_MD5, request.contentMd5());
                builder.header(EsignbaoRequestSigner.HEADER_CONTENT_TYPE, request.contentType());
                builder.PUT(HttpRequest.BodyPublishers.ofByteArray(request.content()));
            } else {
                builder.GET();
            }
            try {
                request.beforeDispatch().run();
                response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new java.io.IOException("transfer interrupted", exception);
            }
            java.net.http.HttpHeaders headers = response.headers();
            return reader.read(
                    response.statusCode(),
                    headers == null ? null : headers.firstValue("Content-Type").orElse(null),
                    headers == null ? null : headers.firstValue("Content-Length").orElse(null),
                    headers == null ? null : headers.firstValue("Content-Disposition").orElse(null),
                    headers == null ? List.of() : headers.allValues("Content-Encoding"),
                    response.body() == null ? InputStream.nullInputStream() : response.body()
            );
        }
    }

    private JsonNode sendOpenApiJson(String method, String path, byte[] body) {
        URI target = resolve(path);
        boolean ownedMutation = openApiTransport != null && "POST".equals(method) && !path.endsWith("/keyword-positions");
        var admitted = new AtomicBoolean();
        try (var lease = openApiAuthorization.open(target, properties.appId(), method, path, body)) {
            var response = sendOpenApi(method, target, body, lease, admitted);
            JsonNode envelope = objectMapper.readTree(response.body());
            if (ownedMutation && (response.status() >= 500 || response.status() < 200
                    || response.status() >= 300 && response.status() < 400 || envelope == null || !envelope.isObject()
                    || envelope.get("code") == null || !envelope.get("code").isIntegralNumber())) {
                throw EsignException.providerResultUnknown();
            }
            if (openApiTransport != null && (response.status() >= 400 && response.status() < 500
                    || envelope != null && envelope.has("code") && envelope.get("code").isIntegralNumber()
                    && envelope.get("code").longValue() != 0)) {
                if (ownedMutation) lease.observed(EsignbaoRequestAuthorization.Observation.REJECTED, null);
                throw EsignException.providerRejected();
            }
            classifyOpenApiResponse(response.status(), envelope);
            ensureSuccessfulEnvelope(envelope);
            if (ownedMutation) {
                String resource = switch (path) {
                    case "/v3/files/file-upload-url" -> knownResource(envelope, "/data/fileId");
                    case "/v3/sign-flow/create-by-file" -> knownResource(envelope, "/data/signFlowId");
                    default -> null;
                };
                URI receipt = null;
                Instant expiry = null;
                if ("/v3/files/file-upload-url".equals(path)) {
                    receipt = knownReceipt(envelope, "/data/fileUploadUrl");
                    expiry = clock.instant().plus(Duration.ofMinutes(5));
                } else if (path.endsWith("/sign-url")) {
                    receipt = knownReceipt(envelope, "/data/url", "/data/shortUrl");
                    expiry = clock.instant().plus(properties.signUrlTtl());
                }
                lease.observed(EsignbaoRequestAuthorization.Observation.CONFIRMED, resource, receipt, expiry);
            }
            return envelope;
        } catch (EsignException exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw ownedMutation && admitted.get() ? EsignException.providerResultUnknown() : EsignException.providerUnavailable();
        } catch (io.saasforge.error.ApplicationException exception) {
            if (!admitted.get() && exception.errorType() == io.saasforge.error.ErrorType.FORBIDDEN) {
                throw EsignException.fileAccessDenied();
            }
            throw ownedMutation && admitted.get() ? EsignException.providerResultUnknown() : EsignException.providerUnavailable();
        } catch (Exception exception) {
            throw ownedMutation && admitted.get() ? EsignException.providerResultUnknown() : EsignException.providerUnavailable();
        }
    }

    private static URI knownReceipt(JsonNode envelope, String... pointers) {
        try {
            String value = requiredText(envelope, pointers);
            if (value.length() > 16_384) throw EsignException.providerResultUnknown();
            URI uri = URI.create(value);
            HttpsOrigins.canonical(uri);
            return uri;
        } catch (RuntimeException invalid) {
            throw EsignException.providerResultUnknown();
        }
    }

    private static String knownResource(JsonNode envelope, String pointer) {
        JsonNode node = envelope.at(pointer);
        if (!node.isTextual() || node.asText().isBlank() || node.asText().length() > 128
                || node.asText().chars().anyMatch(Character::isISOControl)) {
            throw EsignException.providerResultUnknown();
        }
        return node.asText();
    }

    private BoundedPinnedHttpTransport.Response sendOpenApi(String method, URI target, byte[] body,
            EsignbaoRequestAuthorization.Lease lease, AtomicBoolean admitted) throws java.io.IOException, InterruptedException {
        Map<String, String> headers = Map.of(
                "Accept", EsignbaoRequestSigner.ACCEPT,
                EsignbaoRequestSigner.HEADER_APP_ID, properties.appId(),
                EsignbaoRequestSigner.HEADER_AUTH_MODE, EsignbaoRequestSigner.AUTH_MODE_SIGNATURE,
                EsignbaoRequestSigner.HEADER_CA_TIMESTAMP, Long.toString(clock.millis()),
                EsignbaoRequestSigner.HEADER_CONTENT_MD5, EsignbaoRequestSigner.bodyMd5(body),
                EsignbaoRequestSigner.HEADER_CONTENT_TYPE, EsignbaoRequestSigner.JSON_CONTENT_TYPE,
                EsignbaoRequestSigner.HEADER_SIGNATURE, lease.signature());
        Duration timeout = properties.requestTimeout();
        if (openApiTransport != null) {
            Duration remaining = Duration.between(clock.instant(), lease.expiresAt());
            if (remaining.isNegative() || remaining.isZero()) throw EsignException.fileAccessDenied();
            if (remaining.compareTo(timeout) < 0) timeout = remaining;
            return openApiTransport.send(method, target, headers, body, timeout, () -> {
                lease.admit();
                if (!clock.instant().isBefore(lease.expiresAt())) throw EsignException.fileAccessDenied();
                admitted.set(true);
            });
        }

        var request = HttpRequest.newBuilder(target)
                .timeout(timeout)
                .method(method, HttpRequest.BodyPublishers.ofByteArray(body));
        headers.forEach(request::header);
        var response = httpClient.send(request.build(),
                io.saasforge.common.http.BoundedHttpResponseBodies.bytes(4 * 1024 * 1024));
        return new BoundedPinnedHttpTransport.Response(response.statusCode(), Map.of(), response.body());
    }

    private static EsignbaoRequestAuthorization legacyAuthorization(EsignbaoProperties properties) {
        var signer = new EsignbaoRequestSigner(properties.appSecret());
        return (uri, appId, method, path, body) -> new EsignbaoRequestAuthorization.Lease() {
            @Override
            public String signature() { return signer.sign(method, path, body); }

            @Override
            public Instant expiresAt() { return Instant.MAX; }

            @Override
            public void admit() { }

            @Override
            public void close() { }
        };
    }

    private Map<String, Object> operator(EsignSigner signer) {
        Map<String, Object> operator = new LinkedHashMap<>();
        String providerOrganizationId = optionalText(signer.providerOrganizationId());
        String operatorPsnId = providerOrganizationId == null ? null : providerPsnId(signer.providerAccountId());
        String account = operatorPsnId == null
                ? psnAccount(signer.providerAccountId(), signer.operatorMobile(), signer.mobile(), signer.email())
                : null;
        if (operatorPsnId == null && account == null) {
            throw EsignException.providerRejected();
        }
        if (operatorPsnId != null) {
            operator.put("psnId", operatorPsnId);
        } else {
            operator.put("psnAccount", account);
        }
        String operatorName = firstNonBlank(signer.operatorName(), signer.name());
        if (operatorName != null) {
            operator.put("psnInfo", Map.of("psnName", operatorName));
        }
        return Map.copyOf(operator);
    }

    private boolean operatorUsesPsnAccount(EsignSigner signer) {
        String providerOrganizationId = optionalText(signer.providerOrganizationId());
        String operatorPsnId = providerOrganizationId == null ? null : providerPsnId(signer.providerAccountId());
        return operatorPsnId == null
                && psnAccount(signer.providerAccountId(), signer.operatorMobile(), signer.mobile(), signer.email()) != null;
    }

    private Map<String, Object> providerSigner(
            String providerFileId,
            EsignSignMode signMode,
            EsignSigner signer,
            boolean smsNoticeEnabled,
            List<EsignSignField> signFields,
            Map<String, JsonNode> keywordPositions
    ) {
        Map<String, Object> providerSigner = new LinkedHashMap<>();
        providerSigner.put("signerType", signerType(signer.signerType()));
        Map<String, Object> signConfig = new LinkedHashMap<>();
        signConfig.put("signOrder", signMode == EsignSignMode.SEQUENTIAL ? signer.signOrder() : 1);
        providerSigner.put("signConfig", Map.copyOf(signConfig));
        if (properties.smsNoticeEnabled() && smsNoticeEnabled) {
            providerSigner.put("noticeConfig", Map.of("noticeTypes", "1"));
        }
        if (signer.signerType() == EsignSignerType.PERSON) {
            providerSigner.put("psnSignerInfo", Map.of(
                    "psnAccount", requiredText(psnAccount(signer.providerAccountId(), signer.mobile(), signer.email())),
                    "psnInfo", Map.of("psnName", requiredText(signer.name()))
            ));
        } else {
            providerSigner.put("orgSignerInfo", organizationSignerInfo(signer));
        }
        providerSigner.put("signFields", signFields.stream()
                .filter(signField -> signField.signerId().equals(signer.id()))
                .map(signField -> providerSignField(providerFileId, signer, signField, keywordPositions))
                .toList());
        return Map.copyOf(providerSigner);
    }

    private Map<String, Object> organizationSignerInfo(EsignSigner signer) {
        String providerOrganizationId = optionalText(signer.providerOrganizationId());
        String operatorPsnId = providerOrganizationId == null ? null : providerPsnId(signer.providerAccountId());
        String operatorAccount = operatorPsnId == null
                ? psnAccount(signer.providerAccountId(), signer.operatorMobile(), signer.mobile(), signer.email())
                : null;
        Map<String, Object> organization = new LinkedHashMap<>(organizationIdentity(signer, operatorAccount != null));
        if (operatorPsnId != null || operatorAccount != null) {
            Map<String, Object> transactor = new LinkedHashMap<>();
            if (operatorPsnId != null) {
                transactor.put("psnId", operatorPsnId);
            } else {
                transactor.put("psnAccount", operatorAccount);
            }
            String operatorName = firstNonBlank(signer.operatorName(), signer.legalRepresentativeName(), signer.name());
            if (operatorName != null) {
                transactor.put("psnInfo", Map.of("psnName", operatorName));
            }
            organization.put("transactorInfo", Map.copyOf(transactor));
        }
        return Map.copyOf(organization);
    }

    private Map<String, Object> organizationIdentity(EsignSigner signer) {
        return organizationIdentity(signer, false);
    }

    private Map<String, Object> organizationIdentity(EsignSigner signer, boolean transactorUsesPsnAccount) {
        Map<String, Object> organization = new LinkedHashMap<>();
        if (!transactorUsesPsnAccount) {
            putIfPresent(organization, "orgId", signer.providerOrganizationId());
        }
        if (!organization.containsKey("orgId")) {
            organization.put("orgName", requiredText(signer.organizationName()));
        }
        if (signer.organizationCertNo() != null && !signer.organizationCertNo().isBlank()) {
            organization.put("orgInfo", Map.of("orgIDCardNum", signer.organizationCertNo()));
        }
        return Map.copyOf(organization);
    }

    private Map<String, Object> providerSignField(
            String providerFileId,
            EsignSigner signer,
            EsignSignField field,
            Map<String, JsonNode> keywordPositions
    ) {
        EsignbaoSignFieldPositionMapper.MappedPosition mappedPosition;
        if (field.positionType() == EsignSignFieldPositionType.KEYWORD) {
            JsonNode keywordPosition = keywordPositions.get(requiredText(field.keyword()));
            if (keywordPosition == null) {
                throw EsignException.providerRejected();
            }
            mappedPosition = positionMapper.mapKeyword(field, keywordPosition);
        } else {
            mappedPosition = positionMapper.mapCoordinate(field);
        }
        Map<String, Object> position = new LinkedHashMap<>();
        position.put("positionPage", Integer.toString(mappedPosition.pageNo()));
        position.put("positionX", mappedPosition.x());
        position.put("positionY", mappedPosition.y());
        Map<String, Object> normalSignFieldConfig = new LinkedHashMap<>();
        normalSignFieldConfig.put("signFieldStyle", 1);
        normalSignFieldConfig.put("signFieldPosition", position);
        normalSignFieldConfig.put("signFieldWidth", mappedPosition.width());
        normalSignFieldConfig.put("signFieldHeight", mappedPosition.height());
        Map<String, Object> signField = new LinkedHashMap<>();
        signField.put("fileId", providerFileId);
        signField.put("customBizNum", EsignbaoCustomBizNum.format(signer.signerKey(), field.fieldKey()));
        signField.put("signFieldType", 0);
        signField.put("normalSignFieldConfig", Map.copyOf(normalSignFieldConfig));
        return Map.copyOf(signField);
    }

    private Map<String, JsonNode> resolveSignFieldKeywordPositions(
            String providerFileId,
            List<EsignSignField> signFields
    ) {
        List<String> keywords = signFields.stream()
                .filter(field -> field.positionType() == EsignSignFieldPositionType.KEYWORD)
                .map(field -> requiredText(field.keyword()))
                .distinct()
                .toList();
        if (keywords.isEmpty()) {
            return Map.of();
        }
        JsonNode keywordPositionNodes = requestKeywordPositionNodes(providerFileId, keywords);
        Map<String, JsonNode> positions = new LinkedHashMap<>();
        for (int index = 0; index < keywords.size(); index++) {
            String keyword = keywords.get(index);
            JsonNode keywordNode = findKeywordPositionNode(keywordPositionNodes, keyword, index)
                    .orElseThrow(EsignException::providerRejected);
            positions.put(keyword, keywordNode);
        }
        return Map.copyOf(positions);
    }

    private JsonNode requestKeywordPositionNodes(String providerFileId, List<String> keywords) {
        String path = "/v3/files/" + encode(providerFileId) + "/keyword-positions";
        JsonNode response = sendOpenApiJson("POST", path, writeJson(Map.of("keywords", keywords)));
        JsonNode nodes = response.at("/data/keywordPositions");
        if (!nodes.isArray()) {
            throw EsignException.providerRejected();
        }
        return nodes;
    }

    private static Optional<JsonNode> findKeywordPositionNode(
            JsonNode keywordPositionNodes,
            String keyword,
            int requestIndex
    ) {
        for (JsonNode candidate : keywordPositionNodes) {
            if (keyword.equals(candidate.path("keyword").asText(null))) {
                return Optional.of(candidate);
            }
        }
        return requestIndex < keywordPositionNodes.size()
                ? Optional.of(keywordPositionNodes.get(requestIndex))
                : Optional.empty();
    }

    private static Map<String, JsonNode> validatedPreviewKeywordNodes(
            JsonNode keywordPositionNodes,
            List<String> requestedKeywords
    ) {
        java.util.Set<String> requested = java.util.Set.copyOf(requestedKeywords);
        Map<String, JsonNode> byKeyword = new LinkedHashMap<>();
        for (JsonNode candidate : keywordPositionNodes) {
            JsonNode keywordNode = candidate.get("keyword");
            if (keywordNode == null || !keywordNode.isTextual()) {
                throw EsignException.providerRejected();
            }
            String keyword = keywordNode.textValue();
            if (keyword.isBlank() || !requested.contains(keyword) || byKeyword.put(keyword, candidate) != null) {
                throw EsignException.providerRejected();
            }
        }
        return Map.copyOf(byKeyword);
    }

    private static int signerType(EsignSignerType signerType) {
        return signerType == EsignSignerType.PERSON ? 0 : 1;
    }

    private static String requiredText(String value) {
        if (value != null && !value.isBlank()) {
            return value;
        }
        throw EsignException.providerRejected();
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private static String optionalText(String value) {
        if (value != null && !value.isBlank()) {
            return value.trim();
        }
        return null;
    }

    private static String providerPsnId(String value) {
        String text = optionalText(value);
        if (text == null || normalizePsnAccount(text) != null) {
            return null;
        }
        return text;
    }

    private static String psnAccount(String... values) {
        for (String value : values) {
            String account = normalizePsnAccount(value);
            if (account != null) {
                return account;
            }
        }
        return null;
    }

    private static String normalizePsnAccount(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().replace(" ", "").replace("-", "");
        if (normalized.startsWith("+86")) {
            normalized = normalized.substring(3);
        } else if (normalized.startsWith("0086")) {
            normalized = normalized.substring(4);
        } else if (normalized.length() == 13 && normalized.startsWith("86")) {
            normalized = normalized.substring(2);
        }
        if (normalized.matches("1[3-9]\\d{9}")) {
            return normalized;
        }
        return normalized.contains("@") ? normalized : null;
    }

    private static void putIfPresent(Map<String, Object> values, String key, String value) {
        if (value != null && !value.isBlank()) {
            values.put(key, value);
        }
    }

    private void classifyOpenApiResponse(int statusCode, JsonNode envelope) {
        if (statusCode >= 400) {
            if (statusCode >= 500) {
                throw EsignException.providerUnavailable();
            }
            throw EsignException.providerRejected(providerRejectedMessage(envelope));
        }
        if (statusCode < 200 || statusCode >= 300) {
            throw EsignException.providerUnavailable();
        }
    }

    private void ensureSuccessfulEnvelope(JsonNode envelope) {
        if (!envelope.isObject()) {
            throw EsignException.providerRejected();
        }
        JsonNode code = envelope.get("code");
        if (code == null || code.isNull() || !code.isIntegralNumber() || code.longValue() != 0) {
            throw EsignException.providerRejected(providerRejectedMessage(envelope));
        }
    }

    private static String providerRejectedMessage(JsonNode envelope) {
        if (envelope == null || !envelope.isObject()) {
            return "esign provider rejected the request";
        }
        StringBuilder message = new StringBuilder("eSign provider rejected request");
        JsonNode code = envelope.get("code");
        if (code != null && !code.isNull()) {
            message.append(": code=").append(safeProviderErrorText(code));
        }
        JsonNode providerMessage = firstText(envelope, "message", "msg", "errMsg", "errorMessage");
        if (providerMessage != null) {
            message.append(message.indexOf(":") < 0 ? ": " : ", ");
            message.append("message=").append(safeProviderErrorText(providerMessage));
        }
        return message.toString();
    }

    private static JsonNode firstText(JsonNode envelope, String... names) {
        for (String name : names) {
            JsonNode node = envelope.get(name);
            if (node != null && node.isTextual() && !node.asText().isBlank()) {
                return node;
            }
        }
        return null;
    }

    private static String safeProviderErrorText(JsonNode node) {
        String value = node.isTextual() ? node.asText() : node.toString();
        String compact = value.replaceAll("[\\r\\n\\t]+", " ").replaceAll("\\s{2,}", " ").trim();
        String redacted = compact
                .replaceAll("(?i)https?://\\S+", "<redacted-url>")
                .replaceAll("(?i)(provider\\s*file\\s*id|providerFileId|fileId)\\s*[:=]\\s*[^\\s,;]+", "$1=<redacted>")
                .replaceAll("(?i)(provider\\s*flow\\s*id|providerFlowId|signFlowId)\\s*[:=]\\s*[^\\s,;]+", "$1=<redacted>")
                .replaceAll("(?i)(sign\\s*url|signUrl|downloadUrl|uploadUrl)\\s*[:=]\\s*[^\\s,;]+", "$1=<redacted>");
        if (redacted.length() <= PROVIDER_ERROR_MESSAGE_MAX_LENGTH) {
            return redacted;
        }
        return redacted.substring(0, PROVIDER_ERROR_MESSAGE_MAX_LENGTH) + "...";
    }

    private void classify(int statusCode) {
        if (statusCode >= 400) {
            if (statusCode >= 500) {
                throw EsignException.providerUnavailable();
            }
            throw EsignException.providerRejected();
        }
        if (statusCode < 200 || statusCode >= 300) {
            throw EsignException.providerUnavailable();
        }
    }

    private byte[] writeJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsBytes(payload);
        } catch (Exception exception) {
            throw EsignException.providerUnavailable();
        }
    }

    private static boolean shouldConvertToPdf(String contentType) {
        return DOCX_CONTENT_TYPE.equalsIgnoreCase(contentType);
    }

    private URI resolve(String path) {
        return properties.baseUrl().resolve(path);
    }

    private static String requiredText(JsonNode root, String... pointers) {
        for (String pointer : pointers) {
            JsonNode node = root.at(pointer);
            if (node.isTextual() && !node.asText().isBlank()) {
                return node.asText();
            }
        }
        throw EsignException.providerRejected();
    }

    private static java.util.Optional<String> optionalText(JsonNode root, String... pointers) {
        for (String pointer : pointers) {
            JsonNode node = root.at(pointer);
            if (node.isTextual() && !node.asText().isBlank()) {
                return java.util.Optional.of(node.asText());
            }
        }
        return java.util.Optional.empty();
    }

    private static int requiredInt(JsonNode root, String pointer) {
        JsonNode node = root.at(pointer);
        if (node.isIntegralNumber()) {
            return node.intValue();
        }
        throw EsignException.providerRejected();
    }

    private static Integer optionalInt(JsonNode root, String pointer) {
        JsonNode node = root.at(pointer);
        return node.isIntegralNumber() ? node.intValue() : null;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String filenameFromContentDisposition(String header) {
        int index = header.indexOf("filename=");
        return index < 0 ? "signed.pdf" : header.substring(index + "filename=".length()).replace("\"", "").trim();
    }

}
