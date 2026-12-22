package io.saasforge.esign.support;

import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignSourceFile;
import io.saasforge.security.SecurityContext;

public final class FakeEsignFilePort implements EsignFilePort {

    private final String sourceContentType;

    public FakeEsignFilePort() {
        this("application/pdf");
    }

    public FakeEsignFilePort(String sourceContentType) {
        this.sourceContentType = sourceContentType;
    }

    @Override
    public EsignSourceFile openSourceFile(SecurityContext context, String fileCode, String bizType, String bizId) {
        return new EsignSourceFile("service-agreement.pdf", sourceContentType, new byte[]{1});
    }

    @Override
    public String saveSignedFileReplacingActiveRole(
            SecurityContext context,
            String bizType,
            String bizId,
            String filename,
            String contentType,
            byte[] content,
            String idempotencyKey
    ) {
        throw new UnsupportedOperationException("not needed by this test");
    }
}
