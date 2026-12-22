package io.saasforge.app.im.provider;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.port.ImIdentityPort;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ImProviderDeliveryTest {
    @Test
    void aKnownRevocationDuringTokenPreflightPreventsTheFinalWrite() throws Exception {
        Instant now = Instant.parse("2026-11-28T10:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        var scope = new ImScope(31L, 32L);
        var channel = new ImChannel(41L, scope.tenantId(), scope.sourceAppId(), "public",
                ImChannelType.PROVIDER, ImChannelStatus.ACTIVE, 51L, "main", null, false, 71L, 71L, now, now, 0);
        var delivery = new ImDeliveryPort.Delivery(scope, channel, 61L, 91L, 71L, "opaque",
                "reference", 81L, "delivery", ImContent.text("reply"), 72L,
                new ImDeliveryPort.Claim(92L, 1, 1, "claim", now.plusSeconds(60)));
        var store = mock(ImProviderStore.class);
        var target = mock(ImProviderStore.Connection.class);
        var transport = mock(ImProviderAdapter.Transport.class);
        var config = new ImProviderAdapter.Config("bot", ImProviderAdapter.Mode.WEBHOOK, Map.of(), Map.of());
        var address = new JsonMapper().createObjectNode().put("recipient", "external-user");
        var token = URI.create("https://example.test/token");
        var send = URI.create("https://example.test/send");
        var adapter = new ImProviderAdapter() {
            @Override public String id() { return "fixture"; }
            @Override public List<Mode> modes() { return List.of(Mode.WEBHOOK); }
            @Override public List<Field> fields(Mode mode) { return List.of(); }
            @Override public SendResult send(Config cfg, tools.jackson.databind.JsonNode reply, String text, Transport io) {
                try {
                    io.exchange("GET", token, Map.of(), new byte[0]);
                    io.send("POST", send, Map.of(), new byte[0]);
                    return SendResult.accepted("receipt");
                } catch (java.io.IOException failure) {
                    return SendResult.unknown("IO");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return SendResult.unknown("INTERRUPTED");
                }
            }
        };
        when(store.find(ImProviderStore.Key.of(channel))).thenReturn(target);
        when(target.provider()).thenReturn(adapter.id());
        when(store.config(target)).thenReturn(config);
        when(store.deliveryAddress(delivery, now)).thenReturn(address);
        when(store.admitDelivery(delivery, clock)).thenReturn(false);
        when(transport.exchange(eq("GET"), eq(token), anyMap(), any(byte[].class)))
                .thenReturn(new ImProviderAdapter.Transport.Response(200, new byte[0]));
        var service = new ImProviderDelivery(store, new ImProviderRegistry(List.of(adapter)), transport,
                mock(ImIdentityPort.class), mock(ImApplicationPolicy.class), TransactionOperations.withoutTransaction(), clock);

        assertThat(service.deliver(delivery).outcome()).isEqualTo(ImDeliveryPort.Outcome.REJECTED);
        verify(store).admitDelivery(delivery, clock);
        verify(transport).exchange(eq("GET"), eq(token), anyMap(), any(byte[].class));
        verifyNoMoreInteractions(transport);
    }
}
