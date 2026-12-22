package io.saasforge.app.auth.client;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ClientRequestOriginTest {

    @Test
    void readsOriginHeaderBeforeReferer() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Origin", "https://admin.example.com");
        request.addHeader("Referer", "https://ignored.example.com/login");

        assertThat(ClientRequestOrigin.resolve(request)).isEqualTo("https://admin.example.com");
    }

    @Test
    void derivesOriginFromRefererWhenOriginHeaderIsAbsent() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Referer", "https://app.app-b.com:8443/login?from=home");

        assertThat(ClientRequestOrigin.resolve(request)).isEqualTo("https://app.app-b.com:8443");
    }

    @Test
    void ignoresInvalidRefererWhenOriginHeaderIsAbsent() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Referer", "not a url");

        assertThat(ClientRequestOrigin.resolve(request)).isNull();
    }
}
