package io.saasforge.esign.port;

import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignSigner;

import java.util.Objects;

public interface EsignProviderPort {
    interface ExecutionBound extends EsignProviderPort {
        EsignProviderPort bindSigning(EsignProviderExecution execution);
    }

    static EsignProviderPort bind(EsignProviderPort provider, EsignProviderExecution execution) {
        return provider instanceof ExecutionBound scoped ? Objects.requireNonNull(scoped.bindSigning(execution)) : provider;
    }

    record PendingCreation(boolean preparationActive, String providerFlowId, String providerFileId) { }

    default PendingCreation inspectPendingCreation(Long prepareJobId) { return null; }

    EsignProvider provider();
    EsignProviderCreatedFlow createFlow(EsignProviderPrepareFlowCommand command);
    EsignProviderPreparedSigner prepareSigner(String providerFlowId, EsignSigner signer);
    EsignProviderCallback verifyAndParseCallback(EsignProviderCallbackRequest request);
    EsignSignedFileDownload downloadSignedFile(long tenantId, String providerFlowId);
    default void cancelFlow(long tenantId, String providerFlowId) {
        throw new UnsupportedOperationException("esign provider cancellation is not supported");
    }
}
