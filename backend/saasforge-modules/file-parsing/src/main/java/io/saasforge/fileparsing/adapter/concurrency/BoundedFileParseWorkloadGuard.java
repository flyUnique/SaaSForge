package io.saasforge.fileparsing.adapter.concurrency;

import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;

import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public final class BoundedFileParseWorkloadGuard implements FileParseWorkloadGuard {

    private final FileParseScopedLimiter aiLimiter;
    private final Semaphore pdfRenderPermits;

    public BoundedFileParseWorkloadGuard(FileParsingProperties.Execution settings) {
        Objects.requireNonNull(settings, "settings must not be null").validate();
        this.aiLimiter = new FileParseScopedLimiter(
                settings.getMaxConcurrentAiCalls(),
                settings.getMaxConcurrentAiCallsPerTenant()
        );
        this.pdfRenderPermits = new Semaphore(settings.getMaxConcurrentPdfRenders(), true);
    }

    @Override
    public <T> T withAiPermit(Long tenantId, Supplier<T> operation) {
        Objects.requireNonNull(operation, "operation must not be null");
        try (var ignored = aiLimiter.acquire(
                Objects.requireNonNull(tenantId, "tenantId must not be null"),
                "FILE_PARSE_AI_CONCURRENCY_INTERRUPTED"
        )) {
            return operation.get();
        }
    }

    @Override
    public PdfRenderPermit acquirePdfRenderPermit() {
        try {
            pdfRenderPermits.acquire();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new FileParseStageExecutionException("FILE_PARSE_PDF_RENDER_INTERRUPTED", true, exception);
        }
        AtomicBoolean released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)) {
                pdfRenderPermits.release();
            }
        };
    }
}
