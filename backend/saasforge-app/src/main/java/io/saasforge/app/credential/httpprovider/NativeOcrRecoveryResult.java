package io.saasforge.app.credential.httpprovider;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.ocr.domain.OcrProviderResult;
import tools.jackson.core.JacksonException;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;

/** Writeback staging holds the bounded result already sanitized by the managed supplier adapter. */
final class NativeOcrRecoveryResult {
    private static final int MAX_BYTES = 20 * 1024 * 1024;
    private static final tools.jackson.databind.ObjectMapper JSON = JsonContractSupport.strictMapper();

    private NativeOcrRecoveryResult() { }

    static byte[] write(OcrProviderResult result) {
        var bounded = new BoundedBytes();
        try {
            JSON.writeValue(bounded, result);
            return bounded.bytes.toByteArray();
        } catch (JacksonException rejected) {
            throw invalid();
        }
    }

    static OcrProviderResult read(byte[] bytes) {
        if (bytes.length < 1 || bytes.length > MAX_BYTES) throw invalid();
        try {
            return JSON.readValue(bytes, OcrProviderResult.class);
        } catch (JacksonException rejected) {
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("OCR_NATIVE_RECOVERY_RESULT_INVALID");
    }

    private static final class BoundedBytes extends OutputStream {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        @Override public void write(int value) {
            requireCapacity(1);
            bytes.write(value);
        }

        @Override public void write(byte[] values, int offset, int length) {
            requireCapacity(length);
            bytes.write(values, offset, length);
        }

        private void requireCapacity(int length) {
            if (length > MAX_BYTES - bytes.size()) throw invalid();
        }
    }
}
