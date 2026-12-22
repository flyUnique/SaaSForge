package io.saasforge.payment.adapter.channel.wechat;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import com.wechat.pay.java.core.Config;
import com.wechat.pay.java.core.http.HostName;
import io.saasforge.payment.config.PaymentProperties;
import io.saasforge.payment.port.PaymentNotificationRequest;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import okhttp3.OkHttpClient;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

public final class ControlledWechatSdkPeer implements AutoCloseable {
    public static final HostName HOST = HostName.API;
    public static final String MERCHANT = "1234567890";
    public static final String APP = "wx-credential-fixture";
    public static final String MERCHANT_SERIAL = "SYNTHETIC_MERCHANT_CERT";
    public static final String PROVIDER_SERIAL = "PUB_KEY_ID_CONTROLLED";
    private static final Pattern TRADE = Pattern.compile("\"out_trade_no\"\\s*:\\s*\"([^\"]+)\"");

    private final KeyPair merchant;
    private final KeyPair provider;
    private final ControlledHttpsIdentity tls;
    private final HttpsServer server;
    private final OkHttpClient transport;
    private final List<String> outbound = new CopyOnWriteArrayList<>();
    public volatile boolean losePrepay;
    public volatile boolean loseClose;
    public volatile String queryState = "SUCCESS";
    public volatile Runnable beforeManagedOpen = () -> { };
    public volatile Runnable beforeResponding = () -> { };

    public ControlledWechatSdkPeer() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        merchant = generator.generateKeyPair();
        provider = generator.generateKeyPair();
        tls = ControlledHttpsIdentity.create(List.of(HOST.getValue()));
        server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls.sslContext()));
        server.createContext("/", this::receive);
        var keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(tls.keyStorePath())) {
            keys.load(input, ControlledHttpsIdentity.PASSWORD.toCharArray());
        }
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keys);
        transport = new OkHttpClient.Builder()
                .sslSocketFactory(tls.sslContext().getSocketFactory(), (X509TrustManager) trust.getTrustManagers()[0])
                .dns(host -> {
                    if (!HOST.getValue().equals(host)) throw new UnknownHostException("Unexpected fixture host");
                    return List.of(InetAddress.getByName("127.0.0.1"));
                }).addInterceptor(chain -> {
                    var request = chain.request();
                    if (!request.url().isHttps() || !HOST.getValue().equals(request.url().host())
                            || request.url().port() != 443) throw new IOException("Unexpected SDK target");
                    return chain.proceed(request.newBuilder()
                            .url(request.url().newBuilder().port(server.getAddress().getPort()).build()).build());
                }).build();
        server.start();
    }

    public WechatJsapiGateway open(Config signing, Runnable confirm) {
        beforeManagedOpen.run();
        Duration time = Duration.ofSeconds(4);
        return SdkWechatJsapiGateway.managedOutbound(MERCHANT, APP, HOST, signing, time, time, time, transport, confirm);
    }

    public WechatJsapiPaymentChannelAdapter openLegacy(WechatLegacyCredentialGate gate, String apiKey,
            Runnable beforeWire) {
        var settings = new PaymentProperties.Wechat();
        settings.setAppId(APP);
        settings.setMerchantId(MERCHANT);
        settings.setMerchantCertificateSerialNo(MERCHANT_SERIAL);
        settings.setWechatPublicKeyId(PROVIDER_SERIAL);
        settings.setApiV3Key(apiKey);
        var credentials = new ResolvedWechatPayCredentials(pem("PRIVATE KEY", merchantKey()), pem("PUBLIC KEY", providerKey()));
        var legacyTransport = transport.newBuilder().proxy(java.net.Proxy.NO_PROXY).retryOnConnectionFailure(false)
                .addInterceptor(chain -> {
                    var response = chain.proceed(chain.request());
                    // JDK's local TLS server changes header capitalization before the official SDK reads it.
                    var normalized = response.newBuilder();
                    for (String name : List.of("Wechatpay-Serial", "Wechatpay-Timestamp", "Wechatpay-Nonce", "Wechatpay-Signature")) {
                        var value = response.header(name);
                        if (value != null) normalized.header(name, value);
                    }
                    return normalized.build();
                })
                .addNetworkInterceptor(chain -> {
                    beforeWire.run();
                    return chain.proceed(chain.request());
                }).build();
        var gateway = new SdkWechatJsapiGateway(settings, credentials, gate, legacyTransport, HOST);
        return new WechatJsapiPaymentChannelAdapter(gateway, APP, MERCHANT,
                "https://merchant.example.test/api/v1/payment/notifications/wechat", gate);
    }

    private static String pem(String type, String encoded) {
        return "-----BEGIN " + type + "-----\n" + encoded + "\n-----END " + type + "-----\n";
    }

    public List<String> outbound() {
        return List.copyOf(outbound);
    }

    public String merchantKey() {
        return Base64.getEncoder().encodeToString(merchant.getPrivate().getEncoded());
    }

    public String providerKey() {
        return Base64.getEncoder().encodeToString(provider.getPublic().getEncoded());
    }

    public PaymentNotificationRequest notification(byte[] aesKey, String trade, String event, String app, int cents)
            throws Exception {
        byte[] aad = "transaction".getBytes(UTF_8);
        byte[] nonce = new byte[12];
        new java.security.SecureRandom().nextBytes(nonce);
        String nonceText = Base64.getUrlEncoder().withoutPadding().encodeToString(nonce).substring(0, 12);
        var encryption = Cipher.getInstance("AES/GCM/NoPadding");
        encryption.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKey, "AES"),
                new GCMParameterSpec(128, nonceText.getBytes(UTF_8)));
        encryption.updateAAD(aad);
        String ciphertext = Base64.getEncoder().encodeToString(encryption.doFinal(transaction(trade, app, cents).getBytes(UTF_8)));
        String raw = """
                {"id":"%s","resource":{"algorithm":"AEAD_AES_256_GCM","associated_data":"transaction",
                 "nonce":"%s","ciphertext":"%s"}}
                """.formatted(event, nonceText, ciphertext);
        String timestamp = Long.toString(Instant.now().getEpochSecond());
        String headerNonce = "callback-fixture-nonce";
        return new PaymentNotificationRequest(Map.of("Wechatpay-Timestamp", timestamp, "Wechatpay-Nonce", headerNonce,
                "Wechatpay-Serial", PROVIDER_SERIAL, "Wechatpay-Signature", sign(timestamp + "\n" + headerNonce + "\n" + raw + "\n")), raw);
    }

    private void receive(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().toASCIIString();
            String method = exchange.getRequestMethod();
            String raw = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (auth == null || !MERCHANT.equals(field(auth, "mchid")) || !MERCHANT_SERIAL.equals(field(auth, "serial_no"))
                    || !verify(method + "\n" + path + "\n" + field(auth, "timestamp") + "\n"
                    + field(auth, "nonce_str") + "\n" + raw + "\n", field(auth, "signature"))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            boolean prepay = path.equals("/v3/pay/transactions/jsapi");
            String trade;
            if (prepay) {
                var match = TRADE.matcher(raw);
                if (!match.find()) throw new IOException("Fixture trade not found");
                trade = match.group(1);
            } else {
                trade = exchange.getRequestURI().getPath().split("/")[5];
            }
            outbound.add(method + ":" + trade);
            beforeResponding.run();
            if (prepay && losePrepay) return;
            boolean close = path.endsWith("/close");
            if (close && loseClose) return;
            String body = prepay ? "{\"prepay_id\":\"synthetic-" + trade + "\"}" : close ? "" : transaction(trade, APP, 8850).replace("\"SUCCESS\"", "\"" + queryState + "\"");
            String timestamp = Long.toString(Instant.now().getEpochSecond());
            String nonce = "response-fixture-nonce";
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Wechatpay-Serial", PROVIDER_SERIAL);
            exchange.getResponseHeaders().set("Wechatpay-Timestamp", timestamp);
            exchange.getResponseHeaders().set("Wechatpay-Nonce", nonce);
            exchange.getResponseHeaders().set("Wechatpay-Signature", sign(timestamp + "\n" + nonce + "\n" + body + "\n"));
            byte[] bytes = body.getBytes(UTF_8);
            exchange.sendResponseHeaders(close ? 204 : 200, close ? -1 : bytes.length);
            if (!close) exchange.getResponseBody().write(bytes);
        }
    }

    private static String transaction(String trade, String app, int cents) {
        return """
                {"mchid":"%s","appid":"%s","out_trade_no":"%s","transaction_id":"tx-%s",
                 "trade_state":"SUCCESS","amount":{"total":%d,"currency":"CNY"}}
                """.formatted(MERCHANT, app, trade, trade, cents);
    }

    private static String field(String auth, String field) {
        var found = Pattern.compile("\\b" + field + "=\"([^\"]+)\"").matcher(auth);
        return found.find() ? found.group(1) : "";
    }

    private String sign(String message) {
        try {
            var algorithm = Signature.getInstance("SHA256withRSA");
            algorithm.initSign(provider.getPrivate());
            algorithm.update(message.getBytes(UTF_8));
            return Base64.getEncoder().encodeToString(algorithm.sign());
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private boolean verify(String message, String signed) {
        try {
            var algorithm = Signature.getInstance("SHA256withRSA");
            algorithm.initVerify(merchant.getPublic());
            algorithm.update(message.getBytes(UTF_8));
            return algorithm.verify(Base64.getDecoder().decode(signed));
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        transport.connectionPool().evictAll();
        tls.close();
    }
}
