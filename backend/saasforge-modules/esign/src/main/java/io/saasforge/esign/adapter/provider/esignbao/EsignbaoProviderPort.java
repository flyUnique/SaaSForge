package io.saasforge.esign.adapter.provider.esignbao;

import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.command.EsignKeywordQuery;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderSmsNoticeStatus;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderPrepareFlowCommand;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignedFileDownload;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

public final class EsignbaoProviderPort implements EsignProviderPort, EsignDocumentProviderPort {

    private static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final int FILE_STATUS_QUERY_MAX_ATTEMPTS = 20;
    private static final Duration FILE_STATUS_QUERY_INTERVAL = Duration.ofMillis(500);

    private final EsignbaoHttpClient httpClient;
    private final Function<EsignProviderCallbackRequest, EsignProviderCallback> callbackVerifier;
    private final boolean smsNoticeEnabled;
    private final Duration fileStatusQueryInterval;
    private final Sleeper sleeper;

    public EsignbaoProviderPort(EsignbaoHttpClient httpClient, EsignbaoProperties properties) {
        this(httpClient, properties, Clock.systemUTC());
    }

    public EsignbaoProviderPort(EsignbaoHttpClient httpClient, EsignbaoProperties properties, Clock clock) {
        this(httpClient, properties, clock, FILE_STATUS_QUERY_INTERVAL, Thread::sleep);
    }

    EsignbaoProviderPort(
            EsignbaoHttpClient httpClient,
            EsignbaoProperties properties,
            Clock clock,
            Duration fileStatusQueryInterval,
            Sleeper sleeper
    ) {
        this(httpClient, properties, new EsignbaoCallbackVerifier(callbackSecret(properties), properties.appId(), clock)::verify,
                fileStatusQueryInterval, sleeper);
    }

    public EsignbaoProviderPort(EsignbaoHttpClient httpClient, EsignbaoProperties properties,
            Function<EsignProviderCallbackRequest, EsignProviderCallback> callbackVerifier) {
        this(httpClient, properties, callbackVerifier, FILE_STATUS_QUERY_INTERVAL, Thread::sleep);
    }

    private EsignbaoProviderPort(EsignbaoHttpClient httpClient, EsignbaoProperties properties,
            Function<EsignProviderCallbackRequest, EsignProviderCallback> callbackVerifier,
            Duration fileStatusQueryInterval, Sleeper sleeper) {
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
        Objects.requireNonNull(properties, "properties must not be null");
        this.fileStatusQueryInterval = Objects.requireNonNull(
                fileStatusQueryInterval, "fileStatusQueryInterval must not be null");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper must not be null");
        smsNoticeEnabled = properties.smsNoticeEnabled();
        this.callbackVerifier = Objects.requireNonNull(callbackVerifier, "callbackVerifier must not be null");
    }

    @Override
    public EsignProvider provider() {
        return EsignProvider.ESIGNBAO;
    }

    @Override
    public EsignProviderCreatedFlow createFlow(EsignProviderPrepareFlowCommand command) {
        EsignbaoUploadFileResult uploaded = httpClient.uploadLocalFile(command.filename(), command.contentType(), command.content());
        return createFlowWithUploadedFile(command, uploaded.providerFileId());
    }

    public EsignProviderCreatedFlow createFlowWithUploadedFile(EsignProviderPrepareFlowCommand command, String providerFileId) {
        waitUntilFileReady(providerFileId, command.contentType());
        boolean effectiveSmsNoticeEnabled = smsNoticeEnabled;
        EsignbaoCreateFlowResult created = httpClient.createFlow(new EsignbaoCreateFlowRequest(
                command.flowNo(), providerFileId, command.signMode(), effectiveSmsNoticeEnabled,
                command.signers(), command.signFields()));
        return new EsignProviderCreatedFlow(
                created.providerFlowId(),
                providerFileId,
                effectiveSmsNoticeEnabled
                        ? EsignProviderSmsNoticeStatus.ACCEPTED
                        : EsignProviderSmsNoticeStatus.NOT_REQUESTED,
                null
        );
    }

    private void waitUntilFileReady(String providerFileId, String contentType) {
        for (int attempt = 1; attempt <= FILE_STATUS_QUERY_MAX_ATTEMPTS; attempt++) {
            EsignbaoFileStatusResult status = httpClient.queryFileStatus(providerFileId);
            if (fileReadyForSigning(status, contentType)) {
                return;
            }
            if (status.failed()) {
                throw EsignException.providerRejected();
            }
            if (attempt < FILE_STATUS_QUERY_MAX_ATTEMPTS) {
                sleepBeforeFileStatusRetry();
            }
        }
        throw EsignException.providerUnavailable();
    }

    private void sleepBeforeFileStatusRetry() {
        try {
            sleeper.sleep(fileStatusQueryInterval);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw EsignException.providerUnavailable();
        }
    }

    @Override
    public EsignProviderPreparedSigner prepareSigner(String providerFlowId, EsignSigner signer) {
        EsignbaoSignUrlResult signUrl = httpClient.fetchSignUrl(providerFlowId, signer);
        return new EsignProviderPreparedSigner(
                signer.signerKey(),
                null,
                signer.providerAccountId(),
                signer.providerOrganizationId(),
                signUrl.signUrl(),
                signUrl.expiresAt()
        );
    }

    @Override
    public EsignProviderCallback verifyAndParseCallback(EsignProviderCallbackRequest request) {
        return callbackVerifier.apply(request);
    }

    @Override
    public EsignSignedFileDownload downloadSignedFile(long tenantId, String providerFlowId) {
        EsignbaoSignedFileResult result = httpClient.downloadSignedFile(providerFlowId);
        return new EsignSignedFileDownload(result.filename(), result.contentType(), result.content());
    }

    @Override
    public void cancelFlow(long tenantId, String providerFlowId) {
        httpClient.revokeFlow(providerFlowId);
    }

    @Override
    public ProviderDocumentReference upload(ProviderDocumentUpload request) {
        Objects.requireNonNull(request, "request must not be null");
        EsignbaoUploadFileResult result = httpClient.uploadLocalFile(
                request.filename(), request.contentType(), request.content(), request.convertToPdf());
        return new ProviderDocumentReference(result.providerFileId());
    }

    @Override
    public ProviderDocumentState queryStatus(
            Long tenantId,
            ProviderDocumentReference reference,
            boolean requirePdfReady
    ) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(reference, "reference must not be null");
        EsignbaoFileStatusResult result = httpClient.queryFileStatus(reference.providerFileId());
        if (result.failed()) {
            return new ProviderDocumentState(Status.FAILED, null, null);
        }
        URI downloadUri = hasText(result.fileDownloadUrl()) ? URI.create(result.fileDownloadUrl()) : null;
        boolean ready = requirePdfReady ? result.pdfReady() : result.uploadReady() || result.pdfReady();
        if (ready && downloadUri != null && result.fileTotalPageCount() != null) {
            return new ProviderDocumentState(Status.COMPLETE, downloadUri, result.fileTotalPageCount());
        }
        return new ProviderDocumentState(Status.PROCESSING, null, null);
    }

    @Override
    public DownloadedProviderDocument download(
            Long tenantId,
            ProviderDocumentReference reference,
            URI downloadUri
    ) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(reference, "reference must not be null");
        EsignbaoDownloadedFileResult result = httpClient.downloadFile(
                Objects.requireNonNull(downloadUri, "downloadUri must not be null"));
        return new DownloadedProviderDocument(result.contentType(), result.content());
    }

    @Override
    public List<ProviderKeywordPosition> resolveKeywordPositions(
            Long tenantId,
            ProviderDocumentReference reference,
            List<EsignKeywordQuery> keywords
    ) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(reference, "reference must not be null");
        return httpClient.resolveKeywordPositions(reference.providerFileId(), List.copyOf(keywords)).stream()
                .map(position -> new ProviderKeywordPosition(
                        position.fieldKey(), position.pageNo(), position.x(), position.y()))
                .toList();
    }

    private static String callbackSecret(EsignbaoProperties properties) {
        return hasText(properties.callbackSecret()) ? properties.callbackSecret() : properties.appSecret();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean fileReadyForSigning(EsignbaoFileStatusResult status, String contentType) {
        if (DOCX_CONTENT_TYPE.equalsIgnoreCase(contentType)) {
            return status.pdfReady();
        }
        return status.uploadReady();
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

}
