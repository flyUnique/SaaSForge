package io.saasforge.esign.adapter.provider.esignbao;

import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.command.EsignKeywordQuery;
import io.saasforge.esign.domain.EsignCallbackEventType;
import io.saasforge.esign.domain.EsignProviderSmsNoticeStatus;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderPrepareFlowCommand;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EsignbaoProviderPortTest {

    @Test
    void createsFlowBeforeFetchingSignerUrls() {
        FakeEsignbaoHttpClient http = new FakeEsignbaoHttpClient()
                .withUploadResult("provider-file-1")
                .withFileStatuses(2)
                .withCreateFlowResult("provider-flow-1")
                .withSignUrl("customer_1001", "https://esign.example/customer", Instant.parse("2026-07-27T10:30:00Z"))
                .withSignUrl("company_2001", "https://esign.example/company", Instant.parse("2026-07-27T10:30:00Z"));
        EsignbaoProviderPort port = new EsignbaoProviderPort(http, properties());

        EsignProviderCreatedFlow created = port.createFlow(new EsignProviderPrepareFlowCommand(
                10L,
                "ES1",
                "F1",
                "source.pdf",
                "application/pdf",
                new byte[] {1, 2, 3},
                EsignSignMode.PARALLEL,
                true,
                List.of(personSigner("customer_1001", 1), organizationSigner("company_2001", 1)),
                List.of(coordinateField(21L, 11L, "customer_signature"), coordinateField(22L, 12L, "company_seal"))
        ));

        assertThat(created.providerFlowId()).isEqualTo("provider-flow-1");
        assertThat(created.providerFileId()).isEqualTo("provider-file-1");
        assertThat(created.providerSmsNoticeStatus()).isEqualTo(EsignProviderSmsNoticeStatus.ACCEPTED);
        assertThat(http.uploadedFilename).isEqualTo("source.pdf");
        assertThat(http.uploadedContentType).isEqualTo("application/pdf");
        assertThat(http.uploadedContent).containsExactly(1, 2, 3);
        assertThat(http.convertToPdf).isFalse();
        assertThat(http.queriedFileIds).containsExactly("provider-file-1");
        assertThat(http.createRequest.providerFileId()).isEqualTo("provider-file-1");
        assertThat(http.fetchFlowIds).isEmpty();
        assertThat(http.fetchSignerKeys).isEmpty();

        EsignProviderPreparedSigner customer = port.prepareSigner(
                created.providerFlowId(), personSigner("customer_1001", 1));
        EsignProviderPreparedSigner company = port.prepareSigner(
                created.providerFlowId(), organizationSigner("company_2001", 1));

        assertThat(List.of(customer, company))
                .extracting(EsignProviderPreparedSigner::signerKey)
                .containsExactly("customer_1001", "company_2001");
        assertThat(List.of(customer, company))
                .extracting(EsignProviderPreparedSigner::providerSignerId)
                .containsOnlyNulls();
        assertThat(http.fetchFlowIds).containsExactly("provider-flow-1", "provider-flow-1");
        assertThat(http.fetchSignerKeys).containsExactly("customer_1001", "company_2001");
    }

    @Test
    void globalSmsNoticeSwitchEnablesProviderNoticeWithoutPerFlowBusinessToggle() {
        FakeEsignbaoHttpClient http = new FakeEsignbaoHttpClient()
                .withUploadResult("provider-file-1")
                .withFileStatuses(2)
                .withCreateFlowResult("provider-flow-1");
        EsignbaoProviderPort port = new EsignbaoProviderPort(http, properties(true));

        EsignProviderCreatedFlow created = port.createFlow(new EsignProviderPrepareFlowCommand(
                10L,
                "ES1",
                "F1",
                "source.pdf",
                "application/pdf",
                new byte[] {1, 2, 3},
                EsignSignMode.PARALLEL,
                false,
                List.of(personSigner("customer_1001", 1)),
                List.of(coordinateField(21L, 11L, "customer_signature"))
        ));

        assertThat(http.createRequest.smsNoticeEnabled()).isTrue();
        assertThat(created.providerSmsNoticeStatus()).isEqualTo(EsignProviderSmsNoticeStatus.ACCEPTED);
    }

    @Test
    void globalSmsNoticeSwitchDisablesProviderNoticeEvenWhenFlowPayloadRequestsIt() {
        FakeEsignbaoHttpClient http = new FakeEsignbaoHttpClient()
                .withUploadResult("provider-file-1")
                .withFileStatuses(2)
                .withCreateFlowResult("provider-flow-1");
        EsignbaoProviderPort port = new EsignbaoProviderPort(http, properties(false));

        EsignProviderCreatedFlow created = port.createFlow(new EsignProviderPrepareFlowCommand(
                10L,
                "ES1",
                "F1",
                "source.pdf",
                "application/pdf",
                new byte[] {1, 2, 3},
                EsignSignMode.PARALLEL,
                true,
                List.of(personSigner("customer_1001", 1)),
                List.of(coordinateField(21L, 11L, "customer_signature"))
        ));

        assertThat(http.createRequest.smsNoticeEnabled()).isFalse();
        assertThat(created.providerSmsNoticeStatus()).isEqualTo(EsignProviderSmsNoticeStatus.NOT_REQUESTED);
    }

    @Test
    void createFlowWaitsUntilDocxIsConvertedToPdf() {
        FakeEsignbaoHttpClient http = new FakeEsignbaoHttpClient()
                .withUploadResult("provider-file-1")
                .withFileStatuses(4, 8, 5)
                .withCreateFlowResult("provider-flow-1");
        java.util.List<Duration> delays = new java.util.ArrayList<>();
        EsignbaoProviderPort port = new EsignbaoProviderPort(
                http,
                properties(),
                Clock.systemUTC(),
                Duration.ofMillis(10),
                delays::add
        );

        EsignProviderCreatedFlow created = port.createFlow(new EsignProviderPrepareFlowCommand(
                10L,
                "ES1",
                "F1",
                "source.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                new byte[] {1, 2, 3},
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 1)),
                List.of(coordinateField(21L, 11L, "customer_signature"))
        ));

        assertThat(created.providerFlowId()).isEqualTo("provider-flow-1");
        assertThat(created.providerFileId()).isEqualTo("provider-file-1");
        assertThat(http.uploadCount).isEqualTo(1);
        assertThat(http.uploadedContentType)
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(http.uploadedContent).containsExactly(1, 2, 3);
        assertThat(http.convertToPdf).isTrue();
        assertThat(http.queriedFileIds)
                .containsExactly("provider-file-1", "provider-file-1", "provider-file-1");
        assertThat(http.createRequests)
                .extracting(EsignbaoCreateFlowRequest::providerFileId)
                .containsExactly("provider-file-1");
        assertThat(delays).containsExactly(Duration.ofMillis(10), Duration.ofMillis(10));
    }

    @Test
    void createFlowRejectsFailedFileConversion() {
        FakeEsignbaoHttpClient http = new FakeEsignbaoHttpClient()
                .withUploadResult("provider-file-1")
                .withFileStatuses(9)
                .withCreateFlowResult("provider-flow-1");
        EsignbaoProviderPort port = new EsignbaoProviderPort(http, properties());

        assertThatThrownBy(() -> port.createFlow(new EsignProviderPrepareFlowCommand(
                10L,
                "ES1",
                "F1",
                "source.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                new byte[] {1, 2, 3},
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 1)),
                List.of(coordinateField(21L, 11L, "customer_signature"))
        )))
                .isInstanceOf(EsignException.class)
                .hasMessageNotContaining("provider-file-1")
                .hasMessageNotContaining("https://esign.example/file")
                .extracting(exception -> ((EsignException) exception).errorCode())
                .isEqualTo("ESIGN_PROVIDER_REJECTED");
        assertThat(http.createRequests).isEmpty();
    }

    @Test
    void createFlowReportsProviderUnavailableWhenFileConversionDoesNotFinish() {
        FakeEsignbaoHttpClient http = new FakeEsignbaoHttpClient()
                .withUploadResult("provider-file-1")
                .withRepeatedFileStatus(8)
                .withCreateFlowResult("provider-flow-1");
        java.util.List<Duration> delays = new java.util.ArrayList<>();
        EsignbaoProviderPort port = new EsignbaoProviderPort(
                http,
                properties(),
                Clock.systemUTC(),
                Duration.ZERO,
                delays::add
        );

        assertThatThrownBy(() -> port.createFlow(new EsignProviderPrepareFlowCommand(
                10L,
                "ES1",
                "F1",
                "source.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                new byte[] {1, 2, 3},
                EsignSignMode.PARALLEL,
                List.of(personSigner("customer_1001", 1)),
                List.of(coordinateField(21L, 11L, "customer_signature"))
        )))
                .isInstanceOf(EsignException.class)
                .extracting(exception -> ((EsignException) exception).errorCode())
                .isEqualTo("ESIGN_PROVIDER_UNAVAILABLE");
        assertThat(http.queriedFileIds).hasSize(20);
        assertThat(delays).hasSize(19);
        assertThat(http.createRequests).isEmpty();
    }

    @Test
    void prepareSignerPropagatesSignerUrlFailure() {
        FakeEsignbaoHttpClient http = new FakeEsignbaoHttpClient()
                .withUploadResult("provider-file-1")
                .withCreateFlowResult("provider-flow-1")
                .withSignUrl("customer_1001", "https://esign.example/customer", Instant.parse("2026-07-27T10:30:00Z"))
                .withSignUrlFailure("company_2001");
        EsignbaoProviderPort port = new EsignbaoProviderPort(http, properties());

        assertThatThrownBy(() -> port.prepareSigner(
                "provider-flow-1", organizationSigner("company_2001", 1)))
                .isInstanceOf(EsignException.class)
                .extracting(exception -> ((EsignException) exception).errorCode())
                .isEqualTo("ESIGN_PROVIDER_UNAVAILABLE");
        assertThat(http.fetchSignerKeys).containsExactly("company_2001");
    }

    @Test
    void cancelsProviderFlowThroughHttpClient() {
        FakeEsignbaoHttpClient http = new FakeEsignbaoHttpClient();
        EsignbaoProviderPort port = new EsignbaoProviderPort(http, properties());

        port.cancelFlow(20L, "provider-flow-1");

        assertThat(http.revokedFlowIds).containsExactly("provider-flow-1");
    }

    @Test
    void verifiesCallbacksWithConfiguredCallbackSecret() {
        Clock clock = Clock.fixed(Instant.ofEpochMilli(1764516000000L), ZoneOffset.UTC);
        EsignbaoProviderPort port = new EsignbaoProviderPort(new FakeEsignbaoHttpClient(), properties(), clock);
        byte[] body = ("{\"notifyId\":\"evt-1\",\"action\":\"SIGN_FLOW_COMPLETE\","
                + "\"signFlowId\":\"provider-flow-1\",\"signFlowStatus\":2}")
                .getBytes(StandardCharsets.UTF_8);
        String signature = new EsignbaoCallbackVerifier("test-callback-secret", "test-app", clock)
                .sign("1764516000000", "", body);

        EsignProviderCallback callback = port.verifyAndParseCallback(new EsignProviderCallbackRequest(
                Map.of(
                        "X-Tsign-Open-TIMESTAMP", "1764516000000",
                        "X-Tsign-Open-SIGNATURE-ALGORITHM", "hmac-sha256",
                        "X-Tsign-Open-App-Id", "test-app",
                        "X-Tsign-Open-SIGNATURE", signature
                ),
                body
        ));

        assertThat(callback.providerEventId()).isEqualTo("evt-1");
        assertThat(callback.eventType()).isEqualTo(EsignCallbackEventType.FLOW_COMPLETED);
    }

    @Test
    void mapsDocumentConversionOperationsWithoutExposingHttpRecords() {
        FakeEsignbaoHttpClient http = new FakeEsignbaoHttpClient()
                .withUploadResult("provider-file-1")
                .withFileStatuses(5);
        http.downloadedFile = new EsignbaoDownloadedFileResult("application/pdf", new byte[] {7, 8});
        http.keywordPositions = List.of(
                new EsignbaoKeywordPositionResult("signature", 2, new BigDecimal("10.5"), new BigDecimal("20.25"))
        );
        EsignbaoProviderPort port = new EsignbaoProviderPort(http, properties());
        EsignDocumentProviderPort.ProviderDocumentReference reference = port.upload(
                new EsignDocumentProviderPort.ProviderDocumentUpload(
                        10L, "source.pdf", "application/pdf", new byte[] {1}, false
                )
        );

        EsignDocumentProviderPort.ProviderDocumentState state = port.queryStatus(10L, reference, false);
        EsignDocumentProviderPort.DownloadedProviderDocument download = port.download(
                10L, reference, state.downloadUri());
        List<EsignDocumentProviderPort.ProviderKeywordPosition> positions = port.resolveKeywordPositions(
                10L, reference, List.of(new EsignKeywordQuery("signature", "Sign Here"))
        );

        assertThat(http.convertToPdf).isFalse();
        assertThat(state.status()).isEqualTo(EsignDocumentProviderPort.Status.COMPLETE);
        assertThat(download.content()).containsExactly(7, 8);
        assertThat(positions).containsExactly(new EsignDocumentProviderPort.ProviderKeywordPosition(
                "signature", 2, new BigDecimal("10.5"), new BigDecimal("20.25")
        ));
    }

    @Test
    void conversionReadinessDistinguishesRequiredPdfConversionFromNativePdf() {
        FakeEsignbaoHttpClient http = new FakeEsignbaoHttpClient().withFileStatuses(2, 2);
        EsignbaoProviderPort port = new EsignbaoProviderPort(http, properties());
        EsignDocumentProviderPort.ProviderDocumentReference reference =
                new EsignDocumentProviderPort.ProviderDocumentReference("provider-file-1");

        EsignDocumentProviderPort.ProviderDocumentState converting = port.queryStatus(10L, reference, true);
        EsignDocumentProviderPort.ProviderDocumentState nativePdf = port.queryStatus(10L, reference, false);

        assertThat(converting.status()).isEqualTo(EsignDocumentProviderPort.Status.PROCESSING);
        assertThat(nativePdf.status()).isEqualTo(EsignDocumentProviderPort.Status.COMPLETE);
    }

    private EsignbaoProperties properties() {
        return properties(true);
    }

    private EsignbaoProperties properties(boolean smsNoticeEnabled) {
        return new EsignbaoProperties(
                URI.create("https://esignbao.test"), "test-app", "test-secret", "test-callback-secret",
                Duration.ofSeconds(10), Duration.ofMinutes(30), null, java.util.Set.of(), java.util.Set.of(),
                0, null, smsNoticeEnabled);
    }

    private static final class FakeEsignbaoHttpClient implements EsignbaoHttpClient {
        private EsignbaoUploadFileResult uploadResult;
        private EsignbaoCreateFlowResult createFlowResult;
        private final java.util.Map<String, EsignbaoSignUrlResult> signUrlResults = new java.util.LinkedHashMap<>();
        private String uploadedFilename;
        private String uploadedContentType;
        private byte[] uploadedContent;
        private EsignbaoCreateFlowRequest createRequest;
        private final List<EsignbaoCreateFlowRequest> createRequests = new java.util.ArrayList<>();
        private final List<String> queriedFileIds = new java.util.ArrayList<>();
        private final List<String> fetchFlowIds = new java.util.ArrayList<>();
        private final List<String> fetchSignerKeys = new java.util.ArrayList<>();
        private final List<String> revokedFlowIds = new java.util.ArrayList<>();
        private String signUrlFailureSignerKey;
        private int uploadCount;
        private final java.util.Queue<Integer> fileStatuses = new java.util.ArrayDeque<>();
        private Integer repeatedFileStatus;
        private boolean convertToPdf;
        private EsignbaoDownloadedFileResult downloadedFile;
        private List<EsignbaoKeywordPositionResult> keywordPositions = List.of();

        FakeEsignbaoHttpClient withUploadResult(String providerFileId) {
            uploadResult = new EsignbaoUploadFileResult(providerFileId);
            return this;
        }

        FakeEsignbaoHttpClient withCreateFlowResult(String providerFlowId) {
            createFlowResult = new EsignbaoCreateFlowResult(providerFlowId);
            return this;
        }

        FakeEsignbaoHttpClient withFileStatuses(int... fileStatuses) {
            for (int fileStatus : fileStatuses) {
                this.fileStatuses.add(fileStatus);
            }
            return this;
        }

        FakeEsignbaoHttpClient withRepeatedFileStatus(int repeatedFileStatus) {
            this.repeatedFileStatus = repeatedFileStatus;
            return this;
        }

        FakeEsignbaoHttpClient withSignUrl(String signerKey, String url, Instant expiresAt) {
            signUrlResults.put(signerKey, new EsignbaoSignUrlResult(URI.create(url), expiresAt));
            return this;
        }

        FakeEsignbaoHttpClient withSignUrlFailure(String signerKey) {
            signUrlFailureSignerKey = signerKey;
            return this;
        }

        @Override
        public EsignbaoUploadFileResult uploadLocalFile(String filename, String contentType, byte[] content) {
            return uploadLocalFile(filename, contentType, content, contentType.contains("wordprocessingml"));
        }

        @Override
        public EsignbaoUploadFileResult uploadLocalFile(
                String filename, String contentType, byte[] content, boolean convertToPdf
        ) {
            uploadCount++;
            uploadedFilename = filename;
            uploadedContentType = contentType;
            uploadedContent = content.clone();
            this.convertToPdf = convertToPdf;
            return uploadResult;
        }

        @Override
        public EsignbaoFileStatusResult queryFileStatus(String providerFileId) {
            queriedFileIds.add(providerFileId);
            int fileStatus = fileStatuses.isEmpty()
                    ? java.util.Objects.requireNonNullElse(repeatedFileStatus, 2)
                    : fileStatuses.remove();
            return new EsignbaoFileStatusResult(providerFileId, fileStatus, "https://esign.example/file", 3);
        }

        @Override
        public EsignbaoCreateFlowResult createFlow(EsignbaoCreateFlowRequest request) {
            createRequest = request;
            createRequests.add(request);
            return createFlowResult;
        }

        @Override
        public EsignbaoSignUrlResult fetchSignUrl(String providerFlowId, EsignSigner signer) {
            fetchFlowIds.add(providerFlowId);
            fetchSignerKeys.add(signer.signerKey());
            if (signer.signerKey().equals(signUrlFailureSignerKey)) {
                throw EsignException.providerUnavailable();
            }
            return signUrlResults.get(signer.signerKey());
        }

        @Override
        public void revokeFlow(String providerFlowId) {
            revokedFlowIds.add(providerFlowId);
        }

        @Override
        public EsignbaoSignedFileResult downloadSignedFile(String providerFlowId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public EsignbaoDownloadedFileResult downloadFile(URI downloadUri) {
            return downloadedFile;
        }

        @Override
        public List<EsignbaoKeywordPositionResult> resolveKeywordPositions(
                String providerFileId, List<EsignKeywordQuery> keywords
        ) {
            return keywordPositions;
        }
    }

    private static EsignSigner personSigner(String signerKey, int signOrder) {
        return EsignSigner.create(
                11L, 10L, 1L, 20L, signerKey, EsignSignerType.PERSON, "CUSTOMER", "Alice", "13800000000",
                null, null, null, null, null, null, "customer", "1001", signOrder, true, null, null, null,
                Instant.parse("2026-07-27T10:00:00Z")
        );
    }

    private static EsignSigner organizationSigner(String signerKey, int signOrder) {
        return EsignSigner.create(
                12L, 10L, 1L, 20L, signerKey, EsignSignerType.ORGANIZATION, "COMPANY", null, null,
                null, "Example Limited", "91310000", null, "Operator", "13800000001", "company", "2001",
                signOrder, true, null, null, null, Instant.parse("2026-07-27T10:00:00Z")
        );
    }

    private static EsignSignField coordinateField(Long id, Long signerId, String fieldKey) {
        return EsignSignField.create(
                id, 10L, 1L, 20L, signerId, fieldKey, EsignSignAction.PERSON_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE, 1, "100", "200", "120", "50", null, null, null,
                Instant.parse("2026-07-27T10:00:00Z")
        );
    }
}
