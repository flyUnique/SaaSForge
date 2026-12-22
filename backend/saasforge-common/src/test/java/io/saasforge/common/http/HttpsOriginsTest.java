package io.saasforge.common.http;

import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpsOriginsTest {
    @Test
    void canonicalizesOnlyHttpsNetworkOriginsWithoutLosingPortIdentity() {
        assertThat(HttpsOrigins.canonical(URI.create("https://EXAMPLE.com/path?q=x"))).isEqualTo("https://example.com:443");
        assertThat(HttpsOrigins.canonical(URI.create("https://example.com:8443/"))).isEqualTo("https://example.com:8443");
        assertThat(HttpsOrigins.canonical(URI.create("https://[2001:db8::1]/"))).isEqualTo("https://[2001:db8::1]:443");
        for (String bad : new String[]{"http://example.com", "https://user:pass@example.com", "https://example.com/#x",
                "https://example.com:0", "https://example.com:65536", "//example.com", "https://example.com./"}) {
            assertThatThrownBy(() -> HttpsOrigins.canonical(URI.create(bad))).isInstanceOf(IllegalArgumentException.class);
        }
    }    @org.junit.jupiter.api.Test
    void originRegistrationAcceptsNormalDefaultPortSpellingButRejectsPathsAndQueries() {
        assertThat(HttpsOrigins.requireOrigin(URI.create("https://EXAMPLE.com"))).isEqualTo("https://example.com:443");
        assertThat(HttpsOrigins.requireOrigin(URI.create("https://example.com:8443/"))).isEqualTo("https://example.com:8443");
        for (String value : java.util.List.of("https://example.com/path", "https://example.com?secret=x", "https://example.com/#fragment")) {
            assertThatThrownBy(() -> HttpsOrigins.requireOrigin(URI.create(value))).isInstanceOf(IllegalArgumentException.class);
        }
    }

}
