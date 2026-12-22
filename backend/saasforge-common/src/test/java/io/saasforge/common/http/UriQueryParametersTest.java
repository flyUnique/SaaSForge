package io.saasforge.common.http;

import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UriQueryParametersTest {
    @Test
    void decodesOnceAndPreservesEmbeddedQuerySeparators() {
        assertThat(UriQueryParameters.singleValues(URI.create("https://example.test/?url=https%3A%2F%2Fapp.test%2F%3Fx%3D1%26y%3D2&channel=company+web")))
                .containsEntry("url", "https://app.test/?x=1&y=2").containsEntry("channel", "company web");
        assertThat(UriQueryParameters.singleValues(URI.create("https://example.test/"))).isEmpty();
    }

    @Test void parsesFormEncodedValuesWithoutConstructingASyntheticUri() {
        assertThat(UriQueryParameters.singleEncodedValues("code=a%2Bb&state=s"))
                .containsEntry("code","a+b").containsEntry("state","s");
        assertThatThrownBy(()->UriQueryParameters.singleEncodedValues("code=a&%63ode=b")).hasMessageNotContaining("code=a");
    }

    @Test
    void rejectsDuplicateDecodedNamesAndEmptyNamesWithoutEchoingTheConfiguredUrl() {
        for (String query : new String[]{"url=one&url=two", "url=one&%75rl=two", "=private-value", "url=one&"}) {
            assertThatThrownBy(() -> UriQueryParameters.singleValues(URI.create("https://example.test/?" + query)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("private-value");
        }
    }
}
