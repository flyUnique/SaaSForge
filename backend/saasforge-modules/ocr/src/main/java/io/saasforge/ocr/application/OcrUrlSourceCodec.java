package io.saasforge.ocr.application;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.ocr.domain.OcrUrlSourceSnapshot;
import io.saasforge.security.crypto.AesGcmCredentialCipher;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Protects query-bearing access URLs; ordinary public content does not require credential keys. */
public final class OcrUrlSourceCodec {
    private final AesGcmCredentialCipher cipher;

    public OcrUrlSourceCodec(AesGcmCredentialCipher cipher) {
        this.cipher = cipher;
    }

    public OcrUrlSourceSnapshot capture(Long tenantId, Long appId, Long recognitionId, OcrUrlInput input) {
        validateOwnership(tenantId, appId, recognitionId);
        if (input == null) {
            throw invalidSource();
        }
        String digest = input.digest();
        if (input.url().getRawQuery() == null) {
            return new OcrUrlSourceSnapshot(input.url().toString(), null, input.filename(), input.contentType(),
                    input.imageWidth(), input.imageHeight(), digest);
        }
        requireCipher();
        byte[] plaintext = input.url().toString().getBytes(StandardCharsets.UTF_8);
        try {
            return new OcrUrlSourceSnapshot(null, cipher.encrypt(authenticatedData(tenantId, appId, recognitionId, digest), plaintext),
                    input.filename(), input.contentType(), input.imageWidth(), input.imageHeight(), digest);
        } catch (IllegalArgumentException failure) {
            throw invalidSource();
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    public OcrUrlInput restore(Long tenantId, Long appId, Long recognitionId, OcrUrlSourceSnapshot snapshot) {
        validateOwnership(tenantId, appId, recognitionId);
        if (snapshot == null) {
            throw invalidSource();
        }
        byte[] plaintext = null;
        try {
            String source = snapshot.url();
            if (snapshot.credential() != null) {
                requireCipher();
                plaintext = cipher.decrypt(authenticatedData(tenantId, appId, recognitionId, snapshot.digest()), snapshot.credential());
                source = new String(plaintext, StandardCharsets.UTF_8);
            }
            var input = new OcrUrlInput(URI.create(source), snapshot.filename(), snapshot.contentType(),
                    snapshot.imageWidth(), snapshot.imageHeight());
            if (!input.digest().equals(snapshot.digest())
                    || (snapshot.url() != null && input.url().getRawQuery() != null)) {
                throw invalidSource();
            }
            return input;
        } catch (IllegalArgumentException failure) {
            throw invalidSource();
        } finally {
            if (plaintext != null) {
                Arrays.fill(plaintext, (byte) 0);
            }
        }
    }

    private static byte[] authenticatedData(Long tenantId, Long appId, Long recognitionId, String digest) {
        return Sha256Digests.framed("OCR_URL_SOURCE_V1", tenantId.toString(), appId.toString(), recognitionId.toString(), digest)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static void validateOwnership(Long tenantId, Long appId, Long recognitionId) {
        if (tenantId == null || tenantId <= 0 || appId == null || appId <= 0 || recognitionId == null || recognitionId <= 0) {
            throw invalidSource();
        }
    }

    private void requireCipher() {
        if (cipher == null) {
            throw new OcrCapabilityException("OCR_URL_CREDENTIALS_UNAVAILABLE", "OCR URL credential protection is unavailable", false);
        }
    }

    private static OcrCapabilityException invalidSource() {
        return new OcrCapabilityException("OCR_URL_SOURCE_INVALID", "OCR URL source is invalid", false);
    }
}
