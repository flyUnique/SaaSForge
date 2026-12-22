package io.saasforge.app.im;

import io.saasforge.app.im.channel.ImDestinationPolicy;
import io.saasforge.app.im.channel.ImHttpReceipt;
import io.saasforge.app.im.channel.ImHttpTransport;
import io.saasforge.app.im.channel.ImSignedProtocol;
import io.saasforge.app.im.channel.SignedImDeliveryAdapter;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImDeliveryPort;
import org.junit.jupiter.api.Test;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ImSignedDeliveryAdapterTest {
    final Clock clock = Clock.systemUTC();
    final ImScope scope = new ImScope(11L, 22L);
    final ImChannel channel = new ImChannel(33L,11L,22L,"opaque",ImChannelType.SIGNED_HTTP,ImChannelStatus.ACTIVE,
            44L,"main","https://receiver.test/delivery",true,55L,55L,Instant.now(),Instant.now(),0);
    @Test void scopesFrozenRecipientAndClassifiesPreflightVersusUncertainTransmission() throws Exception {
        var configurations = mock(ImConfigurationRepository.class);
        when(configurations.findChannel(scope, channel.id())).thenReturn(channel);
        when(configurations.findExternalBinding(scope,66L)).thenReturn(new ImExternalBinding(66L,11L,22L,33L,"external-user",55L,
                ImBindingStatus.ACTIVE,"snapshot",77L,55L,Instant.now(),55L,Instant.now(),null,null));
        var secrets = ImCredentialFixture.keys(new byte[32]);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        ImHttpTransport transport = request -> {
            calls.incrementAndGet();
            tools.jackson.databind.JsonNode body;
            try { body = new tools.jackson.databind.json.JsonMapper().readTree(request.body()); } catch (tools.jackson.core.JacksonException failure) { throw new AssertionError(failure); }
            assertThat(body.path("recipient").asText()).isEqualTo("external-user");
            assertThat(body.path("messageId").isTextual()).isTrue();
            assertThat(body.has("principalId")).isFalse();
            var timestamp = request.headers().get("X-Im-Timestamp");
            try {
                byte[] frame = ("IM-HTTP/1\ndelivery\nPOST\nopaque\n" + timestamp + "\n")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                var mac = javax.crypto.Mac.getInstance("HmacSHA256");
                mac.init(new javax.crypto.spec.SecretKeySpec(new byte[32], "HmacSHA256"));
                mac.update(frame);
                assertThat(request.headers().get("X-Im-Signature"))
                        .isEqualTo(java.util.HexFormat.of().formatHex(mac.doFinal(request.body())));
            } catch (java.security.GeneralSecurityException failure) { throw new AssertionError(failure); }
            return new ImHttpTransport.Response(503,Map.of(),new byte[0]);
        };
        var delivery = new ImDeliveryPort.Delivery(scope,channel,88L,99L,55L,"conversation","dispatch-snapshot",66L,"stable",ImContent.text("hello"),77L,
                new ImDeliveryPort.Claim(101L,1L,1,"fixture-token",clock.instant().plusSeconds(30)));
        var adapter = new SignedImDeliveryAdapter(configurations,secrets,new ImDestinationPolicy(Set.of("https://receiver.test:443"),
                host -> new InetAddress[]{InetAddress.getByName("8.8.8.8")}),transport,new tools.jackson.databind.json.JsonMapper(),clock);
        assertThat(adapter.deliver(delivery).outcome()).isEqualTo(ImDeliveryPort.Outcome.UNKNOWN);
        assertThat(calls).hasValue(1);
        var changed = new ImChannel(33L,11L,22L,"opaque",ImChannelType.SIGNED_HTTP,ImChannelStatus.ACTIVE,
                44L,"main","https://receiver.test/new",true,55L,55L,Instant.now(),Instant.now(),1);
        when(configurations.findChannel(scope, channel.id())).thenReturn(changed);
        assertThat(adapter.deliver(delivery).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
        assertThat(calls).hasValue(1);
        when(configurations.findChannel(scope, channel.id())).thenReturn(channel);
        var denied = new SignedImDeliveryAdapter(configurations,secrets,new ImDestinationPolicy(Set.of(),InetAddress::getAllByName),
                transport,new tools.jackson.databind.json.JsonMapper(),clock);
        assertThat(denied.deliver(delivery).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
        assertThat(calls).hasValue(1);
        when(configurations.findExternalBinding(scope,66L)).thenReturn(null);
        assertThat(adapter.deliver(delivery).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
        assertThat(calls).hasValue(1);
    }
    @Test void signedReceiptCannotPublishTheSigningKey() {
        var protocol = new ImSignedProtocol(clock);
        var receipts = new ImHttpReceipt(protocol, new tools.jackson.databind.json.JsonMapper());
        byte[] key = new byte[48];
        String encoded = java.util.Base64.getEncoder().encodeToString(key);
        String timestamp = Long.toString(clock.instant().getEpochSecond());
        byte[] body = ("{\"deliveryKey\":\"stable\",\"outcome\":\"ACCEPTED\",\"receipt\":\"prefix-" + encoded
                + "\",\"recipientApplied\":true}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var result = receipts.interpret(key, "opaque", "stable", new ImHttpTransport.Response(200, Map.of(
                "X-Im-Timestamp", timestamp, "X-Im-Signature", protocol.sign(key, "receipt", "POST", "opaque", timestamp, body)), body));
        assertThat(result.outcome()).isEqualTo(ImDeliveryPort.Outcome.ACCEPTED);
        assertThat(result.receipt()).isNull();
    }
}
