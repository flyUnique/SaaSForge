package io.saasforge.contract.port;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.contract.application.ContractPdfDocument;
import java.time.Instant;
import java.util.Optional;

/** Immutable execution witness; readiness additionally requires the same real job attempt to have succeeded. */
public interface ContractInstallationPreviewProofRepository {
    record Proof(Long id,Long appId,Long requestId,Long jobId,int attempt,String inputDigest,Long fileId,String fileCode,
            String pdfChecksum,int pageCount,Instant validatedAt,Instant expiresAt) {
        public Proof {
            for (var value : new Long[]{id,appId,requestId,jobId,fileId}) if (value==null || value<=0) throw new IllegalArgumentException("Invalid preview proof identity");
            if (attempt<1 || pageCount<1 || fileCode==null || fileCode.isBlank() || inputDigest==null || !inputDigest.matches("[0-9a-f]{64}")
                    || pdfChecksum==null || !pdfChecksum.matches("[0-9a-f]{64}") || validatedAt==null || expiresAt==null || !expiresAt.isAfter(validatedAt))
                throw new IllegalArgumentException("Invalid preview proof");
        }
    }
    void record(ContractInstallationPreviewRepository.Request request,AsyncJob job,ContractPdfDocument document,ContractInstallationPreviewFiles.Stored file,Instant validatedAt,io.saasforge.metadata.installation.NativeExecutionFence fence);
    Optional<Proof> successful(Long appId,Long requestId,Instant now);
}
