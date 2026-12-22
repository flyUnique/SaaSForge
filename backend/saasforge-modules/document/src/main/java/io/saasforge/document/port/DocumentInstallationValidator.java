package io.saasforge.document.port;

import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;

/** Actual target file/render validation outside transactions, with the unchanged authenticated caller. */
@FunctionalInterface
public interface DocumentInstallationValidator {
    record Validation(String inputDigest, String sourceDigest, String previewDigest) {
        public Validation {
            for (String digest : new String[]{inputDigest, sourceDigest, previewDigest})
                if (digest == null || !digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Exact target digest required");
        }
    }
    Validation validate(SecurityContext original, NativeMetadataOwner owner, DocumentTemplateRevision revision,
            DocumentTemplateContent content, io.saasforge.metadata.installation.NativeExecutionFence fence);
}
