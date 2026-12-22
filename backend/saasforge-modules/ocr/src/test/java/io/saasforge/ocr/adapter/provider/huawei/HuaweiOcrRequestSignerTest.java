package io.saasforge.ocr.adapter.provider.huawei;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class HuaweiOcrRequestSignerTest {
    // Literal vectors evaluated with Huawei's official Python SDK Signer, not the Java implementation.
    @ParameterizedTest
    @CsvSource({"false,d1d5b6cec9264f24ecaf6b085cc667da290dadc18ee27facc660e89b291c0a88",
            "true,85108f176c3ef6fcef07ed5dd13046157875a156c3377b919e32f717887e1a3c"})
    void matchesOfficialSdkVectorsIncludingPortAndTemporaryToken(boolean temporary, String signature) {
        var signer = new HuaweiOcrRequestSigner("synthetic-ak", "synthetic-sk", temporary ? "synthetic-token" : null,
                Clock.fixed(Instant.parse("2026-10-24T01:02:03Z"), ZoneOffset.UTC));
        var headers = signer.headers(URI.create("https://ocr.example.test:8443/v2/synthetic-project/ocr/general-text"),
                "synthetic-project", "{\"url\":\"https://files.example.test/a.png?token=a%2Bb\"}".getBytes(StandardCharsets.UTF_8));
        assertThat(headers.get("Authorization")).endsWith("Signature=" + signature);
        assertThat(headers.get("host")).isEqualTo("ocr.example.test:8443");
    }
}
