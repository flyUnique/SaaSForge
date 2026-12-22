package io.saasforge.app.im;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.im.channel.ImSignedProtocol;
import io.saasforge.app.im.channel.ImHttpTransport;
import io.saasforge.app.im.channel.PinnedImHttpTransport;
import io.saasforge.app.im.channel.ImHttpReceipt;
import io.saasforge.im.port.ImDeliveryPort;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

class ImHttpDeliveryProtocolTest {
    @Test
    void pinnedHttpSendsOnceAndNeverFollowsRedirectsOrRetriesServerErrors() throws Exception {
        var count = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/delivery", exchange -> {
            count.incrementAndGet(); exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Location", "/must-not-follow");
            exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.createContext("/must-not-follow", exchange -> { count.addAndGet(100); exchange.close(); });
        server.start();
        try {
            var response = new PinnedImHttpTransport().post(new ImHttpTransport.Request(
                    URI.create("http://fixture.test:" + server.getAddress().getPort() + "/delivery"),
                    List.of(InetAddress.getByName("127.0.0.1")), Map.of(), "{}".getBytes(StandardCharsets.UTF_8), Duration.ofSeconds(2)));
            assertThat(response.status()).isEqualTo(302); assertThat(count).hasValue(1);
        } finally { server.stop(0); }
    }

    @Test
    void onlySignedMatchingRecipientAwareReceiptProvesAcceptance() throws Exception {
        var clock = Clock.systemUTC(); var protocol = new ImSignedProtocol(clock);
        var receipts = new ImHttpReceipt(protocol, new tools.jackson.databind.json.JsonMapper()); byte[] key = new byte[32];
        String timestamp = Long.toString(clock.instant().getEpochSecond());
        byte[] body = "{\"deliveryKey\":\"stable-key\",\"outcome\":\"ACCEPTED\",\"receipt\":\"receipt-1\",\"recipientApplied\":true}".getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = Map.of("X-Im-Timestamp", timestamp, "X-Im-Signature",
                protocol.sign(key, "receipt", "POST", "channel", timestamp, body));
        var response = new ImHttpTransport.Response(200, headers, body);
        assertThat(receipts.interpret(key, "channel", "stable-key", response).outcome()).isEqualTo(ImDeliveryPort.Outcome.ACCEPTED);
        assertThat(receipts.interpret(key, "channel", "other-key", response).outcome()).isEqualTo(ImDeliveryPort.Outcome.UNKNOWN);
        assertThat(receipts.interpret(key, "channel", "stable-key", new ImHttpTransport.Response(200, Map.of(), new byte[0])).outcome())
                .isEqualTo(ImDeliveryPort.Outcome.UNKNOWN);
        assertThat(receipts.interpret(key, "channel", "stable-key", new ImHttpTransport.Response(503, Map.of(), new byte[0])).outcome())
                .isEqualTo(ImDeliveryPort.Outcome.UNKNOWN);
    }
}
