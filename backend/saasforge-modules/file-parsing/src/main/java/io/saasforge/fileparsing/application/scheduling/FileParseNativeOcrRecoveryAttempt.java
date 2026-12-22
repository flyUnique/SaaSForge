package io.saasforge.fileparsing.application.scheduling;

import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.file.application.FileStorageWriteUnknownException;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecution;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;

import java.time.Instant;

/** The current owning stage or case can recover an existing effect without acquiring a provider lease. */
public sealed interface FileParseNativeOcrRecoveryAttempt extends ProviderHttpCredentials.Attempt {
    String WRITEBACK_FAILED = "OCR_NATIVE_RESULT_WRITEBACK_FAILED";

    static FileParseStageExecutionException writebackFailed(RuntimeException failure) {
        if (failure instanceof FileStorageWriteUnknownException)
            return new FileParseStageExecutionException("FILE_STORAGE_WRITE_UNKNOWN", false, failure);
        return new FileParseStageExecutionException(WRITEBACK_FAILED, true, failure);
    }

    FileParseNativeOcrSource source();

    record Formal(FileParseNativeOcrSource.Formal source) implements FileParseNativeOcrRecoveryAttempt {
        @Override public Long tenantId() { return source.execution().tenantId(); }
        @Override public Long sourceAppId() { return source.execution().sourceAppId(); }
        @Override public Instant deadline() { return source.expiresAt(); }
    }

    record Debug(FileParseNativeOcrSource.Debug source, FileParseDebugExecution execution) implements FileParseNativeOcrRecoveryAttempt {
        @Override public Long tenantId() { return execution.scope().tenantId(); }
        @Override public Long sourceAppId() { return execution.scope().sourceAppId(); }
        @Override public Instant deadline() { return source.expiresAt(); }
    }
}
