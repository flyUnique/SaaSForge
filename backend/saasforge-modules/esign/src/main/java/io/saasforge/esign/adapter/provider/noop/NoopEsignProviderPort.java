package io.saasforge.esign.adapter.provider.noop;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderSmsNoticeStatus;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderPrepareFlowCommand;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignedFileDownload;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;

public final class NoopEsignProviderPort implements EsignProviderPort {

    private static final Duration SIGN_URL_TTL = Duration.ofDays(7);

    @Override
    public EsignProvider provider() {
        return EsignProvider.ESIGNBAO;
    }

    @Override
    public EsignProviderCreatedFlow createFlow(EsignProviderPrepareFlowCommand command) {
        return new EsignProviderCreatedFlow(
                "noop-flow-" + command.flowNo(),
                "noop-file-" + command.sourceFileCode(),
                EsignProviderSmsNoticeStatus.NOT_REQUESTED,
                null
        );
    }

    @Override
    public EsignProviderPreparedSigner prepareSigner(String providerFlowId, EsignSigner signer) {
        return new EsignProviderPreparedSigner(
                signer.signerKey(),
                "noop-signer-" + signer.id(),
                signer.providerAccountId(),
                signer.providerOrganizationId(),
                URI.create("https://esign.local/sign/" + providerFlowId + "/" + signer.signerKey()),
                Instant.now().plus(SIGN_URL_TTL)
        );
    }

    @Override
    public EsignProviderCallback verifyAndParseCallback(EsignProviderCallbackRequest request) {
        throw new UnsupportedOperationException("noop esign provider does not support callback parsing");
    }

    @Override
    public EsignSignedFileDownload downloadSignedFile(long tenantId, String providerFlowId) {
        return new EsignSignedFileDownload(
                providerFlowId + ".pdf",
                "application/pdf",
                "%PDF-1.4\n%%EOF".getBytes(StandardCharsets.UTF_8)
        );
    }

    @Override
    public void cancelFlow(long tenantId, String providerFlowId) {
        // Deterministic no-op provider cancellation.
    }
}
