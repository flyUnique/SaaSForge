package io.saasforge.ocr.application;

import io.saasforge.file.port.SystemFileStorageProof;

import java.time.Instant;

/** Identifies the worker that is preparing the source accepted by the recognition job. */
public record OcrFileStorageProof(Long tenantId, Long sourceAppId, Long jobId, int attempt,
                                  Instant startedAt, Long recognitionId) implements SystemFileStorageProof {
    public static final String PURPOSE = "ocr";

    public String reference() {
        return "ocr-job:" + jobId + ":attempt:" + attempt;
    }
}
