package io.saasforge.app.iam.config;

import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.port.directory.DirectoryIntegrationException;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WecomDirectoryGatewayTest {
    private static final DirectorySourceKey SOURCE = new DirectorySourceKey("wecom-employees", "wecom-directory");

    @Test
    void exchangesTokenLoadsUsersMapsFieldsAndUsesThirtySecondCache() throws Exception {
        var client = mock(HttpClient.class);
        when(client.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        var initialToken = response("{\"errcode\":0,\"access_token\":\"access-token\",\"expires_in\":7200}");
        var initialUsers = response("""
                {"errcode":0,"userlist":[
                  {"userid":"alice","name":"Alice","unionid":"union-a","mobile":"13800000000","email":"alice@example.test","status":1},
                  {"userid":"bob","name":"Bob","status":2}
                ]}
                """);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(initialToken, initialUsers);
        var clock = new MutableClock(Instant.parse("2026-12-22T00:00:00Z"));
        var gateway = new WecomDirectoryGateway(SOURCE, "corp-fixture", "secret-fixture", 2L, client, clock);

        var first = gateway.fetchPage(SOURCE, 1, 1);
        var second = gateway.fetchPage(SOURCE, 2, 1);

        assertThat(first.total()).isEqualTo(2L);
        assertThat(first.users()).singleElement().satisfies(user -> {
            assertThat(user.uuid()).isEqualTo("alice");
            assertThat(user.dingUserId()).isEqualTo("alice");
            assertThat(user.unionId()).isEqualTo("union-a");
            assertThat(user.mobile()).isEqualTo("13800000000");
            assertThat(user.email()).isEqualTo("alice@example.test");
            assertThat(user.departed()).isFalse();
        });
        assertThat(second.users()).singleElement().satisfies(user -> {
            assertThat(user.uuid()).isEqualTo("bob");
            assertThat(user.departed()).isTrue();
        });
        verify(client, times(2)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        clock.advanceSeconds(31);
        var refreshedToken = response("{\"errcode\":0,\"access_token\":\"access-token-2\",\"expires_in\":7200}");
        var refreshedUsers = response("{\"errcode\":0,\"userlist\":[]}");
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(refreshedToken, refreshedUsers);
        assertThat(gateway.fetchPage(SOURCE, 1, 1).total()).isEqualTo(0L);
        verify(client, times(4)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void sendsOfficialEndpointsAndRejectsCrossSourcePagination() throws Exception {
        var client = mock(HttpClient.class);
        when(client.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        var tokenResponse = response("{\"errcode\":0,\"access_token\":\"access-token\",\"expires_in\":7200}");
        var usersResponse = response("{\"errcode\":0,\"userlist\":[]}");
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(tokenResponse, usersResponse);
        var gateway = new WecomDirectoryGateway(SOURCE, "corp fixture", "secret+fixture", 7L, client,
                Clock.systemUTC());

        gateway.fetchPage(SOURCE, 1, 100);

        var requests = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, times(2)).send(requests.capture(), any(HttpResponse.BodyHandler.class));
        assertThat(requests.getAllValues().get(0).uri().toASCIIString())
                .isEqualTo("https://qyapi.weixin.qq.com/cgi-bin/gettoken?corpid=corp+fixture&corpsecret=secret%2Bfixture");
        assertThat(requests.getAllValues().get(1).uri().toASCIIString())
                .isEqualTo("https://qyapi.weixin.qq.com/cgi-bin/user/list?access_token=access-token&department_id=7&fetch_child=1");
        assertThat(requests.getAllValues()).allSatisfy(request -> assertThat(request.headers().firstValue("Accept"))
                .hasValue("application/json"));

        assertThatThrownBy(() -> gateway.fetchPage(new DirectorySourceKey("other", "wecom-directory"), 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> gateway.fetchPage(SOURCE, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> gateway.fetchPage(SOURCE, 1, 101)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsProviderErrorsMalformedListsAndRedirectFollowingClients() throws Exception {
        var client = mock(HttpClient.class);
        when(client.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        var errorResponse = response("{\"errcode\":40014,\"errmsg\":\"invalid access token\"}");
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(errorResponse);
        var gateway = new WecomDirectoryGateway(SOURCE, "corp-fixture", "secret-fixture", 1L, client,
                Clock.systemUTC());
        assertThatThrownBy(() -> gateway.fetchPage(SOURCE, 1, 1))
                .isInstanceOf(DirectoryIntegrationException.class)
                .satisfies(error -> assertThat(((DirectoryIntegrationException) error).errorCode())
                        .isEqualTo("DIRECTORY_BUSINESS_FAILED"));

        when(client.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        var duplicateToken = response("{\"errcode\":0,\"access_token\":\"access-token\",\"expires_in\":7200}");
        var duplicateUsers = response("{\"errcode\":0,\"userlist\":[{\"userid\":\"alice\",\"name\":\"Alice\"},{\"userid\":\"alice\",\"name\":\"Duplicate\"}]}");
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(duplicateToken, duplicateUsers);
        assertThatThrownBy(() -> gateway.fetchPage(SOURCE, 1, 2))
                .isInstanceOf(DirectoryIntegrationException.class)
                .satisfies(error -> assertThat(((DirectoryIntegrationException) error).errorCode())
                        .isEqualTo("DIRECTORY_RESPONSE_INVALID"));

        var redirecting = mock(HttpClient.class);
        when(redirecting.followRedirects()).thenReturn(HttpClient.Redirect.ALWAYS);
        assertThatThrownBy(() -> new WecomDirectoryGateway(SOURCE, "corp-fixture", "secret-fixture", 1L,
                redirecting, Clock.systemUTC())).isInstanceOf(IllegalArgumentException.class);
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<byte[]> response(String body) {
        var response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        return (HttpResponse<byte[]>) response;
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        private MutableClock(Instant initial) {
            current = new AtomicReference<>(initial);
        }

        private void advanceSeconds(long seconds) {
            current.updateAndGet(value -> value.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
