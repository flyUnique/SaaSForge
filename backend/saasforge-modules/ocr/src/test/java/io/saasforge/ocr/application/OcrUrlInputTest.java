package io.saasforge.ocr.application;

import io.saasforge.common.crypto.Sha256Digests;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrUrlInputTest {

    @Test
    void preservesOrdinaryAndSignedHttpUrlsWithoutRewritingTheirQueries() {
        for (String value : List.of("http://images.example.test/page.png",
                "https://images.example.test/a%2Fb.png?part=1&token=a%2Bb&part=2&empty=")) {
            var input = new OcrUrlInput(URI.create(value), "page.png", "image/png", 200, 100);

            assertThat(input.url().toString()).isEqualTo(value);
            assertThat(input.digest()).isEqualTo(Sha256Digests.framed(value, "page.png", "image/png", "200", "100"));
        }
    }

    @Test
    void rejectsMalformedSourcesWithoutIncludingThemInTheError() {
        for (String value : List.of("page.png", "file:///tmp/page.png", "ftp://images.example.test/page.png",
                "https:page.png", "https:/page.png", "https://user:secret@images.example.test/page.png",
                "https://images.example.test/page.png#secret", "https://images.example.test:65536/page.png")) {
            assertThatThrownBy(() -> new OcrUrlInput(URI.create(value), "page.png", "image/png"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining(value)
                    .hasMessageNotContaining("secret");
        }
    }

    @Test
    void requiresImageMetadataAndCompletePositiveDimensions() {
        URI url = URI.create("https://images.example.test/page.png");
        assertThatThrownBy(() -> new OcrUrlInput(null, "page.png", "image/png"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OcrUrlInput(url, " ", "image/png"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OcrUrlInput(url, "page.png", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OcrUrlInput(url, "page.pdf", "application/pdf"))
                .isInstanceOf(IllegalArgumentException.class);
        for (Integer[] dimensions : List.of(new Integer[]{100, null}, new Integer[]{null, 100},
                new Integer[]{0, 100}, new Integer[]{100, -1})) {
            assertThatThrownBy(() -> new OcrUrlInput(url, "page.png", "image/png", dimensions[0], dimensions[1]))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void digestDistinguishesTheExactUrlAndEveryMetadataValue() {
        var original = new OcrUrlInput(URI.create("https://images.example.test/page.png?a=1&b=2"), "page.png", "image/png");
        assertThat(original.digest()).isEqualTo(Sha256Digests.framed(original.url().toString(), "page.png", "image/png", "null", "null"));
        assertThat(new OcrUrlInput(URI.create("https://images.example.test/page.png?b=2&a=1"), "page.png", "image/png").digest())
                .isNotEqualTo(original.digest());
        assertThat(new OcrUrlInput(original.url(), "other.png", "image/png").digest()).isNotEqualTo(original.digest());
        assertThat(new OcrUrlInput(original.url(), "page.png", "image/jpeg").digest()).isNotEqualTo(original.digest());
        assertThat(new OcrUrlInput(original.url(), "page.png", "image/png", 200, 100).digest()).isNotEqualTo(original.digest());
    }

    @Test
    void debugDescriptionDoesNotDiscloseTheSourceOrItsAccessCredentials() {
        var input = new OcrUrlInput(URI.create("https://images.example.test/private.png?token=secret-value"), "page.png", "image/png");

        assertThat(input.toString()).doesNotContain("images.example.test", "private.png", "secret-value", "token=");
    }
}
