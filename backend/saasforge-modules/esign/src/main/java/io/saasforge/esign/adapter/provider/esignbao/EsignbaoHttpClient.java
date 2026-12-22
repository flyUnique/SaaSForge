package io.saasforge.esign.adapter.provider.esignbao;

import io.saasforge.esign.application.command.EsignKeywordQuery;
import io.saasforge.esign.domain.EsignSigner;

import java.net.URI;
import java.util.List;

public interface EsignbaoHttpClient {
    default EsignbaoUploadFileResult uploadLocalFile(String filename, String contentType, byte[] content) {
        return uploadLocalFile(
                filename,
                contentType,
                content,
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document".equalsIgnoreCase(contentType)
        );
    }

    EsignbaoUploadFileResult uploadLocalFile(
            String filename,
            String contentType,
            byte[] content,
            boolean convertToPdf
    );

    EsignbaoFileStatusResult queryFileStatus(String providerFileId);

    EsignbaoCreateFlowResult createFlow(EsignbaoCreateFlowRequest request);

    EsignbaoSignUrlResult fetchSignUrl(String providerFlowId, EsignSigner signer);

    EsignbaoSignedFileResult downloadSignedFile(String providerFlowId);

    EsignbaoDownloadedFileResult downloadFile(URI downloadUri);

    List<EsignbaoKeywordPositionResult> resolveKeywordPositions(
            String providerFileId,
            List<EsignKeywordQuery> keywords
    );

    void revokeFlow(String providerFlowId);
}
