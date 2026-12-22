package io.saasforge.esign.adapter.provider.noop;

import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.command.EsignKeywordQuery;
import io.saasforge.esign.port.EsignDocumentProviderPort;

import java.net.URI;
import java.util.List;

public final class NoopEsignDocumentProviderPort implements EsignDocumentProviderPort {

    @Override
    public ProviderDocumentReference upload(ProviderDocumentUpload request) {
        throw EsignException.providerUnavailable();
    }

    @Override
    public ProviderDocumentState queryStatus(
            Long tenantId,
            ProviderDocumentReference reference,
            boolean requirePdfReady
    ) {
        throw EsignException.providerUnavailable();
    }

    @Override
    public DownloadedProviderDocument download(
            Long tenantId,
            ProviderDocumentReference reference,
            URI downloadUri
    ) {
        throw EsignException.providerUnavailable();
    }

    @Override
    public List<ProviderKeywordPosition> resolveKeywordPositions(
            Long tenantId,
            ProviderDocumentReference reference,
            List<EsignKeywordQuery> keywords
    ) {
        throw EsignException.providerUnavailable();
    }
}
