package io.saasforge.ocr.adapter.provider.volcengine;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.assertThat;

class VolcengineOcrRequestSignerTest {
    // Independent vectors generated with official volc-sdk-java 1.0.289 SignerV4Impl, not this implementation.
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void matchesOfficialSdkSignatureIncludingOptionalStsToken(boolean sts) {
        var signer = new VolcengineOcrRequestSigner("cn-north-1", "test-access-key", "test-secret-key", sts ? "test-session-token" : null, VolcengineOcrProviderTest.CLOCK);
        var headers = signer.headers(URI.create("https://visual.volcengineapi.com/"), "Action=OCRNormal&Version=2020-08-26",
                "image_url=https%3A%2F%2Ffiles.example.test%2Finput.png%3Ftoken%3Da%2Bb%26name%3D%25E4%25B8%25AD".getBytes(StandardCharsets.UTF_8));
        String signed = "content-type;host;x-content-sha256;x-date" + (sts ? ";x-security-token" : "");
        String signature = sts ? "7d2a55407d1235a81bdfb7a911e6b95b80ee47a522739833de70bc0d06493e14" : "6802c447d3c48720bd18ae98b594d033701cfb74d59a8191d2b93f4f9e9050e9";
        assertThat(headers.get("Authorization")).isEqualTo("HMAC-SHA256 Credential=test-access-key/20261023/cn-north-1/cv/request, SignedHeaders=" + signed + ", Signature=" + signature);
        assertThat(headers).doesNotContainKey("host"); // HttpClient supplies Host itself.
        if (!sts) assertThat(headers).doesNotContainKey("x-security-token");
    }
}
