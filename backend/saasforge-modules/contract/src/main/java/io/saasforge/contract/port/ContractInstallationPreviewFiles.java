package io.saasforge.contract.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.security.SecurityContext;

/** Private native installation preview files use the actual scoped job as execution authority. */
public interface ContractInstallationPreviewFiles {
    record Stored(Long fileId,String fileCode,String checksumSha256) {
        public Stored {
            if (fileId==null || fileId<=0 || fileCode==null || fileCode.isBlank() || checksumSha256==null || !checksumSha256.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid native preview File identity");
        }
    }
    Stored save(SecurityContext executor,ContractInstallationPreviewRepository.Request request,AsyncJob job,ContractPdfDocument document,io.saasforge.metadata.installation.NativeExecutionFence fence);
}
