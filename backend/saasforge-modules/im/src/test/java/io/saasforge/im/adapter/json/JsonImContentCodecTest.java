package io.saasforge.im.adapter.json;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonImContentCodecTest {
    private final JsonImContentCodec codec = new JsonImContentCodec(new tools.jackson.databind.json.JsonMapper());

    @Test
    void messageStorageContainsOrdinaryStructuredJsonWithoutKeyConfiguration() throws Exception {
        String stored = codec.encode(ImContent.text("plain message"));
        assertThat(new tools.jackson.databind.json.JsonMapper().readTree(stored).at("/parts/0/text").asText())
                .isEqualTo("plain message");
        assertThat(codec.decode(stored)).isEqualTo(ImContent.text("plain message"));
    }

    @Test
    void malformedContentAndObsoleteCipherEnvelopeAreRejected() {
        assertThatThrownBy(() -> codec.decode("not json")).isInstanceOf(ImException.class);
        assertThatThrownBy(() -> codec.decode("{\"keyVersion\":\"v1\",\"ciphertext\":\"old\"}"))
                .isInstanceOf(ImException.class);
        assertThatThrownBy(() -> codec.decode("{\"parts\":[]}"))
                .isInstanceOf(ImException.class);
    }

    @Test
    void aggregateContentLimitAppliesOnEncodingAndReading() {
        var part = ImContent.text("a".repeat(32000)).parts().getFirst();
        assertThatThrownBy(() -> codec.encode(new ImContent(Collections.nCopies(3, part))))
                .isInstanceOf(ImException.class);
        assertThatThrownBy(() -> codec.decode(" ".repeat(65537))).isInstanceOf(ImException.class);
    }

    @Test
    void requestDigestIsStableAcrossMapOrderAndKeepsScopeCoordinates() {
        assertThat(codec.fingerprint(Map.of("app", "1", "tenant", "2")))
                .isEqualTo(codec.fingerprint(Map.of("tenant", "2", "app", "1")))
                .isNotEqualTo(codec.fingerprint(Map.of("app", "3", "tenant", "2")));
    }
}
