package io.saasforge.ocr.application;

import io.saasforge.ocr.domain.OcrUrlSourceSnapshot;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.security.crypto.EncryptedCredential;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.security.SecureRandom;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrUrlSourceCodecTest {
    private static final OcrUrlInput SIGNED = new OcrUrlInput(
            URI.create("https://images.example.test/a%2Fb.png?token=secret-value&part=2&part=1"), "page.png", "image/png", 200, 100);

    @Test
    void ordinaryUrlRoundTripsWithoutRequiringCredentialKeys() {
        var codec = new OcrUrlSourceCodec(null);
        var input = new OcrUrlInput(URI.create("http://images.example.test/page.png"), "page.png", "image/png");

        var snapshot = codec.capture(10L, 20L, 30L, input);

        assertThat(snapshot.url()).isEqualTo(input.url().toString());
        assertThat(snapshot.credential()).isNull();
        assertThat(codec.restore(10L, 20L, 30L, snapshot)).isEqualTo(input);
        assertThat(snapshot.toString()).doesNotContain("images.example.test");
    }

    @Test
    void signedUrlUsesAuthenticatedEncryptionAndSurvivesJsonPersistence() {
        var codec = codec(Map.of("v1", key(1)), "v1");
        var snapshot = codec.capture(10L, 20L, 30L, SIGNED);

        assertThat(snapshot.url()).isNull();
        assertThat(snapshot.credential()).isNotNull();
        var mapper = new JsonMapper();
        String json = mapper.writeValueAsString(snapshot);
        assertThat(json).doesNotContain("secret-value", "images.example.test", "token=");
        var persisted = mapper.readValue(json, OcrUrlSourceSnapshot.class);
        assertThat(codec.restore(10L, 20L, 30L, persisted)).isEqualTo(SIGNED);
        assertThat(snapshot.toString()).doesNotContain("secret-value", "images.example.test", "token=");
        assertThat(codec.capture(10L, 20L, 30L, SIGNED).credential()).isNotEqualTo(snapshot.credential());
    }

    @Test
    void missingKeysRejectCredentialUrlsWithSafeNonRetryableErrors() {
        var codec = new OcrUrlSourceCodec(null);

        assertSafeFailure(() -> codec.capture(10L, 20L, 30L, SIGNED), "OCR_URL_CREDENTIALS_UNAVAILABLE");
        var emptyQuery = new OcrUrlInput(URI.create("https://images.example.test/page.png?"), "page.png", "image/png");
        assertSafeFailure(() -> codec.capture(10L, 20L, 30L, emptyQuery), "OCR_URL_CREDENTIALS_UNAVAILABLE");
    }

    @Test
    void credentialsCannotBeCopiedAcrossTenantsAppsOrRecognitions() {
        var codec = codec(Map.of("v1", key(1)), "v1");
        var snapshot = codec.capture(10L, 20L, 30L, SIGNED);

        assertSafeFailure(() -> codec.restore(11L, 20L, 30L, snapshot), "OCR_URL_SOURCE_INVALID");
        assertSafeFailure(() -> codec.restore(10L, 21L, 30L, snapshot), "OCR_URL_SOURCE_INVALID");
        assertSafeFailure(() -> codec.restore(10L, 20L, 31L, snapshot), "OCR_URL_SOURCE_INVALID");
    }

    @Test
    void restoringChecksCredentialIntegrityMetadataAndTheExactSourceDigest() {
        var codec = codec(Map.of("v1", key(1)), "v1");
        var snapshot = codec.capture(10L, 20L, 30L, SIGNED);
        var badCredential = new EncryptedCredential("AAAA", snapshot.credential().nonce(), "v1");

        assertSafeFailure(() -> codec.restore(10L, 20L, 30L, copy(snapshot, badCredential, snapshot.filename(), snapshot.digest())), "OCR_URL_SOURCE_INVALID");
        assertSafeFailure(() -> codec.restore(10L, 20L, 30L, copy(snapshot, snapshot.credential(), "other.png", snapshot.digest())), "OCR_URL_SOURCE_INVALID");
        assertSafeFailure(() -> codec.restore(10L, 20L, 30L, copy(snapshot, snapshot.credential(), snapshot.filename(), "0".repeat(64))), "OCR_URL_SOURCE_INVALID");
    }

    @Test
    void rotationCanReadRetainedOldKeysWhileNewCapturesUseTheActiveVersion() {
        var oldCodec = codec(Map.of("v1", key(1)), "v1");
        var oldSnapshot = oldCodec.capture(10L, 20L, 30L, SIGNED);
        var rotated = codec(Map.of("v1", key(1), "v2", key(2)), "v2");

        assertThat(rotated.restore(10L, 20L, 30L, oldSnapshot)).isEqualTo(SIGNED);
        assertThat(rotated.capture(10L, 20L, 31L, SIGNED).credential().keyVersion()).isEqualTo("v2");
        assertSafeFailure(() -> codec(Map.of("v2", key(2)), "v2").restore(10L, 20L, 30L, oldSnapshot), "OCR_URL_SOURCE_INVALID");
        assertSafeFailure(() -> new OcrUrlSourceCodec(null).restore(10L, 20L, 30L, oldSnapshot), "OCR_URL_CREDENTIALS_UNAVAILABLE");
    }

    @Test
    void plainSnapshotsCannotBypassCredentialProtectionOrSourceIntegrity() {
        var codec = new OcrUrlSourceCodec(null);
        var plaintextSigned = new OcrUrlSourceSnapshot(SIGNED.url().toString(), null,
                SIGNED.filename(), SIGNED.contentType(), SIGNED.imageWidth(), SIGNED.imageHeight(), SIGNED.digest());
        assertSafeFailure(() -> codec.restore(10L, 20L, 30L, plaintextSigned), "OCR_URL_SOURCE_INVALID");
        var wrongDigest = new OcrUrlSourceSnapshot("https://images.example.test/page.png", null, "page.png", "image/png", null, null, "0".repeat(64));
        assertSafeFailure(() -> codec.restore(10L, 20L, 30L, wrongDigest), "OCR_URL_SOURCE_INVALID");
    }

    @Test
    void requiresCompletePositiveOwnershipAndExactlyOneStoredSource() {
        var codec = codec(Map.of("v1", key(1)), "v1");
        assertSafeFailure(() -> codec.capture(null, 20L, 30L, SIGNED), "OCR_URL_SOURCE_INVALID");
        assertSafeFailure(() -> codec.capture(10L, 0L, 30L, SIGNED), "OCR_URL_SOURCE_INVALID");
        assertSafeFailure(() -> codec.capture(10L, 20L, -1L, SIGNED), "OCR_URL_SOURCE_INVALID");
        var credential = codec.capture(10L, 20L, 30L, SIGNED).credential();
        assertThatThrownBy(() -> new OcrUrlSourceSnapshot(null, null, "page.png", "image/png", null, null, SIGNED.digest()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OcrUrlSourceSnapshot(SIGNED.url().toString(), credential, "page.png", "image/png", null, null, SIGNED.digest()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static OcrUrlSourceSnapshot copy(OcrUrlSourceSnapshot snapshot, EncryptedCredential credential, String filename, String digest) {
        return new OcrUrlSourceSnapshot(null, credential, filename, snapshot.contentType(), snapshot.imageWidth(), snapshot.imageHeight(), digest);
    }

    private static OcrUrlSourceCodec codec(Map<String, byte[]> keys, String activeVersion) {
        return new OcrUrlSourceCodec(new AesGcmCredentialCipher(keys, activeVersion, new SecureRandom()));
    }

    private static byte[] key(int value) {
        byte[] key = new byte[32];
        java.util.Arrays.fill(key, (byte) value);
        return key;
    }

    private static void assertSafeFailure(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation, String code) {
        assertThatThrownBy(operation).isInstanceOf(OcrCapabilityException.class).satisfies(error -> {
            var failure = (OcrCapabilityException) error;
            assertThat(failure.errorCode()).isEqualTo(code);
            assertThat(failure.retryable()).isFalse();
            assertThat(failure.getMessage()).doesNotContain("secret-value", "images.example.test", "token=");
        });
    }
}
