package io.saasforge.fileparsing.port;

import java.util.function.Supplier;

/** Bounds local file-parsing work that consumes a shared external or CPU resource. */
public interface FileParseWorkloadGuard {

    <T> T withAiPermit(Long tenantId, Supplier<T> operation);

    /**
     * Blocks until one PDF render slot is available and returns its non-null, uniquely owned permit.
     * The caller must close the permit exactly once, including cancellation and submission-failure paths.
     * Implementations are not required to tolerate duplicate closes.
     */
    PdfRenderPermit acquirePdfRenderPermit();

    default <T> T withPdfRenderPermit(Supplier<T> operation) {
        try (PdfRenderPermit ignored = acquirePdfRenderPermit()) {
            return operation.get();
        }
    }

    @FunctionalInterface
    interface PdfRenderPermit extends AutoCloseable {

        /** Releases the slot; implementations must not block or throw. */
        @Override
        void close();
    }

    static FileParseWorkloadGuard unlimited() {
        return UnlimitedHolder.INSTANCE;
    }

    final class UnlimitedHolder {

        private static final FileParseWorkloadGuard INSTANCE = new FileParseWorkloadGuard() {
            @Override
            public <T> T withAiPermit(Long tenantId, Supplier<T> operation) {
                return operation.get();
            }

            @Override
            public PdfRenderPermit acquirePdfRenderPermit() {
                return () -> { };
            }
        };

        private UnlimitedHolder() {
        }
    }
}
