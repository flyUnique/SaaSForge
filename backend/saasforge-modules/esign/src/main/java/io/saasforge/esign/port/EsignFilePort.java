package io.saasforge.esign.port;

import io.saasforge.security.SecurityContext;

public interface EsignFilePort {
    interface OwnedArchive extends EsignFilePort {
        String saveOwnedSignedArchive(SecurityContext context, EsignArchiveStorageProof proof, String filename, byte[] content);
    }

    interface OwnedPreparation extends EsignFilePort {
        String describeBoundSourceContentType(SecurityContext context, BoundSource source);

        EsignSourceFile openOwnedPreparationSource(SecurityContext context, EsignPrepareStorageProof.FlowSource source);
    }

    record BoundSource(String fileCode, String bizType, String bizId, String bizRole) { }

    EsignSourceFile openSourceFile(SecurityContext context, String fileCode, String bizType, String bizId);
    String saveSignedFileReplacingActiveRole(SecurityContext context, String bizType, String bizId,
                                             String filename, String contentType, byte[] content,
                                             String idempotencyKey);
}
