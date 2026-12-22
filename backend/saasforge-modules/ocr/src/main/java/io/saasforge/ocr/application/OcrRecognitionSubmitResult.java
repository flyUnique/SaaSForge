package io.saasforge.ocr.application;

import io.saasforge.asynctask.core.AsyncJobStatus;

public record OcrRecognitionSubmitResult(Long recognitionId, Long jobId, AsyncJobStatus status, boolean reusedExisting) { }
