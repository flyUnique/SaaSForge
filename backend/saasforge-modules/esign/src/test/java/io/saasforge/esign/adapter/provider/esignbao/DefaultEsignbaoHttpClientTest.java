package io.saasforge.esign.adapter.provider.esignbao;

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
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsExchange;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.ExtendedSSLSession;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.security.KeyStore;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DefaultEsignbaoHttpClientTest {

    private static final Instant FIXED_INSTANT = Instant.parse("2026-07-27T10:00:00Z");

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private HttpServer server;
    private URI baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {200, 500})
    void boundsOpenApiJsonForSuccessAndErrorResponses(int status) {
        server.createContext("/v3/files/file-upload-url", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(status, 0);
            try (var out = exchange.getResponseBody()) { out.write(new byte[4 * 1024 * 1024 + 1]); }
            catch (IOException cancelled) { /* bounded subscriber cancels the oversized response */ }
        });
        assertThatThrownBy(() -> uploadClient(new AtomicReference<>())
                .uploadLocalFile("document.pdf", "application/pdf", new byte[]{1}))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_UNAVAILABLE"));
    }

    @Test
    void scopedRequestUsesAnIndependentLeaseAtTheActualHttpsWire(@TempDir Path directory) throws Exception {
        TlsFixture tls = tlsFixture(directory, "localhost");
        HttpsServer https = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        https.setHttpsConfigurator(new HttpsConfigurator(tls.serverContext()));
        AtomicInteger wires = new AtomicInteger();
        AtomicInteger permits = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        AtomicBoolean denied = new AtomicBoolean();
        AtomicBoolean dropResponse = new AtomicBoolean();
        AtomicReference<String> signature = new AtomicReference<>();
        AtomicReference<String> target = new AtomicReference<>();
        AtomicReference<String> contentMd5 = new AtomicReference<>();
        AtomicReference<byte[]> payload = new AtomicReference<>();
        https.createContext("/v3/sign-flow/original/revoke", exchange -> {
            wires.incrementAndGet();
            payload.set(exchange.getRequestBody().readAllBytes());
            signature.set(exchange.getRequestHeaders().getFirst(EsignbaoRequestSigner.HEADER_SIGNATURE));
            contentMd5.set(exchange.getRequestHeaders().getFirst(EsignbaoRequestSigner.HEADER_CONTENT_MD5));
            target.set(exchange.getRequestHeaders().getFirst(EsignbaoRequestSigner.HEADER_APP_ID));
            if (dropResponse.get()) {
                exchange.close();
                return;
            }
            writeJson(exchange, "{\"code\":0,\"data\":{}}");
        });
        https.start();
        try {
            URI base = URI.create("https://localhost:" + https.getAddress().getPort());
            var client = new DefaultEsignbaoHttpClient(
                    new EsignbaoProperties(base, "provider-app", null, null, Duration.ofSeconds(2), Duration.ofMinutes(1)),
                    Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC), (uri, appId, method, path, body) -> {
                        assertThat(uri).isEqualTo(base.resolve("/v3/sign-flow/original/revoke"));
                        assertThat(appId).isEqualTo("provider-app");
                        assertThat(method).isEqualTo("POST");
                        assertThat(path).isEqualTo("/v3/sign-flow/original/revoke");
                        return new EsignbaoRequestAuthorization.Lease() {
                            @Override
                            public String signature() {
                                return new EsignbaoRequestSigner("fixture-key-v2").sign(method, path, body);
                            }

                            @Override
                            public Instant expiresAt() {
                                return FIXED_INSTANT.plusSeconds(2);
                            }

                            @Override
                            public void admit() {
                                permits.incrementAndGet();
                                if (denied.get()) throw EsignException.fileAccessDenied();
                            }

                            @Override
                            public void close() {
                                closed.incrementAndGet();
                            }
                        };
                    }, new EsignbaoOpenApiTransport(
                            new io.saasforge.common.http.BoundedPinnedHttpTransport(tls.clientContext()),
                            (host, timeout) -> List.of(InetAddress.getByName("127.0.0.1"))));
            client.revokeFlow("original");
            byte[] md5 = java.security.MessageDigest.getInstance("MD5").digest(payload.get());
            String base64Md5 = java.util.Base64.getEncoder().encodeToString(md5);
            String canonical = "POST\n*/*\n" + base64Md5
                    + "\napplication/json; charset=UTF-8\n\n/v3/sign-flow/original/revoke";
            var mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(
                    "fixture-key-v2".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            assertThat(signature).hasValue(java.util.Base64.getEncoder()
                    .encodeToString(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8))));
            assertThat(contentMd5).hasValue(base64Md5);
            assertThat(target).hasValue("provider-app");
            assertThat(wires).hasValue(1);
            assertThat(permits).hasValue(1);
            assertThat(closed).hasValue(1);

            denied.set(true);
            assertThatThrownBy(() -> client.revokeFlow("original"))
                    .isInstanceOfSatisfying(EsignException.class,
                            error -> assertThat(error.errorCode()).isEqualTo("ESIGN_FILE_ACCESS_DENIED"));
            assertThat(wires).hasValue(1);
            assertThat(permits).hasValue(2);
            assertThat(closed).hasValue(2);

            denied.set(false);
            dropResponse.set(true);
            assertThatThrownBy(() -> client.revokeFlow("original"))
                    .isInstanceOfSatisfying(EsignException.class,
                            error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_RESULT_UNKNOWN"));
            assertThat(wires).hasValue(2);
            assertThat(permits).hasValue(3);
            assertThat(closed).hasValue(3);
        } finally {
            https.stop(0);
        }
    }

    @Test
    void uploadsPdfThroughSignedUploadUrlThenProviderUploadUrl() throws Exception {
        AtomicReference<HttpExchange> uploadRequest = new AtomicReference<>();
        AtomicReference<byte[]> uploadRequestBody = new AtomicReference<>();
        AtomicReference<DefaultEsignbaoHttpClient.TransferRequest> transferRequest = new AtomicReference<>();
        server.createContext("/v3/files/file-upload-url", exchange -> {
            uploadRequest.set(exchange);
            uploadRequestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"fileUploadUrl\":"
                    + "\"https://upload.esign.test/upload-target\",\"fileId\":\"file-1\"}}");
        });

        EsignbaoUploadFileResult result = uploadClient(transferRequest)
                .uploadLocalFile("agreement.pdf", "application/pdf", new byte[] {1, 2, 3});

        assertThat(result.providerFileId()).isEqualTo("file-1");
        assertThat(uploadRequest.get().getRequestMethod()).isEqualTo("POST");
        assertThat(uploadRequest.get().getRequestURI().getPath()).isEqualTo("/v3/files/file-upload-url");
        assertThat(uploadRequest.get().getRequestHeaders().getFirst("X-Tsign-Open-Ca-Signature")).isNotBlank();
        assertThat(uploadRequest.get().getRequestHeaders().getFirst(EsignbaoRequestSigner.HEADER_AUTH_MODE))
                .isEqualTo(EsignbaoRequestSigner.AUTH_MODE_SIGNATURE);
        assertThat(uploadRequest.get().getRequestHeaders().getFirst(EsignbaoRequestSigner.HEADER_CA_TIMESTAMP))
                .isEqualTo(Long.toString(FIXED_INSTANT.toEpochMilli()));
        JsonNode payload = objectMapper.readTree(uploadRequestBody.get());
        assertThat(payload.at("/convertToPDF").asBoolean()).isFalse();
        assertThat(transferRequest.get().uri().getHost()).isEqualTo("upload.esign.test");
        assertThat(transferRequest.get().content()).containsExactly(1, 2, 3);
    }

    @Test
    void uploadsDocxWithProviderPdfConversionEnabled() throws Exception {
        AtomicReference<byte[]> uploadRequestBody = new AtomicReference<>();
        AtomicReference<DefaultEsignbaoHttpClient.TransferRequest> transferRequest = new AtomicReference<>();
        server.createContext("/v3/files/file-upload-url", exchange -> {
            uploadRequestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"fileUploadUrl\":"
                    + "\"https://upload.esign.test/upload-target\",\"fileId\":\"file-1\"}}");
        });

        uploadClient(transferRequest).uploadLocalFile(
                "agreement.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                new byte[] {1, 2, 3}
        );

        JsonNode payload = objectMapper.readTree(uploadRequestBody.get());
        assertThat(payload.at("/convertToPDF").asBoolean()).isTrue();
        assertThat(transferRequest.get().contentType()).contains("wordprocessingml");
    }

    @Test
    void acceptsProviderReturnedUploadHostWithoutPreconfiguredOssAllowlist() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> envelope = mock(HttpResponse.class);
        when(envelope.statusCode()).thenReturn(200);
        when(envelope.body()).thenReturn(("{\"code\":0,\"data\":{\"fileUploadUrl\":"
                + "\"https://dynamic-oss.esign.test/upload-target\",\"fileId\":\"file-1\"}}")
                .getBytes(StandardCharsets.UTF_8));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn((HttpResponse) envelope);
        AtomicReference<DefaultEsignbaoHttpClient.TransferRequest> transferRequest = new AtomicReference<>();
        DefaultEsignbaoHttpClient.TransferTransport transferTransport = (request, reader) -> {
            transferRequest.set(request);
            return reader.read(200, null, null, null, null, InputStream.nullInputStream());
        };
        DefaultEsignbaoHttpClient client = new DefaultEsignbaoHttpClient(
                httpClient,
                objectMapper,
                secureProperties(Set.of(), 1024),
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                host -> new InetAddress[] {InetAddress.getByName("1.1.1.1")},
                transferTransport
        );

        EsignbaoUploadFileResult result = client.uploadLocalFile(
                "confidential.pdf", "application/pdf", new byte[] {9, 8, 7});

        assertThat(result.providerFileId()).isEqualTo("file-1");
        assertThat(transferRequest.get().uri().getHost()).isEqualTo("dynamic-oss.esign.test");
        assertThat(transferRequest.get().approvedAddresses())
                .extracting(InetAddress::getHostAddress)
                .containsExactly("1.1.1.1");
        assertThat(transferRequest.get().content()).containsExactly(9, 8, 7);
    }

    @Test
    void rejectsUnsafeProviderUploadUrlBeforeSendingDocumentBytes() throws Exception {
        for (String uploadUrl : List.of(
                "https://169.254.169.254/latest/meta-data"
        )) {
            HttpClient httpClient = mock(HttpClient.class);
            @SuppressWarnings("unchecked")
            HttpResponse<byte[]> envelope = mock(HttpResponse.class);
            when(envelope.statusCode()).thenReturn(200);
            when(envelope.body()).thenReturn(("{\"code\":0,\"data\":{\"fileUploadUrl\":\""
                    + uploadUrl + "\",\"fileId\":\"file-1\"}}").getBytes(StandardCharsets.UTF_8));
            when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                    .thenReturn((HttpResponse) envelope);
            DefaultEsignbaoHttpClient client = secureClient(
                    httpClient,
                    secureProperties(Set.of("cdn.esign.test"), 1024),
                    host -> new InetAddress[] {InetAddress.getByName(host)}
            );

            assertThatThrownBy(() -> client.uploadLocalFile(
                    "confidential.pdf", "application/pdf", new byte[] {9, 8, 7}))
                    .isInstanceOfSatisfying(EsignException.class,
                            error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
            verify(httpClient, times(1)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        }
    }

    @Test
    void providerUploadPinsOneApprovedAddressWhileKeepingOriginalHttpsHost() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> envelope = mock(HttpResponse.class);
        when(envelope.statusCode()).thenReturn(200);
        when(envelope.body()).thenReturn(("{\"code\":0,\"data\":{\"fileUploadUrl\":"
                + "\"https://api.esign.test/upload-target\",\"fileId\":\"file-1\"}}").getBytes(StandardCharsets.UTF_8));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn((HttpResponse) envelope);
        AtomicInteger resolutions = new AtomicInteger();
        AtomicReference<DefaultEsignbaoHttpClient.TransferRequest> transferRequest = new AtomicReference<>();
        DefaultEsignbaoHttpClient.TransferTransport transferTransport = (request, reader) -> {
            transferRequest.set(request);
            return reader.read(200, null, null, null, null, InputStream.nullInputStream());
        };
        EsignbaoProperties properties = secureProperties(Set.of("cdn.esign.test"), 1024);
        DefaultEsignbaoHttpClient client = new DefaultEsignbaoHttpClient(
                httpClient,
                objectMapper,
                properties,
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                host -> new InetAddress[] {InetAddress.getByName(switch (resolutions.incrementAndGet()) {
                    case 1 -> "1.1.1.1";
                    case 2 -> "10.0.0.1";
                    default -> "8.8.8.8";
                })},
                transferTransport
        );

        EsignbaoUploadFileResult result = client.uploadLocalFile(
                "confidential.pdf", "application/pdf", new byte[] {9, 8, 7});

        assertThat(result.providerFileId()).isEqualTo("file-1");
        assertThat(resolutions).hasValue(1);
        assertThat(transferRequest.get().uri().getHost()).isEqualTo("api.esign.test");
        assertThat(transferRequest.get().approvedAddresses())
                .extracting(InetAddress::getHostAddress)
                .containsExactly("1.1.1.1");
        assertThat(transferRequest.get().content()).containsExactly(9, 8, 7);
        assertThat(transferRequest.get().tlsHandshakeTimeout()).isEqualTo(properties.requestTimeout());
        verify(httpClient, times(1)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void queriesFileUploadStatus() {
        server.createContext("/v3/files/file-1", exchange -> writeJson(exchange, "{\"code\":0,\"data\":{"
                + "\"fileId\":\"file-1\","
                + "\"fileStatus\":5,"
                + "\"fileDownloadUrl\":\"https://esign.example/file-1.pdf\","
                + "\"fileTotalPageCount\":3"
                + "}}"));

        EsignbaoFileStatusResult result = client().queryFileStatus("file-1");

        assertThat(result.providerFileId()).isEqualTo("file-1");
        assertThat(result.fileStatus()).isEqualTo(5);
        assertThat(result.fileDownloadUrl()).isEqualTo("https://esign.example/file-1.pdf");
        assertThat(result.fileTotalPageCount()).isEqualTo(3);
        assertThat(result.pdfReady()).isTrue();
    }

    @Test
    void createsFlowByFileWithConfiguredDocumentPayload() throws Exception {
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        server.createContext("/v3/sign-flow/create-by-file", exchange -> {
            requestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"signFlowId\":\"flow-1\"}}");
        });

        EsignbaoCreateFlowResult result = client(URI.create("https://portal.saasforge.test/esign/callback")).createFlow(new EsignbaoCreateFlowRequest(
                "Flow", "file-1", EsignSignMode.PARALLEL, true, List.of(applicationSigner()),
                List.of(applicationCoordinateField())));

        JsonNode payload = objectMapper.readTree(requestBody.get());
        assertThat(result.providerFlowId()).isEqualTo("flow-1");
        assertThat(payload.at("/docs/0/fileId").asText()).isEqualTo("file-1");
        assertThat(payload.at("/signFlowConfig/signFlowTitle").asText()).isEqualTo("Flow");
        assertThat(payload.at("/signFlowConfig/autoStart").asBoolean()).isTrue();
        assertThat(payload.at("/signFlowConfig/autoFinish").asBoolean()).isTrue();
        assertThat(payload.at("/signFlowConfig/notifyUrl").asText())
                .isEqualTo("https://portal.saasforge.test/esign/callback");
        assertThat(payload.at("/signers/0/signerType").asInt()).isZero();
        assertThat(payload.at("/signers/0/noticeConfig/noticeTypes").asText()).isEqualTo("1");
        assertThat(payload.at("/signers/0/signConfig/noticeTypes").isMissingNode()).isTrue();
        assertThat(payload.at("/signers/0/psnSignerInfo/psnAccount").asText()).isEqualTo("13800000000");
        assertThat(payload.at("/signers/0/psnSignerInfo/psnInfo/psnName").asText()).isEqualTo("张三");
        assertThat(payload.at("/signers/0/signFields/0/fileId").asText()).isEqualTo("file-1");
        assertThat(payload.at("/signers/0/signFields/0/signFieldType").asInt()).isZero();
        JsonNode signField = payload.at("/signers/0/signFields/0");
        assertThat(signField.at("/normalSignFieldConfig/signFieldStyle").asInt()).isEqualTo(1);
        assertThat(signField.at("/normalSignFieldConfig/signFieldPosition/positionPage").asText()).isEqualTo("2");
        assertThat(signField.at("/normalSignFieldConfig/signFieldPosition/positionX").isNumber()).isTrue();
        assertThat(signField.at("/normalSignFieldConfig/signFieldPosition/positionX").asDouble()).isEqualTo(123.4);
        assertThat(signField.at("/normalSignFieldConfig/signFieldPosition/positionY").isNumber()).isTrue();
        assertThat(signField.at("/normalSignFieldConfig/signFieldPosition/positionY").asDouble()).isEqualTo(456.7);
        assertThat(signField.at("/normalSignFieldConfig/signFieldWidth").isNumber()).isTrue();
        assertThat(signField.at("/normalSignFieldConfig/signFieldWidth").asDouble()).isEqualTo(120.0);
        assertThat(signField.at("/normalSignFieldConfig/signFieldHeight").isNumber()).isTrue();
        assertThat(signField.at("/normalSignFieldConfig/signFieldHeight").asDouble()).isEqualTo(60.0);
        assertThat(signField.has("positionType")).isFalse();
        assertThat(signField.has("pageNo")).isFalse();
        assertThat(signField.has("x")).isFalse();
        assertThat(signField.has("y")).isFalse();
        assertThat(signField.has("width")).isFalse();
        assertThat(signField.has("height")).isFalse();
        assertThat(signField.has("keyword")).isFalse();
        assertThat(payload.at("/signers/0/name").isMissingNode()).isTrue();
    }

    @Test
    void resolvesEveryPreviewKeywordPositionThroughTheFormalPositionMapper() {
        server.createContext("/v3/files/file-1/keyword-positions", exchange ->
                writeJson(exchange, "{\"code\":0,\"data\":{\"keywordPositions\":[{"
                        + "\"keyword\":\"Company Seal\",\"positions\":["
                        + "{\"pageNum\":2,\"coordinates\":[{\"positionX\":50,\"positionY\":100}]},"
                        + "{\"pageNum\":1,\"coordinates\":[{\"positionX\":100.25,\"positionY\":200.5},"
                        + "{\"positionX\":90,\"positionY\":300}]}]}]}}"));

        List<EsignbaoKeywordPositionResult> positions = client().resolveKeywordPositions(
                "file-1", List.of(new EsignKeywordQuery("company_seal", "Company Seal"))
        );

        assertThat(positions).containsExactly(
                new EsignbaoKeywordPositionResult(
                        "company_seal", 1, new java.math.BigDecimal("90"), new java.math.BigDecimal("300")
                ),
                new EsignbaoKeywordPositionResult(
                        "company_seal", 1, new java.math.BigDecimal("100.25"), new java.math.BigDecimal("200.5")
                ),
                new EsignbaoKeywordPositionResult(
                        "company_seal", 2, new java.math.BigDecimal("50"), new java.math.BigDecimal("100")
                )
        );
    }

    @Test
    void missingOrEmptyRequestedPreviewKeywordIsAValidatedZeroMatch() {
        server.createContext("/v3/files/file-1/keyword-positions", exchange ->
                writeJson(exchange, "{\"code\":0,\"data\":{\"keywordPositions\":[{"
                        + "\"keyword\":\"Empty\",\"positions\":[]}]}}"));

        List<EsignbaoKeywordPositionResult> positions = client().resolveKeywordPositions(
                "file-1",
                List.of(
                        new EsignKeywordQuery("missing", "Missing"),
                        new EsignKeywordQuery("empty", "Empty")
                )
        );

        assertThat(positions).isEmpty();
    }

    @Test
    void emptyCoordinatesAreAValidatedZeroMatchButMalformedPresentKeywordStillRejectsAtomically() {
        server.createContext("/v3/files/file-1/keyword-positions", exchange ->
                writeJson(exchange, "{\"code\":0,\"data\":{\"keywordPositions\":["
                        + "{\"keyword\":\"Empty\",\"positions\":[{\"pageNum\":1,\"coordinates\":[]}]},"
                        + "{\"keyword\":\"Broken\",\"positions\":[{\"pageNum\":2,\"coordinates\":["
                        + "{\"positionX\":30}]}]}]}}"));

        assertThatThrownBy(() -> client().resolveKeywordPositions("file-1", List.of(
                new EsignKeywordQuery("empty", "Empty"),
                new EsignKeywordQuery("broken", "Broken")
        )))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
    }

    @Test
    void rejectsPreviewKeywordNodeWithoutNonblankKeywordIdentity() {
        server.createContext("/v3/files/file-1/keyword-positions", exchange ->
                writeJson(exchange, "{\"code\":0,\"data\":{\"keywordPositions\":["
                        + "{\"positions\":[]}]}}"));

        assertKeywordEnvelopeRejected(List.of(new EsignKeywordQuery("seal", "Seal")));
    }

    @Test
    void rejectsDuplicatePreviewKeywordNodesInsteadOfUsingTheFirst() {
        server.createContext("/v3/files/file-1/keyword-positions", exchange ->
                writeJson(exchange, "{\"code\":0,\"data\":{\"keywordPositions\":["
                        + "{\"keyword\":\"Seal\",\"positions\":[]},"
                        + "{\"keyword\":\"Seal\",\"positions\":[]}]}}"));

        assertKeywordEnvelopeRejected(List.of(new EsignKeywordQuery("seal", "Seal")));
    }

    @Test
    void rejectsUnrequestedPreviewKeywordNodeInsteadOfSilentlyIgnoringIt() {
        server.createContext("/v3/files/file-1/keyword-positions", exchange ->
                writeJson(exchange, "{\"code\":0,\"data\":{\"keywordPositions\":["
                        + "{\"keyword\":\"Unknown\",\"positions\":[]}]}}"));

        assertKeywordEnvelopeRejected(List.of(new EsignKeywordQuery("seal", "Seal")));
    }

    @Test
    void revokesFlowWithBusinessCancellationReason() throws Exception {
        AtomicReference<HttpExchange> request = new AtomicReference<>();
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        server.createContext("/v3/sign-flow/flow-1/revoke", exchange -> {
            request.set(exchange);
            requestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{}}");
        });

        client().revokeFlow("flow-1");

        assertThat(request.get().getRequestMethod()).isEqualTo("POST");
        assertThat(request.get().getRequestHeaders().getFirst("X-Tsign-Open-Ca-Signature")).isNotBlank();
        assertThat(objectMapper.readTree(requestBody.get()).at("/revokeReason").asText())
                .isEqualTo("业务方取消合同");
    }

    @Test
    void createFlowSendsMultiplePersonalAndOrganizationSigners() throws Exception {
        AtomicReference<byte[]> keywordRequestBody = new AtomicReference<>();
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        server.createContext("/v3/files/file-1/keyword-positions", exchange -> {
            keywordRequestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"keywordPositions\":[{"
                    + "\"keyword\":\"Company Seal\",\"positions\":["
                    + "{\"pageNum\":2,\"coordinates\":[{\"positionX\":50,\"positionY\":100}]},"
                    + "{\"pageNum\":1,\"coordinates\":[{\"positionX\":100.25,\"positionY\":200.5},"
                    + "{\"positionX\":90,\"positionY\":300}]}]}]}}");
        });
        server.createContext("/v3/sign-flow/create-by-file", exchange -> {
            requestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"signFlowId\":\"flow-1\"}}");
        });

        client().createFlow(new EsignbaoCreateFlowRequest(
                "ES1",
                "file-1",
                EsignSignMode.SEQUENTIAL,
                true,
                List.of(personSigner("customer_1001", 1),
                        organizationSigner(
                                "company_2001", 2, "provider-org-2001", "provider-psn-2001", "13800000001")),
                List.of(
                        coordinateField(21L, 11L, "customer_signature"),
                        keywordField(22L, 12L, "company_seal", 2)
                )
        ));

        assertThat(keywordRequestBody.get()).isNotNull();
        JsonNode keywordPayload = objectMapper.readTree(keywordRequestBody.get());
        JsonNode payload = objectMapper.readTree(requestBody.get());
        assertThat(keywordPayload).isEqualTo(objectMapper.readTree("{\"keywords\":[\"Company Seal\"]}"));
        assertThat(payload.at("/signers")).hasSize(2);
        assertThat(payload.at("/signers/0/signerType").asInt()).isZero();
        assertThat(payload.at("/signers/0/signConfig/signOrder").asInt()).isEqualTo(1);
        assertThat(payload.at("/signers/0/noticeConfig/noticeTypes").asText()).isEqualTo("1");
        assertThat(payload.at("/signers/0/signConfig/noticeTypes").isMissingNode()).isTrue();
        assertThat(payload.at("/signers/0/signOrder").isMissingNode()).isTrue();
        assertThat(payload.at("/signers/0/psnSignerInfo/psnAccount").asText()).isEqualTo("13800000000");
        assertThat(payload.at("/signers/0/signFields/0/customBizNum").asText())
                .isEqualTo("lpx-esign-v1.Y3VzdG9tZXJfMTAwMQ.Y3VzdG9tZXJfc2lnbmF0dXJl");
        assertThat(payload.at("/signers/1/signerType").asInt()).isEqualTo(1);
        assertThat(payload.at("/signers/1/signConfig/signOrder").asInt()).isEqualTo(2);
        assertThat(payload.at("/signers/1/noticeConfig/noticeTypes").asText()).isEqualTo("1");
        assertThat(payload.at("/signers/1/signConfig/noticeTypes").isMissingNode()).isTrue();
        assertThat(payload.at("/signers/1/orgSignerInfo/orgId").asText()).isEqualTo("provider-org-2001");
        assertThat(payload.at("/signers/1/orgSignerInfo/orgName").isMissingNode()).isTrue();
        assertThat(payload.at("/signers/1/orgSignerInfo/orgInfo/orgIDCardNum").asText()).isEqualTo("91310000");
        assertThat(payload.at("/signers/1/orgSignerInfo/transactorInfo/psnId").asText())
                .isEqualTo("provider-psn-2001");
        assertThat(payload.at("/signers/1/orgSignerInfo/transactorInfo/psnAccount").isMissingNode()).isTrue();
        assertThat(payload.at("/signers/1/orgSignerInfo/transactorInfo/psnInfo/psnName").asText()).isEqualTo("Operator");
        JsonNode sealField = payload.at("/signers/1/signFields/0");
        assertThat(sealField.at("/signFieldType").asInt()).isZero();
        assertThat(sealField.at("/normalSignFieldConfig/signFieldStyle").asInt()).isEqualTo(1);
        assertThat(sealField.at("/normalSignFieldConfig/signFieldPosition/positionPage").asText()).isEqualTo("1");
        assertThat(sealField.at("/normalSignFieldConfig/signFieldPosition/positionX").decimalValue())
                .isEqualByComparingTo("110.75");
        assertThat(sealField.at("/normalSignFieldConfig/signFieldPosition/positionY").decimalValue())
                .isEqualByComparingTo("198.00");
        assertThat(sealField.at("/normalSignFieldConfig/signFieldWidth").decimalValue())
                .isEqualByComparingTo("120");
        assertThat(sealField.at("/normalSignFieldConfig/signFieldHeight").decimalValue())
                .isEqualByComparingTo("50");
        assertThat(sealField.at("/normalSignFieldConfig/assignedSealId").isMissingNode()).isTrue();
        assertThat(sealField.at("/keywordSignFieldConfig").isMissingNode()).isTrue();
        assertThat(sealField.at("/customBizNum").asText())
                .isEqualTo("lpx-esign-v1.Y29tcGFueV8yMDAx.Y29tcGFueV9zZWFs");
    }

    @Test
    void createFlowNormalizesChinaMobileAccount() throws Exception {
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        server.createContext("/v3/sign-flow/create-by-file", exchange -> {
            requestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"signFlowId\":\"flow-1\"}}");
        });

        client().createFlow(new EsignbaoCreateFlowRequest(
                "ES1",
                "file-1",
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 1, "+8613800000000", "customer@example.com")),
                List.of(applicationCoordinateField())
        ));

        JsonNode payload = objectMapper.readTree(requestBody.get());
        assertThat(payload.at("/signers/0/psnSignerInfo/psnAccount").asText()).isEqualTo("13800000000");
    }

    @Test
    void createFlowNormalizesOrganizationOperatorChinaMobileAccount() throws Exception {
        stubKeywordPosition("Company Seal", 3, "100.25", "200.5");
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        server.createContext("/v3/sign-flow/create-by-file", exchange -> {
            requestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"signFlowId\":\"flow-1\"}}");
        });

        client().createFlow(new EsignbaoCreateFlowRequest(
                "ES1",
                "file-1",
                EsignSignMode.PARALLEL,
                List.of(organizationSigner("company_2001", 1, null, "+8613800000001")),
                List.of(keywordField(22L, 12L, "company_seal"))
        ));

        JsonNode payload = objectMapper.readTree(requestBody.get());
        assertThat(payload.at("/signers/0/orgSignerInfo/transactorInfo/psnAccount").asText())
                .isEqualTo("13800000001");
    }

    @Test
    void createFlowKeepsOrganizationNameWhenTransactorIsAccountEvenIfOrganizationIdIsBound() throws Exception {
        stubKeywordPosition("Company Seal", 3, "100.25", "200.5");
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        server.createContext("/v3/sign-flow/create-by-file", exchange -> {
            requestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"signFlowId\":\"flow-1\"}}");
        });

        client().createFlow(new EsignbaoCreateFlowRequest(
                "ES1",
                "file-1",
                EsignSignMode.PARALLEL,
                List.of(organizationSigner("company_2001", 1, "provider-org-2001")),
                List.of(keywordField(22L, 12L, "company_seal"))
        ));

        JsonNode payload = objectMapper.readTree(requestBody.get());
        assertThat(payload.at("/signers/0/orgSignerInfo/orgId").isMissingNode()).isTrue();
        assertThat(payload.at("/signers/0/orgSignerInfo/orgName").asText()).isEqualTo("Example Limited");
        assertThat(payload.at("/signers/0/orgSignerInfo/transactorInfo/psnAccount").asText())
                .isEqualTo("13800000001");
        assertThat(payload.at("/signers/0/orgSignerInfo/transactorInfo/psnId").isMissingNode()).isTrue();
    }

    @Test
    void createFlowUsesOrganizationIdAndPsnIdWhenBothProviderIdsAreBound() throws Exception {
        stubKeywordPosition("Company Seal", 3, "100.25", "200.5");
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        server.createContext("/v3/sign-flow/create-by-file", exchange -> {
            requestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"signFlowId\":\"flow-1\"}}");
        });

        client().createFlow(new EsignbaoCreateFlowRequest(
                "ES1",
                "file-1",
                EsignSignMode.PARALLEL,
                List.of(organizationSigner(
                        "company_2001", 1, "provider-org-2001", "provider-psn-2001", "13800000001")),
                List.of(keywordField(22L, 12L, "company_seal"))
        ));

        JsonNode payload = objectMapper.readTree(requestBody.get());
        assertThat(payload.at("/signers/0/orgSignerInfo/orgId").asText()).isEqualTo("provider-org-2001");
        assertThat(payload.at("/signers/0/orgSignerInfo/orgName").isMissingNode()).isTrue();
        assertThat(payload.at("/signers/0/orgSignerInfo/transactorInfo/psnId").asText())
                .isEqualTo("provider-psn-2001");
        assertThat(payload.at("/signers/0/orgSignerInfo/transactorInfo/psnAccount").isMissingNode()).isTrue();
    }

    @Test
    void createFlowSetsAllParallelSignerOrdersToOne() throws Exception {
        stubKeywordPosition("Company Seal", 3, "100.25", "200.5");
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        server.createContext("/v3/sign-flow/create-by-file", exchange -> {
            requestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"signFlowId\":\"flow-1\"}}");
        });

        client().createFlow(new EsignbaoCreateFlowRequest(
                "ES1",
                "file-1",
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 2), organizationSigner("company_2001", 3)),
                List.of(
                        coordinateField(21L, 11L, "customer_signature"),
                        keywordField(22L, 12L, "company_seal")
                )
        ));

        JsonNode payload = objectMapper.readTree(requestBody.get());
        assertThat(payload.at("/signers/0/signConfig/signOrder").asInt()).isEqualTo(1);
        assertThat(payload.at("/signers/1/signConfig/signOrder").asInt()).isEqualTo(1);
    }

    @Test
    void createFlowMapsLegalRepresentativeAsOrganizationWithPersonalSignatureField() throws Exception {
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        server.createContext("/v3/sign-flow/create-by-file", exchange -> {
            requestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"signFlowId\":\"flow-1\"}}");
        });

        client().createFlow(new EsignbaoCreateFlowRequest(
                "ES1",
                "file-1",
                EsignSignMode.PARALLEL,
                List.of(legalRepresentativeSigner("legal_representative_3001", 1)),
                List.of(legalRepresentativeCoordinateField())
        ));

        JsonNode payload = objectMapper.readTree(requestBody.get());
        assertThat(payload.at("/signers/0/signerType").asInt()).isEqualTo(1);
        assertThat(payload.at("/signers/0/orgSignerInfo/orgName").asText()).isEqualTo("Example Limited");
        assertThat(payload.at("/signers/0/orgSignerInfo/orgInfo/orgIDCardNum").asText()).isEqualTo("91310000");
        assertThat(payload.at("/signers/0/orgSignerInfo/transactorInfo/psnAccount").asText()).isEqualTo("13800000002");
        assertThat(payload.at("/signers/0/orgSignerInfo/transactorInfo/psnInfo/psnName").asText())
                .isEqualTo("Legal Representative");
        assertThat(payload.at("/signers/0/signFields/0/signFieldType").asInt()).isZero();
    }

    @Test
    void createsSignUrlUsingSignerOperatorAndConfiguredTtl() throws Exception {
        AtomicReference<byte[]> requestBody = new AtomicReference<>();
        server.createContext("/v3/sign-flow/flow-1/sign-url", exchange -> {
            requestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"shortUrl\":\"https://esignbao.test/s/flow-1\"}}");
        });

        EsignbaoSignUrlResult result = client().fetchSignUrl("flow-1", applicationSigner());

        JsonNode payload = objectMapper.readTree(requestBody.get());
        assertThat(payload.at("/urlType").asInt()).isEqualTo(2);
        assertThat(payload.at("/clientType").asText()).isEqualTo("ALL");
        assertThat(payload.at("/needLogin").asBoolean()).isFalse();
        assertThat(payload.at("/operator/psnAccount").asText()).isEqualTo("13800000000");
        assertThat(result.expiresAt()).isEqualTo(Instant.parse("2026-07-27T10:30:00Z"));
    }

    @Test
    void fetchSignUrlUsesTheSameOrganizationIdentityPairAsCreateFlow() throws Exception {
        AtomicReference<byte[]> firstRequestBody = new AtomicReference<>();
        AtomicReference<byte[]> secondRequestBody = new AtomicReference<>();
        server.createContext("/v3/sign-flow/flow-org-1/sign-url", exchange -> {
            firstRequestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"shortUrl\":\"https://esignbao.test/s/flow-org-1\"}}");
        });
        server.createContext("/v3/sign-flow/flow-org-2/sign-url", exchange -> {
            secondRequestBody.set(exchange.getRequestBody().readAllBytes());
            writeJson(exchange, "{\"code\":0,\"data\":{\"shortUrl\":\"https://esignbao.test/s/flow-org-2\"}}");
        });

        client().fetchSignUrl("flow-org-1", organizationSigner("company_2001", 1, "provider-org-2001"));
        client().fetchSignUrl("flow-org-2", organizationSigner(
                "company_2002", 1, "provider-org-2002", "provider-psn-2002", "13800000001"));

        JsonNode firstPayload = objectMapper.readTree(firstRequestBody.get());
        JsonNode secondPayload = objectMapper.readTree(secondRequestBody.get());
        assertThat(firstPayload.at("/operator/psnAccount").asText()).isEqualTo("13800000001");
        assertThat(firstPayload.at("/operator/psnId").isMissingNode()).isTrue();
        assertThat(secondPayload.at("/operator/psnId").asText()).isEqualTo("provider-psn-2002");
        assertThat(secondPayload.at("/operator/psnAccount").isMissingNode()).isTrue();
        assertThat(firstPayload.at("/operator/psnInfo/psnName").asText()).isEqualTo("Operator");
        assertThat(firstPayload.at("/operator/orgId").isMissingNode()).isTrue();
        assertThat(firstPayload.at("/operator/orgIDCardNum").isMissingNode()).isTrue();
        assertThat(firstPayload.at("/organization/orgId").isMissingNode()).isTrue();
        assertThat(firstPayload.at("/organization/orgName").asText()).isEqualTo("Example Limited");
        assertThat(secondPayload.at("/organization/orgId").asText()).isEqualTo("provider-org-2002");
        assertThat(secondPayload.at("/organization/orgName").isMissingNode()).isTrue();
        assertThat(firstPayload.at("/organization/orgInfo/orgIDCardNum").asText()).isEqualTo("91310000");
    }

    @Test
    void rejectsCreateFlowWhenKeywordHasNoUsablePosition() {
        server.createContext("/v3/files/file-1/keyword-positions", exchange ->
                writeJson(exchange, "{\"code\":0,\"data\":{\"keywordPositions\":[{"
                        + "\"keyword\":\"Company Seal\",\"positions\":[]}]}}"));
        server.createContext("/v3/sign-flow/create-by-file", exchange ->
                writeJson(exchange, "{\"code\":0,\"data\":{\"signFlowId\":\"flow-1\"}}"));

        assertThatThrownBy(() -> client().createFlow(new EsignbaoCreateFlowRequest(
                "ES1",
                "file-1",
                EsignSignMode.SEQUENTIAL,
                List.of(organizationSigner("company_2001", 1, "provider-org-2001")),
                List.of(keywordField(22L, 12L, "company_seal"))
        )))
                .isInstanceOf(EsignException.class)
                .extracting(exception -> ((EsignException) exception).errorCode())
                .isEqualTo("ESIGN_PROVIDER_REJECTED");
    }

    @Test
    void rejectsOutOfRangeKeywordOccurrenceWithoutFallingBackToFirstMatch() {
        stubKeywordPosition("Company Seal", 3, "100.25", "200.5");
        server.createContext("/v3/sign-flow/create-by-file", exchange ->
                writeJson(exchange, "{\"code\":0,\"data\":{\"signFlowId\":\"flow-1\"}}"));

        assertThatThrownBy(() -> client().createFlow(new EsignbaoCreateFlowRequest(
                "ES1", "file-1", EsignSignMode.SEQUENTIAL,
                List.of(organizationSigner("company_2001", 1, "provider-org-2001")),
                List.of(keywordField(22L, 12L, "company_seal", 2))
        )))
                .isInstanceOf(EsignException.class)
                .extracting(exception -> ((EsignException) exception).errorCode())
                .isEqualTo("ESIGN_PROVIDER_REJECTED");
    }

    @Test
    void rejectsMalformedCoordinateInLaterKeywordInsteadOfReturningPartialMatches() {
        server.createContext("/v3/files/file-1/keyword-positions", exchange ->
                writeJson(exchange, "{\"code\":0,\"data\":{\"keywordPositions\":["
                        + "{\"keyword\":\"First\",\"positions\":[{\"pageNum\":1,\"coordinates\":["
                        + "{\"positionX\":10,\"positionY\":20}]}]},"
                        + "{\"keyword\":\"Second\",\"positions\":[{\"pageNum\":2,\"coordinates\":["
                        + "{\"positionX\":30}]}]}]}}"));

        assertThatThrownBy(() -> client().resolveKeywordPositions("file-1", List.of(
                new EsignKeywordQuery("first", "First"),
                new EsignKeywordQuery("second", "Second")
        )))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
    }

    @Test
    void mapsProviderFourHundredToNonRetryableRejection() {
        server.createContext("/v3/sign-flow/create-by-file", exchange -> {
            exchange.sendResponseHeaders(400, -1);
            exchange.close();
        });

        assertThatThrownBy(() -> client().createFlow(validRequest()))
                .isInstanceOf(EsignException.class)
                .hasMessageNotContaining("invalid signer")
                .extracting(exception -> ((EsignException) exception).errorCode())
                .isEqualTo("ESIGN_PROVIDER_REJECTED");
    }

    @Test
    void rejectsNonzeroProviderEnvelopeReturnedWithHttpSuccess() {
        server.createContext("/v3/sign-flow/create-by-file", exchange ->
                writeJson(exchange, "{\"code\":200,\"message\":\"invalid signer\",\"data\":{\"signFlowId\":\"flow-1\"}}"));

        assertThatThrownBy(() -> client().createFlow(validRequest()))
                .isInstanceOf(EsignException.class)
                .hasMessageContaining("eSign provider rejected request: code=200, message=invalid signer")
                .extracting(exception -> ((EsignException) exception).errorCode())
                .isEqualTo("ESIGN_PROVIDER_REJECTED");
    }

    @Test
    void providerRejectionMessageRedactsProviderIdentifiersAndUrls() {
        server.createContext("/v3/sign-flow/create-by-file", exchange ->
                writeJson(exchange, "{\"code\":200,\"message\":"
                        + "\"invalid providerFileId=file-123 at https://esign.example/sign?token=secret\","
                        + "\"data\":{\"signFlowId\":\"flow-1\"}}"));

        assertThatThrownBy(() -> client().createFlow(validRequest()))
                .isInstanceOf(EsignException.class)
                .hasMessageContaining("eSign provider rejected request: code=200")
                .hasMessageContaining("message=invalid providerFileId=<redacted> at <redacted-url>")
                .hasMessageNotContaining("file-123")
                .hasMessageNotContaining("token=secret")
                .extracting(exception -> ((EsignException) exception).errorCode())
                .isEqualTo("ESIGN_PROVIDER_REJECTED");
    }

    @Test
    void rejectsProviderEnvelopeWithoutRequiredCode() {
        server.createContext("/v3/sign-flow/create-by-file", exchange ->
                writeJson(exchange, "{\"data\":{\"signFlowId\":\"flow-1\"}}"));

        assertThatThrownBy(() -> client().createFlow(validRequest()))
                .isInstanceOf(EsignException.class)
                .extracting(exception -> ((EsignException) exception).errorCode())
                .isEqualTo("ESIGN_PROVIDER_REJECTED");
    }

    @Test
    void downloadsFirstSignedFileFromProviderReturnedHostThroughTheSameTrustedBoundedGuard() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> envelope = mock(HttpResponse.class);
        when(envelope.statusCode()).thenReturn(200);
        when(envelope.body()).thenReturn(("{\"code\":0,\"data\":{\"files\":[{\"downloadUrl\":"
                + "\"https://cdn.esign.test/signed-file\"}]}}").getBytes(StandardCharsets.UTF_8));
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> download = mock(HttpResponse.class);
        when(download.statusCode()).thenReturn(200);
        when(download.headers()).thenReturn(headers(Map.of(
                "Content-Type", List.of("application/zip"),
                "Content-Length", List.of("4")
        )));
        when(download.body()).thenReturn(new ByteArrayInputStream(new byte[] {'P', 'K', 3, 4}));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn((HttpResponse) envelope, (HttpResponse) download);
        EsignbaoProperties properties = secureProperties(Set.of(), 4);
        DefaultEsignbaoHttpClient client = secureClient(
                httpClient, properties, host -> new InetAddress[] {InetAddress.getByName("8.8.8.8")});

        EsignbaoSignedFileResult result = client.downloadSignedFile("flow-1");

        assertThat(result.filename()).isEqualTo("signed-flow-1.pdf");
        assertThat(result.contentType()).isEqualTo("application/zip");
        assertThat(result.content()).containsExactly('P', 'K', 3, 4);
    }

    @Test
    void rejectsEncodedFormalSignedDownloadAndClosesTheStream() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<byte[]> envelope = mock(HttpResponse.class);
        when(envelope.statusCode()).thenReturn(200);
        when(envelope.body()).thenReturn(("{\"code\":0,\"data\":{\"files\":[{\"downloadUrl\":"
                + "\"https://cdn.esign.test/signed-file\"}]}}"
        ).getBytes(StandardCharsets.UTF_8));
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> download = mock(HttpResponse.class);
        TrackingInputStream body = new TrackingInputStream(new byte[] {7, 8, 9});
        when(download.statusCode()).thenReturn(200);
        when(download.headers()).thenReturn(headers(Map.of(
                "Content-Type", List.of("application/pdf"),
                "Content-Encoding", List.of("br")
        )));
        when(download.body()).thenReturn(body);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn((HttpResponse) envelope, (HttpResponse) download);
        DefaultEsignbaoHttpClient client = secureClient(
                httpClient,
                secureProperties(Set.of("cdn.esign.test"), 1024),
                host -> new InetAddress[] {InetAddress.getByName("8.8.8.8")}
        );

        assertThatThrownBy(() -> client.downloadSignedFile("flow-1"))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        assertThat(body.closed).isTrue();
    }

    @Test
    void rejectsEncodedPreviewDownloadButAcceptsIdentityEncoding() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> gzipResponse = mock(HttpResponse.class);
        TrackingInputStream gzipBody = new TrackingInputStream(new byte[] {1, 2, 3});
        when(gzipResponse.statusCode()).thenReturn(200);
        when(gzipResponse.headers()).thenReturn(headers(Map.of(
                "Content-Type", List.of("application/pdf"),
                "Content-Encoding", List.of("gzip")
        )));
        when(gzipResponse.body()).thenReturn(gzipBody);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> identityResponse = mock(HttpResponse.class);
        when(identityResponse.statusCode()).thenReturn(200);
        when(identityResponse.headers()).thenReturn(headers(Map.of(
                "Content-Type", List.of("application/pdf"),
                "Content-Encoding", List.of("identity")
        )));
        when(identityResponse.body()).thenReturn(new ByteArrayInputStream(new byte[] {4, 5, 6}));
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> repeatedEncodingResponse = mock(HttpResponse.class);
        TrackingInputStream repeatedEncodingBody = new TrackingInputStream(new byte[] {7, 8, 9});
        when(repeatedEncodingResponse.statusCode()).thenReturn(200);
        when(repeatedEncodingResponse.headers()).thenReturn(headers(Map.of(
                "Content-Type", List.of("application/pdf"),
                "Content-Encoding", List.of("identity", "gzip")
        )));
        when(repeatedEncodingResponse.body()).thenReturn(repeatedEncodingBody);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(gzipResponse, identityResponse, repeatedEncodingResponse);
        DefaultEsignbaoHttpClient client = secureClient(
                httpClient,
                secureProperties(Set.of("cdn.esign.test"), 1024),
                host -> new InetAddress[] {InetAddress.getByName("1.1.1.1")}
        );

        assertThatThrownBy(() -> client.downloadFile(URI.create("https://cdn.esign.test/file.pdf")))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        assertThat(gzipBody.closed).isTrue();
        assertThat(client.downloadFile(URI.create("https://cdn.esign.test/file.pdf")).content())
                .containsExactly(4, 5, 6);
        assertThatThrownBy(() -> client.downloadFile(URI.create("https://cdn.esign.test/file.pdf")))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        assertThat(repeatedEncodingBody.closed).isTrue();
    }

    @Test
    void acceptsProviderReturnedDownloadHostWithoutPreconfiguredOssAllowlist() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        TrackingInputStream body = new TrackingInputStream(new byte[] {1, 2, 3});
        when(response.statusCode()).thenReturn(200);
        when(response.headers()).thenReturn(headers(Map.of("Content-Type", List.of("application/pdf"))));
        when(response.body()).thenReturn(body);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        DefaultEsignbaoHttpClient client = secureClient(
                httpClient,
                secureProperties(Set.of(), 1024),
                host -> new InetAddress[] {InetAddress.getByName("1.1.1.1")}
        );

        EsignbaoDownloadedFileResult result =
                client.downloadFile(URI.create("https://dynamic-oss.esign.test/file.pdf"));

        assertThat(result.content()).containsExactly(1, 2, 3);
        assertThat(body.closed).isTrue();
    }

    @Test
    void rejectsUnsafeDownloadTargetsBeforeNetworkAccess() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        EsignbaoProperties properties = secureProperties(Set.of("cdn.esign.test"), 1024);
        DefaultEsignbaoHttpClient publicResolver = secureClient(
                httpClient, properties, host -> new InetAddress[] {InetAddress.getByName("1.1.1.1")});

        for (URI uri : List.of(
                URI.create("http://cdn.esign.test/file.pdf"),
                URI.create("https://user@cdn.esign.test/file.pdf"),
                URI.create("https://cdn.esign.test:8443/file.pdf")
        )) {
            assertThatThrownBy(() -> publicResolver.downloadFile(uri))
                    .isInstanceOfSatisfying(EsignException.class,
                            error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        }

        for (String address : List.of(
                "0.1.2.3", "10.0.0.1", "100.64.0.1", "127.0.0.1", "169.254.1.1", "172.16.0.1",
                "192.0.0.1", "192.0.2.1", "192.31.196.1", "192.52.193.1", "192.168.0.1",
                "192.88.99.2", "192.175.48.1", "198.18.0.1", "198.51.100.1",
                "203.0.113.1", "224.0.0.1", "240.0.0.1", "::1", "fe80::1", "fec0::1",
                "fc00::1", "ff02::1", "64:ff9b::1", "2001::1", "2001:db8::1", "2002::1",
                "2620:4f:8000::1", "3ffe::1", "3fff::1", "3fff:1000::1"
        )) {
            DefaultEsignbaoHttpClient privateResolver = secureClient(
                    httpClient, properties, host -> new InetAddress[] {InetAddress.getByName(address)});
            assertThatThrownBy(() -> privateResolver.downloadFile(
                    URI.create("https://cdn.esign.test/file.pdf")))
                    .as("address %s", address)
                    .isInstanceOf(EsignException.class)
                    .extracting(error -> ((EsignException) error).errorCode())
                    .isEqualTo("ESIGN_PROVIDER_REJECTED");
        }
        DefaultEsignbaoHttpClient localhostClient = secureClient(
                httpClient,
                secureProperties(Set.of("localhost"), 1024),
                host -> new InetAddress[] {InetAddress.getByName("8.8.8.8")});
        assertThatThrownBy(() -> localhostClient.downloadFile(URI.create("https://localhost/file.pdf")))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        verify(httpClient, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void resolvesOnceThenPinsTheApprovedAddressWithoutFollowingHostileResolverChanges() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        TrackingInputStream body = new TrackingInputStream(new byte[] {1, 2, 3});
        when(response.statusCode()).thenReturn(200);
        when(response.headers()).thenReturn(headers(Map.of("Content-Type", List.of("application/pdf"))));
        when(response.body()).thenReturn(body);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        AtomicInteger resolutions = new AtomicInteger();
        DefaultEsignbaoHttpClient client = secureClient(
                httpClient,
                secureProperties(Set.of("cdn.esign.test"), 1024),
                host -> new InetAddress[] {InetAddress.getByName(
                        resolutions.incrementAndGet() == 1 ? "8.8.8.8" : "1.1.1.1")}
        );

        EsignbaoDownloadedFileResult result = client.downloadFile(URI.create("https://cdn.esign.test/file.pdf"));

        assertThat(result.content()).containsExactly(1, 2, 3);
        assertThat(body.closed).isTrue();
        assertThat(resolutions).hasValue(1);
    }

    @Test
    void pinnedDnsResolverReturnsDefensiveApprovedAddressesOnlyForTheOriginalAsciiHost() throws Exception {
        InetAddress approved = InetAddress.getByName("1.1.1.1");
        InetAddress ignoredSecondAddress = InetAddress.getByName("8.8.8.8");
        DefaultEsignbaoHttpClient.PinnedDnsResolver resolver =
                new DefaultEsignbaoHttpClient.PinnedDnsResolver(
                        "CDN.ESIGN.TEST", List.of(approved, ignoredSecondAddress));

        InetAddress[] first = resolver.resolve("cdn.esign.test");
        first[0] = InetAddress.getByName("10.0.0.1");

        assertThat(resolver.resolve("CDN.ESIGN.TEST")).containsExactly(approved);
        assertThat(resolver.resolveCanonicalHostname("cdn.esign.test")).isEqualTo("cdn.esign.test");
        assertThatThrownBy(() -> resolver.resolve("evil.example"))
                .isInstanceOf(java.net.UnknownHostException.class);
        assertThatThrownBy(() -> resolver.resolveCanonicalHostname("evil.example"))
                .isInstanceOf(java.net.UnknownHostException.class);
    }

    @Test
    void hardDeadlineIncludesBlockingHostResolution() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        EsignbaoProperties properties = new EsignbaoProperties(
                URI.create("https://api.esign.test"), "test-app", "test-secret", "callback-secret",
                Duration.ofMillis(100), Duration.ofMinutes(30), null,
                Set.of("cdn.esign.test"), Set.of(), 1024, Duration.ofMillis(100)
        );
        DefaultEsignbaoHttpClient client = secureClient(httpClient, properties, host -> {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new java.net.UnknownHostException("interrupted");
            }
            return new InetAddress[] {InetAddress.getByName("1.1.1.1")};
        });

        long started = System.nanoTime();
        assertThatThrownBy(() -> client.downloadFile(URI.create("https://cdn.esign.test/file.pdf")))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_UNAVAILABLE"));
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(750));
        verify(httpClient, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void defaultPinnedTransportAppliesOneHardDeadlineToSlowDripBody() throws Exception {
        server.createContext("/slow-drip", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/pdf");
            exchange.sendResponseHeaders(200, 0);
            try {
                for (int index = 0; index < 20; index++) {
                    exchange.getResponseBody().write(index);
                    exchange.getResponseBody().flush();
                    Thread.sleep(40);
                }
            } catch (IOException | InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        DefaultEsignbaoHttpClient.TransferRequest request = DefaultEsignbaoHttpClient.TransferRequest.get(
                URI.create("http://localhost:" + server.getAddress().getPort() + "/slow-drip"),
                List.of(InetAddress.getByName("127.0.0.1")),
                Duration.ofMillis(150),
                Duration.ofMillis(150)
        );

        long started = System.nanoTime();
        assertThatThrownBy(() -> new DefaultEsignbaoHttpClient.ApachePinnedTransferTransport().execute(
                request,
                (status, type, length, disposition, encoding, body) -> {
                    try (InputStream input = body) {
                        return new DefaultEsignbaoHttpClient.DownloadedResponse(type, null, input.readAllBytes());
                    }
                }
        )).isInstanceOf(IOException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(750));
    }

    @Test
    void defaultPinnedTransportCancelsStalledUploadWithinHardDeadline() throws Exception {
        AtomicInteger readBytes = new AtomicInteger();
        AtomicReference<Throwable> serverFailure = new AtomicReference<>();
        CountDownLatch requestHandlerStarted = new CountDownLatch(1);
        CountDownLatch requestStreamClosed = new CountDownLatch(1);
        CountDownLatch transferFinished = new CountDownLatch(1);
        AtomicReference<Throwable> transferFailure = new AtomicReference<>();
        Duration hardDeadline = Duration.ofSeconds(1);
        server.createContext("/stalled-upload", exchange -> {
            requestHandlerStarted.countDown();
            try {
                Thread.sleep(hardDeadline.plusMillis(500).toMillis());
                try (InputStream input = exchange.getRequestBody()) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        readBytes.addAndGet(read);
                        // Drain any bytes already accepted by the kernel before observing the closed socket.
                    }
                }
            } catch (IOException | InterruptedException exception) {
                serverFailure.set(exception);
                if (exception instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            } finally {
                requestStreamClosed.countDown();
                exchange.close();
            }
        });
        long started = System.nanoTime();
        DefaultEsignbaoHttpClient.TransferRequest request = DefaultEsignbaoHttpClient.TransferRequest.put(
                URI.create("http://localhost:" + server.getAddress().getPort() + "/stalled-upload"),
                List.of(InetAddress.getByName("127.0.0.1")),
                Duration.ofSeconds(5), Duration.ofMillis(150), "application/pdf", "test-md5",
                new byte[16 * 1024 * 1024],
                started + hardDeadline.toNanos()
        );

        Thread.startVirtualThread(() -> {
            try {
                new DefaultEsignbaoHttpClient.ApachePinnedTransferTransport().execute(
                        request,
                        (status, type, length, disposition, encoding, body) -> {
                            try (InputStream ignored = body) {
                                return new DefaultEsignbaoHttpClient.DownloadedResponse(null, null, new byte[0]);
                            }
                        }
                );
            } catch (Throwable exception) {
                transferFailure.set(exception);
            } finally {
                transferFinished.countDown();
            }
        });

        assertThat(requestHandlerStarted.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(transferFinished.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(transferFailure.get()).isInstanceOf(IOException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        assertThat(requestStreamClosed.await(2, TimeUnit.SECONDS))
                .as("readBytes=%s serverFailure=%s", readBytes.get(), serverFailure.get())
                .isTrue();
    }

    @Test
    void defaultPinnedTlsUsesOriginalHostnameSniAndIgnoresSystemProxy(@TempDir Path temporaryDirectory)
            throws Exception {
        TlsFixture tls = tlsFixture(temporaryDirectory, "cdn.esign.test");
        HttpsServer httpsServer = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpsServer.setHttpsConfigurator(new HttpsConfigurator(tls.serverContext()));
        AtomicReference<String> hostHeader = new AtomicReference<>();
        AtomicReference<String> sniHost = new AtomicReference<>();
        httpsServer.createContext("/tls.pdf", exchange -> {
            HttpsExchange httpsExchange = (HttpsExchange) exchange;
            hostHeader.set(exchange.getRequestHeaders().getFirst("Host"));
            if (httpsExchange.getSSLSession() instanceof ExtendedSSLSession session) {
                session.getRequestedServerNames().stream()
                        .filter(SNIHostName.class::isInstance)
                        .map(SNIHostName.class::cast)
                        .map(SNIHostName::getAsciiName)
                        .findFirst()
                        .ifPresent(sniHost::set);
            }
            byte[] pdf = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
            exchange.getResponseHeaders().set("Content-Type", "application/pdf");
            exchange.sendResponseHeaders(200, pdf.length);
            exchange.getResponseBody().write(pdf);
            exchange.close();
        });
        httpsServer.start();
        String previousProxyHost = System.getProperty("https.proxyHost");
        String previousProxyPort = System.getProperty("https.proxyPort");
        System.setProperty("https.proxyHost", "127.0.0.1");
        System.setProperty("https.proxyPort", "1");
        try {
            int port = httpsServer.getAddress().getPort();
            DefaultEsignbaoHttpClient.ApachePinnedTransferTransport transport =
                    new DefaultEsignbaoHttpClient.ApachePinnedTransferTransport(tls.clientContext());
            DefaultEsignbaoHttpClient.TransferRequest valid = DefaultEsignbaoHttpClient.TransferRequest.get(
                    URI.create("https://cdn.esign.test:" + port + "/tls.pdf"),
                    List.of(InetAddress.getByName("127.0.0.1")), Duration.ofSeconds(2), Duration.ofSeconds(2));

            DefaultEsignbaoHttpClient.DownloadedResponse response = transport.execute(
                    valid,
                    (status, type, length, disposition, encoding, body) -> {
                        try (InputStream input = body) {
                            return new DefaultEsignbaoHttpClient.DownloadedResponse(type, null, input.readAllBytes());
                        }
                    }
            );

            assertThat(response.content()).startsWith("%PDF".getBytes(StandardCharsets.US_ASCII));
            assertThat(hostHeader).hasValue("cdn.esign.test:" + port);
            assertThat(sniHost).hasValue("cdn.esign.test");
            DefaultEsignbaoHttpClient.TransferRequest wrongSan = DefaultEsignbaoHttpClient.TransferRequest.get(
                    URI.create("https://wrong.esign.test:" + port + "/tls.pdf"),
                    List.of(InetAddress.getByName("127.0.0.1")), Duration.ofSeconds(2), Duration.ofSeconds(2));
            assertThatThrownBy(() -> transport.execute(
                    wrongSan,
                    (status, type, length, disposition, encoding, body) -> {
                        try (InputStream input = body) {
                            return new DefaultEsignbaoHttpClient.DownloadedResponse(type, null, input.readAllBytes());
                        }
                    }
            )).isInstanceOf(IOException.class);
        } finally {
            restoreSystemProperty("https.proxyHost", previousProxyHost);
            restoreSystemProperty("https.proxyPort", previousProxyPort);
            httpsServer.stop(0);
        }
    }

    @Test
    void defaultPinnedTransportKeepsOriginalAuthorityAndDoesNotFollowRedirects() throws Exception {
        AtomicBoolean redirectTargetReached = new AtomicBoolean();
        AtomicReference<String> originalHostHeader = new AtomicReference<>();
        server.createContext("/transfer-start", exchange -> {
            originalHostHeader.set(exchange.getRequestHeaders().getFirst("Host"));
            exchange.getResponseHeaders().set("Location", "/transfer-target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/transfer-target", exchange -> {
            redirectTargetReached.set(true);
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        URI originalUri = URI.create("http://localhost:" + server.getAddress().getPort() + "/transfer-start");
        DefaultEsignbaoHttpClient.TransferRequest request = DefaultEsignbaoHttpClient.TransferRequest.get(
                originalUri,
                List.of(InetAddress.getByName("127.0.0.1")),
                Duration.ofSeconds(2),
                Duration.ofSeconds(2)
        );

        DefaultEsignbaoHttpClient.DownloadedResponse response =
                new DefaultEsignbaoHttpClient.ApachePinnedTransferTransport().execute(
                        request,
                        (status, contentType, contentLength, disposition, contentEncoding, body) -> {
                            try (InputStream input = body) {
                                return new DefaultEsignbaoHttpClient.DownloadedResponse(
                                        Integer.toString(status), null, input.readAllBytes());
                            }
                        }
                );

        assertThat(response.contentType()).isEqualTo("302");
        assertThat(originalHostHeader.get()).isEqualTo("localhost:" + server.getAddress().getPort());
        assertThat(redirectTargetReached).isFalse();
    }

    @Test
    void defaultPinnedTransportDoesNotRetryProviderFailures() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        server.createContext("/no-retry", exchange -> {
            attempts.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        DefaultEsignbaoHttpClient.TransferRequest request = DefaultEsignbaoHttpClient.TransferRequest.get(
                URI.create("http://localhost:" + server.getAddress().getPort() + "/no-retry"),
                List.of(InetAddress.getByName("127.0.0.1")),
                Duration.ofSeconds(2), Duration.ofSeconds(2));

        DefaultEsignbaoHttpClient.DownloadedResponse response =
                new DefaultEsignbaoHttpClient.ApachePinnedTransferTransport().execute(
                        request,
                        (status, type, length, disposition, encoding, body) -> {
                            try (InputStream ignored = body) {
                                return new DefaultEsignbaoHttpClient.DownloadedResponse(
                                        Integer.toString(status), null, new byte[0]);
                            }
                        });

        assertThat(response.contentType()).isEqualTo("503");
        assertThat(attempts).hasValue(1);
    }

    @Test
    void defaultPinnedTransportPutsOnlyTheProvidedContentToTheOriginalAuthority() throws Exception {
        AtomicReference<String> hostHeader = new AtomicReference<>();
        AtomicReference<String> contentMd5 = new AtomicReference<>();
        AtomicReference<byte[]> received = new AtomicReference<>();
        server.createContext("/pinned-upload", exchange -> {
            hostHeader.set(exchange.getRequestHeaders().getFirst("Host"));
            contentMd5.set(exchange.getRequestHeaders().getFirst(EsignbaoRequestSigner.HEADER_CONTENT_MD5));
            received.set(exchange.getRequestBody().readAllBytes());
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        URI originalUri = URI.create("http://localhost:" + server.getAddress().getPort() + "/pinned-upload");
        byte[] confidentialContent = new byte[] {9, 8, 7};
        DefaultEsignbaoHttpClient.TransferRequest request = DefaultEsignbaoHttpClient.TransferRequest.put(
                originalUri,
                List.of(InetAddress.getByName("127.0.0.1")),
                Duration.ofSeconds(2),
                Duration.ofSeconds(2),
                "application/pdf",
                "test-md5",
                confidentialContent
        );

        new DefaultEsignbaoHttpClient.ApachePinnedTransferTransport().execute(
                request,
                (status, contentType, contentLength, disposition, contentEncoding, body) -> {
                    try (InputStream ignored = body) {
                        assertThat(status).isEqualTo(200);
                        return new DefaultEsignbaoHttpClient.DownloadedResponse(null, null, new byte[0]);
                    }
                }
        );

        assertThat(hostHeader.get()).isEqualTo("localhost:" + server.getAddress().getPort());
        assertThat(contentMd5.get()).isEqualTo("test-md5");
        assertThat(received.get()).containsExactly(confidentialContent);
    }

    @Test
    void boundsActualDownloadBytesAndAlwaysClosesTheStream() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        TrackingInputStream body = new TrackingInputStream(new byte[] {1, 2, 3, 4, 5});
        when(response.statusCode()).thenReturn(200);
        when(response.headers()).thenReturn(headers(Map.of("Content-Type", List.of("application/pdf"))));
        when(response.body()).thenReturn(body);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        DefaultEsignbaoHttpClient client = secureClient(
                httpClient,
                secureProperties(Set.of("cdn.esign.test"), 4),
                host -> new InetAddress[] {InetAddress.getByName("1.1.1.1")}
        );

        assertThatThrownBy(() -> client.downloadFile(URI.create("https://cdn.esign.test/file.pdf")))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        assertThat(body.closed).isTrue();
    }

    @Test
    void rejectsOversizedContentLengthAndClosesTheStreamWithoutReadingIt() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        TrackingInputStream body = new TrackingInputStream(new byte[] {1, 2, 3, 4, 5});
        when(response.statusCode()).thenReturn(200);
        when(response.headers()).thenReturn(headers(Map.of(
                "Content-Type", List.of("application/pdf"),
                "Content-Length", List.of("5")
        )));
        when(response.body()).thenReturn(body);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        DefaultEsignbaoHttpClient client = secureClient(
                httpClient,
                secureProperties(Set.of("cdn.esign.test"), 4),
                host -> new InetAddress[] {InetAddress.getByName("1.1.1.1")}
        );

        assertThatThrownBy(() -> client.downloadFile(URI.create("https://cdn.esign.test/file.pdf")))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        assertThat(body.closed).isTrue();
        assertThat(body.available()).isEqualTo(5);
    }

    @Test
    void rejectsNonPdfDownloadContentTypeAndClosesTheStream() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        @SuppressWarnings("unchecked")
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        TrackingInputStream body = new TrackingInputStream("<html>login</html>".getBytes(StandardCharsets.UTF_8));
        when(response.statusCode()).thenReturn(200);
        when(response.headers()).thenReturn(headers(Map.of("Content-Type", List.of("text/html"))));
        when(response.body()).thenReturn(body);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        DefaultEsignbaoHttpClient client = secureClient(
                httpClient,
                secureProperties(Set.of("cdn.esign.test"), 1024),
                host -> new InetAddress[] {InetAddress.getByName("8.8.8.8")}
        );

        assertThatThrownBy(() -> client.downloadFile(URI.create("https://cdn.esign.test/file.pdf")))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
        assertThat(body.closed).isTrue();
        assertThat(body.available()).isEqualTo("<html>login</html>".length());
    }

    @Test
    void redactsSecretsInProviderPropertiesToString() {
        EsignbaoProperties properties = new EsignbaoProperties(baseUrl, "test-app", "app-secret", "callback-secret",
                Duration.ofSeconds(5), Duration.ofMinutes(30));

        assertThat(properties.toString()).doesNotContain("app-secret", "callback-secret");
    }

    @Test
    void rejectsZeroOrNegativeProviderTimeouts() {
        assertThatThrownBy(() -> new EsignbaoProperties(
                baseUrl, "test-app", "app-secret", "callback-secret",
                Duration.ZERO, Duration.ofMinutes(30)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EsignbaoProperties(
                baseUrl, "test-app", "app-secret", "callback-secret",
                Duration.ofSeconds(-1), Duration.ofMinutes(30)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EsignbaoProperties(
                baseUrl, "test-app", "app-secret", "callback-secret",
                Duration.ofSeconds(1), Duration.ofMinutes(30), null,
                Set.of(), Set.of(), 1024, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void redactsProviderFileReferencesAndDownloadUrlsFromInternalResultStrings() {
        assertThat(new EsignbaoUploadFileResult("provider-secret-42").toString())
                .doesNotContain("provider-secret-42");
        assertThat(new EsignbaoFileStatusResult(
                "provider-secret-42",
                5,
                "https://cdn.esign.test/private/download-token",
                2
        ).toString()).doesNotContain(
                "provider-secret-42", "cdn.esign.test", "private/download-token");
        assertThat(DefaultEsignbaoHttpClient.TransferRequest.put(
                URI.create("https://cdn.esign.test/private/upload-token"),
                List.of(InetAddress.getLoopbackAddress()),
                Duration.ofSeconds(1),
                Duration.ofSeconds(1),
                "application/pdf",
                "sensitive-md5",
                new byte[] {7, 8, 9}
        ).toString()).doesNotContain("cdn.esign.test", "private/upload-token", "sensitive-md5", "7, 8, 9");
    }

    @Test
    void redactsSignerAndSignFieldsInCreateFlowRequestToString() {
        EsignSigner signer = applicationSigner().markSignUrlReady(
                "provider-signer-1", "provider-account-1", null, "https://esignbao.test/signed-url", FIXED_INSTANT, FIXED_INSTANT);
        EsignbaoCreateFlowRequest request = new EsignbaoCreateFlowRequest(
                "Flow", "file-1", EsignSignMode.PARALLEL, List.of(signer),
                List.of(applicationCoordinateField()));

        assertThat(request.toString()).doesNotContain(
                "file-1", "13800000000", "positionType", "123.40", "https://esignbao.test/signed-url"
        );
    }

    private DefaultEsignbaoHttpClient client() {
        return client(null);
    }

    private DefaultEsignbaoHttpClient client(URI notifyUrl) {
        return new DefaultEsignbaoHttpClient(HttpClient.newHttpClient(), objectMapper,
                new EsignbaoProperties(baseUrl, "test-app", "test-secret", "callback-secret", Duration.ofSeconds(5),
                        Duration.ofMinutes(30), notifyUrl),
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC));
    }

    private DefaultEsignbaoHttpClient uploadClient(
            AtomicReference<DefaultEsignbaoHttpClient.TransferRequest> capturedRequest
    ) throws Exception {
        EsignbaoProperties properties = new EsignbaoProperties(
                baseUrl,
                "test-app",
                "test-secret",
                "callback-secret",
                Duration.ofSeconds(5),
                Duration.ofMinutes(30),
                null,
                Set.of(),
                Set.of("upload.esign.test"),
                1024,
                Duration.ofSeconds(3)
        );
        DefaultEsignbaoHttpClient.TransferTransport transport = (request, reader) -> {
            capturedRequest.set(request);
            return reader.read(200, null, null, null, null, InputStream.nullInputStream());
        };
        return new DefaultEsignbaoHttpClient(
                HttpClient.newHttpClient(),
                objectMapper,
                properties,
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC),
                host -> new InetAddress[] {InetAddress.getByName("1.1.1.1")},
                transport
        );
    }

    private DefaultEsignbaoHttpClient secureClient(
            HttpClient httpClient,
            EsignbaoProperties properties,
            DefaultEsignbaoHttpClient.HostResolver resolver
    ) {
        return new DefaultEsignbaoHttpClient(
                httpClient, objectMapper, properties, Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC), resolver);
    }

    private EsignbaoProperties secureProperties(Set<String> allowedDownloadHosts, long maxDownloadBytes) {
        return new EsignbaoProperties(
                URI.create("https://api.esign.test"), "test-app", "test-secret", "callback-secret",
                Duration.ofSeconds(5), Duration.ofMinutes(30), null, allowedDownloadHosts, maxDownloadBytes
        );
    }

    private static HttpHeaders headers(Map<String, List<String>> values) {
        return HttpHeaders.of(values, (name, value) -> true);
    }

    private static TlsFixture tlsFixture(Path directory, String dnsName) throws Exception {
        Path keyStorePath = directory.resolve("transfer-test.p12");
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        Process process = new ProcessBuilder(
                keytool, "-genkeypair", "-alias", "server", "-keyalg", "RSA", "-keysize", "2048",
                "-storetype", "PKCS12", "-keystore", keyStorePath.toString(), "-storepass", "changeit",
                "-keypass", "changeit", "-dname", "CN=" + dnsName, "-ext", "SAN=dns:" + dnsName,
                "-validity", "1", "-noprompt"
        ).redirectErrorStream(true).start();
        byte[] output = process.getInputStream().readAllBytes();
        assertThat(process.waitFor()).as(new String(output, StandardCharsets.UTF_8)).isZero();

        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (FileInputStream input = new FileInputStream(keyStorePath.toFile())) {
            keyStore.load(input, "changeit".toCharArray());
        }
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keyStore, "changeit".toCharArray());
        TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(keyStore);
        SSLContext serverContext = SSLContext.getInstance("TLS");
        serverContext.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);
        SSLContext clientContext = SSLContext.getInstance("TLS");
        clientContext.init(null, trustManagers.getTrustManagers(), null);
        return new TlsFixture(serverContext, clientContext);
    }

    private static void restoreSystemProperty(String name, String previousValue) {
        if (previousValue == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, previousValue);
        }
    }

    private record TlsFixture(SSLContext serverContext, SSLContext clientContext) {
    }

    private static final class TrackingInputStream extends ByteArrayInputStream {

        private final AtomicBoolean closed = new AtomicBoolean();

        private TrackingInputStream(byte[] content) {
            super(content);
        }

        @Override
        public void close() throws IOException {
            closed.set(true);
            super.close();
        }
    }

    private EsignbaoCreateFlowRequest validRequest() {
        return new EsignbaoCreateFlowRequest(
                "Flow", "file-1", EsignSignMode.PARALLEL, List.of(applicationSigner()),
                List.of(applicationCoordinateField()));
    }

    private EsignSigner applicationSigner() {
        return personSigner("customer_1001", 1);
    }

    private EsignSignField applicationCoordinateField() {
        return EsignSignField.create(
                21L, 10L, 1L, 20L, 11L, "customer_signature", EsignSignAction.PERSON_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE, 2, "123.40", "456.70", "120.00", "60.00", null,
                null, null, null, FIXED_INSTANT
        );
    }

    private EsignSigner personSigner(String signerKey, int signOrder) {
        return personSigner(signerKey, signOrder, "13800000000", null);
    }

    private EsignSigner personSigner(String signerKey, int signOrder, String mobile, String email) {
        return EsignSigner.create(
                11L, 10L, 1L, 20L, signerKey, EsignSignerType.PERSON, "CUSTOMER", "张三", mobile,
                email, null, null, null, null, null, "customer", "1001", signOrder, true, null, null, null,
                FIXED_INSTANT
        );
    }

    private EsignSigner organizationSigner(String signerKey, int signOrder) {
        return organizationSigner(signerKey, signOrder, null);
    }

    private EsignSigner organizationSigner(String signerKey, int signOrder, String providerOrganizationId) {
        return organizationSigner(signerKey, signOrder, providerOrganizationId, "13800000001");
    }

    private EsignSigner organizationSigner(
            String signerKey,
            int signOrder,
            String providerOrganizationId,
            String operatorMobile
    ) {
        return organizationSigner(signerKey, signOrder, providerOrganizationId, null, operatorMobile);
    }

    private EsignSigner organizationSigner(
            String signerKey,
            int signOrder,
            String providerOrganizationId,
            String providerAccountId,
            String operatorMobile
    ) {
        return EsignSigner.create(
                12L, 10L, 1L, 20L, signerKey, EsignSignerType.ORGANIZATION, "COMPANY", null, null,
                null, "Example Limited", "91310000", null, "Operator", operatorMobile, "company", "2001",
                signOrder, true, providerAccountId, providerOrganizationId, "provider-seal-2001", FIXED_INSTANT
        );
    }

    private EsignSigner legalRepresentativeSigner(String signerKey, int signOrder) {
        return EsignSigner.create(
                13L, 10L, 1L, 20L, signerKey, EsignSignerType.LEGAL_REPRESENTATIVE, "LEGAL_REPRESENTATIVE",
                null, null, null, "Example Limited", "91310000", "Legal Representative", null, "13800000002",
                "company", "3001", signOrder, true, null, null, null, FIXED_INSTANT
        );
    }

    private EsignSignField coordinateField(Long id, Long signerId, String fieldKey) {
        return EsignSignField.create(
                id, 10L, 1L, 20L, signerId, fieldKey, EsignSignAction.PERSON_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE, 1, "100", "200", "120", "50", null, null, null,
                null, FIXED_INSTANT
        );
    }

    private EsignSignField legalRepresentativeCoordinateField() {
        return EsignSignField.create(
                23L, 10L, 1L, 20L, 13L, "legal_representative_signature", EsignSignAction.LEGAL_REP_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE, 1, "100", "200", "120", "50", null, null, null,
                null, FIXED_INSTANT
        );
    }

    private EsignSignField keywordField(Long id, Long signerId, String fieldKey) {
        return keywordField(id, signerId, fieldKey, 1);
    }

    private EsignSignField keywordField(Long id, Long signerId, String fieldKey, int occurrence) {
        return EsignSignField.create(
                id, 10L, 1L, 20L, signerId, fieldKey, EsignSignAction.ORG_SEAL,
                EsignSignFieldPositionType.KEYWORD, null, null, null, "120", "50", "Company Seal", "10.5", "-2.5",
                occurrence, FIXED_INSTANT
        );
    }

    private void stubKeywordPosition(String keyword, int pageNum, String positionX, String positionY) {
        server.createContext("/v3/files/file-1/keyword-positions", exchange -> writeJson(exchange,
                "{\"code\":0,\"data\":{\"keywordPositions\":[{\"keyword\":\"" + keyword
                        + "\",\"positions\":[{\"pageNum\":" + pageNum + ",\"coordinates\":[{"
                        + "\"positionX\":" + positionX + ",\"positionY\":" + positionY + "}]}]}]}}"));
    }

    private void assertKeywordEnvelopeRejected(List<EsignKeywordQuery> queries) {
        assertThatThrownBy(() -> client().resolveKeywordPositions("file-1", queries))
                .isInstanceOfSatisfying(EsignException.class,
                        error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_REJECTED"));
    }

    private void writeJson(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
