package io.saasforge.payment.adapter.channel.wechat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import com.wechat.pay.java.core.http.HostName;
import io.saasforge.payment.application.PaymentException;
import io.saasforge.payment.port.PaymentChannelCloseRequest;
import io.saasforge.payment.port.PaymentChannelQuery;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;

import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedWechatPaySdkWireTest {

    private static final HostName TARGET = HostName.API;
    private static final String MERCHANT = "1234567890";
    private static final String MERCHANT_SERIAL = "SYNTHETIC_MERCHANT_SERIAL";
    private static final String APP = "wx-synthetic-app";
    private static final String PROVIDER_SERIAL = "PUB_KEY_ID_SYNTHETIC";
    private static final String TRADE = "trade-synthetic-1";
    private static final String PREPAY_PATH = "/v3/pay/transactions/jsapi";
    private static final String QUERY_PATH = "/v3/pay/transactions/out-trade-no/" + TRADE;
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final WechatJsapiGateway.PrepayRequest PREPAY = new WechatJsapiGateway.PrepayRequest(
            APP, MERCHANT, "预支付验收", TRADE, "https://merchant.example.test/notify",
            Instant.parse("2027-01-01T00:00:00Z"), 8850L, "CNY", "synthetic-openid");

    @Test
    void officialSdkSignsTheActualWireAndLaunchAndVerifiesTheProviderReply() throws Exception {
        try (var fixture = new Fixture()) {
            var gateway = fixture.gateway();
            var launch = gateway.prepay(PREPAY);

            assertThat(launch.appId()).isEqualTo(APP);
            assertThat(launch.packageValue()).isEqualTo("prepay_id=fixture-prepay");
            assertThat(launch.signType()).isEqualTo("RSA");
            assertThat(verify(fixture.merchant,
                    APP + "\n" + launch.timeStamp() + "\n" + launch.nonceStr() + "\n" + launch.packageValue() + "\n",
                    launch.paySign())).isTrue();
            var queried = gateway.query(new PaymentChannelQuery(1L, 2L, 2L, 3L, TRADE));
            assertThat(queried.succeeded()).isTrue();
            assertThat(queried.merchantTradeNo()).isEqualTo(TRADE);
            gateway.close(new PaymentChannelCloseRequest(1L, 2L, 2L, 3L, TRADE));
            assertThat(fixture.paths).containsExactly(PREPAY_PATH, QUERY_PATH + "?mchid=" + MERCHANT, QUERY_PATH + "/close");
            assertThat(fixture.signedRequests).containsExactly(true, true, true);

            fixture.mode.set(Mode.TAMPERED);
            assertThatThrownBy(() -> gateway.prepay(PREPAY)).isInstanceOf(PaymentException.class)
                    .hasMessageNotContaining("fixture-prepay");
            fixture.mode.set(Mode.DUPLICATE_SIGNATURE_HEADER);
            assertThatThrownBy(() -> gateway.prepay(PREPAY)).isInstanceOf(PaymentException.class);
            fixture.mode.set(Mode.INVALID_TIMESTAMP);
            assertThatThrownBy(() -> gateway.prepay(PREPAY)).isInstanceOf(PaymentException.class)
                    .hasMessageNotContaining("invalid-timestamp-marker");
            assertThat(fixture.paths).hasSize(6);
        }
    }

    @Test
    void dispatchConfirmationRunsOnceAndCanPreventAllSignedRequestBytes() throws Exception {
        try (var fixture = new Fixture()) {
            var confirmations = new AtomicInteger();
            var rejected = fixture.gateway(() -> {
                confirmations.incrementAndGet();
                throw PaymentException.channelUnavailable();
            });
            assertThatThrownBy(() -> rejected.prepay(PREPAY)).isInstanceOf(PaymentException.class);
            assertThat(fixture.paths).isEmpty();
            assertThat(confirmations).hasValue(1);

            fixture.mode.set(Mode.RETRY_AFTER);
            var admitted = fixture.gateway(confirmations::incrementAndGet);
            assertThatThrownBy(() -> admitted.prepay(PREPAY)).isInstanceOf(PaymentException.class);
            assertThat(confirmations).hasValue(2);
            assertThat(fixture.paths).containsExactly(PREPAY_PATH);
        }
    }

    @Test
    void mutationDoesNotFollowRedirectOrRepeatAfterRetryAfterOrLostResponse() throws Exception {
        try (var fixture = new Fixture()) {
            var gateway = fixture.gateway();
            List<Mode> failures = List.of(Mode.REDIRECT, Mode.RETRY_AFTER, Mode.LOST);
            for (Mode failure : failures) {
                fixture.mode.set(failure);
                assertThatThrownBy(() -> gateway.prepay(PREPAY)).isInstanceOf(PaymentException.class);
            }
            assertThat(fixture.paths).containsExactly(PREPAY_PATH, PREPAY_PATH, PREPAY_PATH);
            assertThat(fixture.signedRequests).containsOnly(true);

            fixture.mode.set(Mode.RETRY_AFTER);
            assertThatThrownBy(() -> gateway.close(new PaymentChannelCloseRequest(1L, 2L, 2L, 3L, TRADE)))
                    .isInstanceOf(PaymentException.class);
            assertThat(fixture.paths).containsExactly(PREPAY_PATH, PREPAY_PATH, PREPAY_PATH, QUERY_PATH + "/close");
        }
    }

    private enum Mode { SUCCESS, TAMPERED, DUPLICATE_SIGNATURE_HEADER, INVALID_TIMESTAMP, REDIRECT, RETRY_AFTER, LOST }

    private static final class Fixture implements AutoCloseable {
        private final ControlledHttpsIdentity tls;
        private final HttpsServer server;
        private final KeyPair merchant;
        private final KeyPair provider;
        private final List<String> paths = new CopyOnWriteArrayList<>();
        private final List<Boolean> signedRequests = new CopyOnWriteArrayList<>();
        private final AtomicReference<Mode> mode = new AtomicReference<>(Mode.SUCCESS);

        private Fixture() throws Exception {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            merchant = generator.generateKeyPair();
            provider = generator.generateKeyPair();
            tls = ControlledHttpsIdentity.create(List.of(TARGET.getValue()));
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(tls.sslContext()));
            server.createContext("/", this::receive);
            server.start();
        }

        private SdkWechatJsapiGateway gateway() throws Exception {
            return gateway(() -> { });
        }

        private SdkWechatJsapiGateway gateway(Runnable confirmDispatch) throws Exception {
            var store = KeyStore.getInstance("PKCS12");
            try (var input = java.nio.file.Files.newInputStream(tls.keyStorePath())) {
                store.load(input, ControlledHttpsIdentity.PASSWORD.toCharArray());
            }
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(store);
            var transport = new OkHttpClient.Builder()
                    .sslSocketFactory(tls.sslContext().getSocketFactory(), (X509TrustManager) trust.getTrustManagers()[0])
                    .dns(host -> {
                        if (!TARGET.getValue().equals(host)) throw new UnknownHostException("Unregistered fixture host");
                        return List.of(InetAddress.getByName("127.0.0.1"));
                    })
                    .addInterceptor(chain -> {
                        var request = chain.request();
                        assertThat(request.url().host()).isEqualTo(TARGET.getValue());
                        assertThat(request.url().port()).isEqualTo(443);
                        return chain.proceed(request.newBuilder()
                                .url(request.url().newBuilder().port(server.getAddress().getPort()).build()).build());
                    }).build();
            var signing = WechatPaySdkCryptography.merchantSigning(
                    MERCHANT, MERCHANT_SERIAL, merchant.getPrivate(), PROVIDER_SERIAL, provider.getPublic());
            return SdkWechatJsapiGateway.managedOutbound(MERCHANT, APP, TARGET, signing, TIMEOUT, TIMEOUT, TIMEOUT, transport, confirmDispatch);
        }

        private void receive(HttpExchange exchange) throws IOException {
            try (exchange) {
                String path = exchange.getRequestURI().toASCIIString();
                paths.add(path);
                String raw = new String(exchange.getRequestBody().readAllBytes(), UTF_8);
                String authorization = exchange.getRequestHeaders().getFirst("Authorization");
                signedRequests.add(authorization != null
                        && authorization.startsWith("WECHATPAY2-SHA256-RSA2048 ")
                        && MERCHANT.equals(attribute(authorization, "mchid"))
                        && MERCHANT_SERIAL.equals(attribute(authorization, "serial_no"))
                        && PROVIDER_SERIAL.equals(exchange.getRequestHeaders().getFirst("Wechatpay-Serial"))
                        && verify(merchant, exchange.getRequestMethod() + "\n" + path + "\n"
                        + attribute(authorization, "timestamp") + "\n" + attribute(authorization, "nonce_str") + "\n"
                        + raw + "\n", attribute(authorization, "signature")));

                Mode selected = mode.get();
                if (selected == Mode.LOST) return;
                if (selected == Mode.REDIRECT || selected == Mode.RETRY_AFTER) {
                    exchange.getResponseHeaders().set("Location", "/redirected");
                    exchange.getResponseHeaders().set("Retry-After", "0");
                    exchange.sendResponseHeaders(selected == Mode.REDIRECT ? 307 : 503, -1);
                    return;
                }
                boolean close = path.endsWith("/close");
                String body = close ? "" : path.startsWith(QUERY_PATH) ? """
                        {"mchid":"%s","appid":"%s","out_trade_no":"%s","transaction_id":"tx-fixture",
                         "trade_state":"SUCCESS","amount":{"total":8850,"currency":"CNY"}}
                        """.formatted(MERCHANT, APP, TRADE) : "{\"prepay_id\":\"fixture-prepay\"}";
                String timestamp = selected == Mode.INVALID_TIMESTAMP
                        ? "invalid-timestamp-marker" : Long.toString(Instant.now().getEpochSecond());
                String nonce = "fixture-response-nonce";
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("Wechatpay-Serial", PROVIDER_SERIAL);
                exchange.getResponseHeaders().set("Wechatpay-Timestamp", timestamp);
                exchange.getResponseHeaders().set("Wechatpay-Nonce", nonce);
                exchange.getResponseHeaders().set("Wechatpay-Signature", sign(provider, timestamp + "\n" + nonce + "\n" + body + "\n"));
                if (selected == Mode.DUPLICATE_SIGNATURE_HEADER) {
                    exchange.getResponseHeaders().add("Wechatpay-Signature", "another-signature");
                }
                if (selected == Mode.TAMPERED) body = body.replace("fixture-prepay", "altered-reply");
                byte[] response = body.getBytes(UTF_8);
                exchange.sendResponseHeaders(close ? 204 : 200, close ? -1 : response.length);
                if (!close) exchange.getResponseBody().write(response);
            }
        }

        @Override
        public void close() {
            server.stop(0);
            tls.close();
        }
    }

    private static String attribute(String authorization, String name) {
        var field = Pattern.compile("\\b" + name + "=\"([^\"]+)\"").matcher(authorization);
        return field.find() ? field.group(1) : "";
    }

    private static String sign(KeyPair key, String message) {
        try {
            var signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(key.getPrivate());
            signature.update(message.getBytes(UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private static boolean verify(KeyPair key, String message, String signed) {
        try {
            var signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(key.getPublic());
            signature.update(message.getBytes(UTF_8));
            return signature.verify(Base64.getDecoder().decode(signed));
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }
}
