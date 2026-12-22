package io.saasforge.app.web.support;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class ClientRequestAttributesTest {

    @Test
    void sourceIpUsesFirstForwardedAddress() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "203.0.113.8, 10.0.0.12");
        request.setRemoteAddr("198.51.100.7");

        assertThat(ClientRequestAttributes.sourceIp(request)).isEqualTo("203.0.113.8");
    }

    @Test
    void sourceIpFallsBackToRemoteAddressWhenForwardedAddressIsBlank() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "   ");
        request.setRemoteAddr("198.51.100.7");

        assertThat(ClientRequestAttributes.sourceIp(request)).isEqualTo("198.51.100.7");
    }

    @Test
    void deviceIdUsesBodyValueBeforeHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Device-Id", "header-device");

        assertThat(ClientRequestAttributes.deviceId(request, " body-device "))
                .isEqualTo("body-device");
    }

    @Test
    void deviceIdFallsBackToHeaderWhenBodyValueIsBlank() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Device-Id", " header-device ");

        assertThat(ClientRequestAttributes.deviceId(request, " "))
                .isEqualTo("header-device");
    }
}
