package io.saasforge.esign.adapter.provider.esignbao;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.common.http.BoundedPinnedHttpTransport;
import io.saasforge.testsupport.ControlledHttpsIdentity;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CopyOnWriteArrayList;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class ControlledEsignbaoNativePeer implements AutoCloseable {
    public record Request(String method, String path, boolean signatureValid, boolean md5Valid, String providerAppId) { }

    private final ControlledHttpsIdentity identity = ControlledHttpsIdentity.create(List.of("esignbao-fixture.test"));
    private final HttpsServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private volatile boolean loseResponse;
    private volatile boolean archiveDownloads;
    private volatile boolean failBeforeTransfer;
    private volatile boolean losePutResponse;
    private volatile CountDownLatch creationReceived;
    private volatile CountDownLatch releaseCreation;
    private volatile String createdFlow = "prepared-flow";
    private final AtomicReference<Runnable> beforeTransfer = new AtomicReference<>();
    private final AtomicInteger allocations = new AtomicInteger();
    private final Map<String, Boolean> conversion = new ConcurrentHashMap<>();
    private final Map<String, Boolean> uploaded = new ConcurrentHashMap<>();
    private final byte[] pdf = pdf();

    public ControlledEsignbaoNativePeer(String signingKey) throws Exception {
        server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(identity.sslContext()));
        server.createContext("/", exchange -> {
            try (exchange) {
                byte[] body = exchange.getRequestBody().readAllBytes();
                var headers = exchange.getRequestHeaders();
                String method = exchange.getRequestMethod();
                String path = exchange.getRequestURI().getRawPath();
                String contentType = headers.getFirst("Content-Type");
                String accept = headers.getFirst("Accept");
                String md5 = Base64.getEncoder().encodeToString(MessageDigest.getInstance("MD5").digest(body));
                var mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(signingKey.getBytes(UTF_8), "HmacSHA256"));
                String canonical = method + "\n" + accept + "\n" + md5 + "\n" + contentType + "\n\n" + path;
                String signature = Base64.getEncoder().encodeToString(mac.doFinal(canonical.getBytes(UTF_8)));
                boolean valid = signature.equals(headers.getFirst("X-Tsign-Open-Ca-Signature"));
                requests.add(new Request(method, path, valid, md5.equals(headers.getFirst("Content-MD5")),
                        headers.getFirst("X-Tsign-Open-App-Id")));
                if (loseResponse) return;
                if ("PUT".equals(method) && path.startsWith("/transfer/")) {
                    uploaded.put(path.substring("/transfer/".length()), true);
                    if (losePutResponse) return;
                    exchange.sendResponseHeaders(200, -1);
                    return;
                }
                if ("GET".equals(method) && path.startsWith("/download/")) {
                    exchange.getResponseHeaders().set("Content-Type", path.equals("/download/signed")
                            ? "Application/PDF; charset=binary" : "application/pdf");
                    exchange.sendResponseHeaders(200, pdf.length);
                    exchange.getResponseBody().write(pdf);
                    return;
                }
                boolean archive = path.endsWith("/file-download-url");
                String envelope;
                if ("/v3/files/file-upload-url".equals(path)) {
                    String file = "allocated-file-" + allocations.incrementAndGet();
                    conversion.put(file, new tools.jackson.databind.json.JsonMapper().readTree(body).path("convertToPDF").asBoolean());
                    envelope = "{\"code\":0,\"data\":{\"fileId\":\"" + file
                            + "\",\"fileUploadUrl\":\"https://esignbao-fixture.test/transfer/" + file + "?token=synthetic-sensitive-upload\"}}";
                } else if (path.startsWith("/v3/files/") && !path.endsWith("/keyword-positions") && "GET".equals(method)) {
                    String file = path.substring("/v3/files/".length());
                    boolean ready = "prepared-file".equals(file) || Boolean.TRUE.equals(uploaded.get(file));
                    envelope = "{\"code\":0,\"data\":{\"fileId\":\"" + file + "\",\"fileStatus\":" + (ready ? (Boolean.TRUE.equals(conversion.get(file)) ? 5 : 2) : 1)
                            + ",\"fileTotalPageCount\":1,\"fileDownloadUrl\":\"https://esignbao-fixture.test/download/" + file + "?token=synthetic-download\"}}";
                    if ("prepared-file".equals(file)) envelope = envelope.replace("\"fileStatus\":5", "\"fileStatus\":2");
                } else if ("/v3/sign-flow/create-by-file".equals(path)) {
                    if (creationReceived != null) {
                        creationReceived.countDown();
                        try {
                            if (!releaseCreation.await(10, TimeUnit.SECONDS)) throw new java.io.IOException("controlled creation gate timeout");
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new java.io.IOException(interrupted);
                        }
                    }
                    envelope = "{\"code\":0,\"data\":{\"signFlowId\":\"" + createdFlow + "\"}}";
                } else if (path.endsWith("/sign-url")) {
                    envelope = "{\"code\":0,\"data\":{\"url\":\"https://sign.example.test/" + createdFlow + "?token=synthetic-sensitive-signature\"}}";
                } else if (archive && archiveDownloads) {
                    envelope = "{\"code\":0,\"data\":{\"files\":[{\"fileName\":\"signed.pdf\","
                            + "\"downloadUrl\":\"https://esignbao-fixture.test/download/signed?token=synthetic-archive\"}]}}";
                } else {
                    envelope = archive ? "{\"code\":503}" : "{\"code\":0,\"data\":{}}";
                }
                byte[] response = envelope.getBytes(UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(archive && !archiveDownloads ? 503 : 200, response.length);
                exchange.getResponseBody().write(response);
            } catch (java.security.GeneralSecurityException failure) {
                throw new java.io.IOException(failure);
            }
        });
        server.start();
    }

    public EsignbaoOpenApiTransport transport() {
        return new EsignbaoOpenApiTransport(new BoundedPinnedHttpTransport(identity.sslContext()),
                (host, timeout) -> {
                    if (!"esignbao-fixture.test".equals(host)) throw new java.net.UnknownHostException("fixture host denied");
                    return List.of(InetAddress.getByName("127.0.0.1"));
                });
    }

    public EsignbaoPresignedTransfer presigned() {
        var transport = new DefaultEsignbaoHttpClient.ApachePinnedTransferTransport(identity.sslContext());
        return new EsignbaoPresignedTransfer(host -> new InetAddress[]{InetAddress.getByName("93.184.216.34")},
                (request, reader) -> {
                    if (failBeforeTransfer) throw new java.io.IOException("controlled failure before connection");
                    var beforeWire = beforeTransfer.getAndSet(null);
                    if (beforeWire != null) beforeWire.run();
                    URI uri = URI.create("https://esignbao-fixture.test:" + server.getAddress().getPort()
                            + request.uri().getRawPath() + (request.uri().getRawQuery() == null ? "" : "?" + request.uri().getRawQuery()));
                    var mapped = new DefaultEsignbaoHttpClient.TransferRequest(request.method(), uri,
                            List.of(InetAddress.getByName("127.0.0.1")), request.requestTimeout(), request.tlsHandshakeTimeout(),
                            request.contentType(), request.contentMd5(), request.content(), request.deadlineNanos(), request.beforeDispatch());
                    return transport.execute(mapped, reader);
                });
    }

    public void holdCreation() {
        creationReceived = new CountDownLatch(1);
        releaseCreation = new CountDownLatch(1);
    }

    public boolean awaitCreation() throws InterruptedException { return creationReceived.await(10, TimeUnit.SECONDS); }

    public void releaseCreation() {
        var release = releaseCreation;
        creationReceived = null;
        if (release != null) release.countDown();
    }

    public void beforeNextTransfer(Runnable action) { beforeTransfer.set(action); }

    public void failBeforeTransfer(boolean fail) { failBeforeTransfer = fail; }
    public void losePutResponse(boolean lost) { losePutResponse = lost; }
    public void createdFlow(String value) { createdFlow = value; }
    public int allocations() { return allocations.get(); }
    public void enableArchiveDownloads() { archiveDownloads = true; }
    public byte[] pdfContent() { return pdf.clone(); }

    private static byte[] pdf() {
        try (var document = new org.apache.pdfbox.pdmodel.PDDocument(); var bytes = new ByteArrayOutputStream()) {
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            document.save(bytes);
            return bytes.toByteArray();
        } catch (java.io.IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public URI endpoint() { return URI.create("https://esignbao-fixture.test:" + server.getAddress().getPort()); }
    public void loseResponse(boolean lost) { this.loseResponse = lost; }
    public List<Request> requests() { return List.copyOf(requests); }

    @Override
    public void close() {
        server.stop(0);
        identity.close();
    }
}
