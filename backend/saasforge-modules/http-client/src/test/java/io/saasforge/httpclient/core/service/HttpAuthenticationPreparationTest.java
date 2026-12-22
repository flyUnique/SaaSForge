package io.saasforge.httpclient.core.service;

import io.saasforge.httpclient.core.model.HttpAuthOptions;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.httpclient.core.model.HttpCallContext;
import io.saasforge.httpclient.core.model.HttpCallException;
import io.saasforge.httpclient.core.model.HttpCallRequest;
import io.saasforge.httpclient.core.model.HttpCallResponse;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.port.HttpAuthenticationPort;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.httpclient.port.PreparedHttpAuthentication;
import io.saasforge.httpclient.port.HttpTransport;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HttpAuthenticationPreparationTest {
    private final HttpEndpointProfileRepository repository = mock(HttpEndpointProfileRepository.class);
    private final MutableClock clock = new MutableClock();
    private final List<String> events = new ArrayList<>();
    private final HttpEndpointProfile profile = HttpEndpointProfile.create(3L, 1L, 2L, "test", "Test",
            URI.create("https://example.com"), List.of("/*"), Set.of("POST"), Set.of("X-Custom-Key"), false,
            HttpAuthType.API_KEY, new HttpAuthenticationBinding(7L, null,
                    new HttpAuthOptions("X-Custom-Key", null, List.of(), null, null)), Duration.ofSeconds(10), Instant.EPOCH, 8L);

    @Test
    void includesAuthenticationWaitInTheOriginalBudgetAndConsumesImmediatelyBeforeSend() {
        HttpAuthenticationPort authentication = (context, p, unsigned, deadline) -> {
            assertThat(deadline).isEqualTo(Instant.EPOCH.plusSeconds(10));
            assertThat(unsigned.uri()).isEqualTo(URI.create("https://example.com/run"));
            clock.now = clock.now.plusSeconds(4);
            events.add("prepare");
            return new PreparedHttpAuthentication(Map.of("X-Custom-Key", "secret"), null,
                    () -> events.add("admit"), status -> events.add("response:" + status), () -> events.add("close"));
        };
        var service = service(authentication, request -> {
            events.add("send");
            assertThat(request.timeout()).isEqualTo(Duration.ofSeconds(6));
            assertThat(request.headers()).containsEntry("X-Custom-Key", "secret");
            return new HttpCallResponse(401, Map.of(), new byte[0], 0);
        });
        assertThat(service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L, 2L, "job:1"), request(Map.of())).statusCode()).isEqualTo(401);
        assertThat(events).containsExactly("prepare", "admit", "send", "response:401", "close");
    }

    @Test
    void cleanupFailureCannotReplaceAReceivedBusinessResponseOrCauseAnotherSend() {
        var service = service((c,p,u,d) -> new PreparedHttpAuthentication(Map.of("X-Custom-Key","secret"),null,
                () -> events.add("admit"), status -> { }, () -> { throw new IllegalStateException("cleanup failure"); }), request -> {
                    events.add("send");
                    return new HttpCallResponse(503,Map.of(),new byte[0],0);
                });
        assertThat(service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L,2L,"job:1"),request(Map.of())).statusCode()).isEqualTo(503);
        assertThat(events).containsExactly("admit","send");
    }

    @Test
    void deniesExpiredPreparationAndHeaderOverrideWithoutDispatchAndAlwaysCloses() {
        HttpAuthenticationPort authentication = (context, p, unsigned, deadline) -> {
            clock.now = clock.now.plusSeconds(10);
            return new PreparedHttpAuthentication(Map.of("X-Custom-Key", "secret"), null,
                    () -> events.add("admit"), status -> { }, () -> events.add("close"));
        };
        var service = service(authentication, request -> { events.add("send"); return null; });
        assertThatThrownBy(() -> service.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L, 2L, "job:1"), request(Map.of())))
                .isInstanceOf(HttpCallException.class).hasMessageContaining("HTTP_DEADLINE_EXCEEDED");
        assertThat(events).containsExactly("close");
        clock.now = Instant.EPOCH;
        var overrides = service((c, p, u, d) -> new PreparedHttpAuthentication(Map.of("X-Custom-Key", "secret"), null,
                () -> events.add("admit"), status -> { }, () -> events.add("close")), request -> null);
        assertThatThrownBy(() -> overrides.invoke(io.saasforge.httpclient.testsupport.HttpTestContexts.call(1L, 2L, "job:1"), request(Map.of("x-custom-key", "fake"))))
                .isInstanceOf(HttpCallException.class).hasMessageContaining("HTTP_AUTHENTICATION_OVERRIDE");
        assertThat(events).doesNotContain("send", "admit");
    }

    private HttpInvocationService service(HttpAuthenticationPort authentication, HttpTransport transport) {
        when(repository.findById(1L, 2L, 3L)).thenReturn(Optional.of(profile));
        return new HttpInvocationService(repository, authentication,
                (h, t) -> List.of(InetAddress.getByAddress(new byte[]{93, (byte) 184, (byte) 216, 34})), transport, clock);
    }

    private HttpCallRequest request(Map<String, String> headers) {
        return new HttpCallRequest(3L, "/run", "POST", headers, new byte[0]);
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.EPOCH;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
