package io.saasforge.app.credential.esignbao;

import io.saasforge.common.crypto.Sha256Digests;

import io.saasforge.esign.adapter.provider.esignbao.DefaultEsignbaoHttpClient;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoOpenApiTransport;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoPresignedTransfer;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoRequestAuthorization.Observation;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoProviderPort;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.command.EsignKeywordQuery;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignProviderSmsNoticeStatus;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderExecution;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderPrepareFlowCommand;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignedFileDownload;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static io.saasforge.app.credential.esignbao.EsignbaoExecutionAuthority.Call;
import static io.saasforge.app.credential.esignbao.JdbcEsignbaoCredentials.Operation;
import static io.saasforge.app.credential.esignbao.JdbcEsignbaoCredentials.Owner;

final class ManagedEsignbaoProvider {
    private final ManagedEsignbaoCredentials credentials;
    private final EsignbaoExecutionAuthority authority;
    private final JdbcEsignbaoCredentials store;
    private final EsignbaoOpenApiTransport transport;
    private final EsignbaoPresignedTransfer presigned;
    private final TransactionTemplate outside;
    private final TransactionTemplate authorityTransaction;
    private final Clock clock;

    ManagedEsignbaoProvider(ManagedEsignbaoCredentials credentials, EsignbaoExecutionAuthority authority,
            JdbcEsignbaoCredentials store, EsignbaoOpenApiTransport transport, EsignbaoPresignedTransfer presigned,
            PlatformTransactionManager transactions, Clock clock) {
        this.credentials = credentials;
        this.authority = authority;
        this.store = store;
        this.transport = transport;
        this.presigned = presigned;
        this.outside = new TransactionTemplate(transactions);
        this.outside.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        this.authorityTransaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    EsignProviderPort.ExecutionBound signing() {
        return new EsignProviderPort.ExecutionBound() {
            @Override
            public EsignProvider provider() { return EsignProvider.ESIGNBAO; }

            @Override
            public EsignProviderPort bindSigning(EsignProviderExecution execution) {
                return new ScopedSigning(execution);
            }

            @Override
            public EsignProviderCreatedFlow createFlow(EsignProviderPrepareFlowCommand command) {
                throw EsignException.fileAccessDenied();
            }

            @Override
            public EsignProviderPreparedSigner prepareSigner(String providerFlowId, EsignSigner signer) {
                throw EsignException.fileAccessDenied();
            }

            @Override
            public EsignProviderCallback verifyAndParseCallback(EsignProviderCallbackRequest request) {
                return outside(() -> credentials.callback(request));
            }

            @Override
            public EsignSignedFileDownload downloadSignedFile(long tenantId, String providerFlowId) {
                throw EsignException.fileAccessDenied();
            }

            @Override
            public void cancelFlow(long tenantId, String providerFlowId) {
                throw EsignException.fileAccessDenied();
            }
        };
    }

    EsignDocumentProviderPort.ExecutionBound documents() {
        return new ScopedDocuments(null);
    }

    private EsignbaoProviderPort delegate(EsignProviderExecution execution, Long signerId) {
        var target = credentials.target(execution);
        return new EsignbaoProviderPort(client(execution, target, signerId, null), target.properties(), credentials::callback);
    }

    private DefaultEsignbaoHttpClient client(EsignProviderExecution execution, EsignbaoCredentialTarget target,
            Long signerId, String requestDigest) {
        return new DefaultEsignbaoHttpClient(target.properties(), clock,
                credentials.outbound(execution, target, signerId, requestDigest), transport, presigned);
    }

    private String upload(EsignProviderExecution execution, Owner owner, String filename, String contentType,
            byte[] content, boolean convert) {
        String digest = Sha256Digests.framed(filename, contentType, Sha256Digests.bytes(content), Boolean.toString(convert));
        var target = credentials.target(execution);
        var client = client(execution, target, null, digest);
        var transfer = store.effect(owner, Operation.UPLOAD_PUT, owner.id()).orElse(null);
        var allocation = store.effect(owner, Operation.UPLOAD_FILE, owner.id()).orElseGet(() -> {
            client.allocateFile(filename, contentType, content, convert);
            return store.effect(owner, Operation.UPLOAD_FILE, owner.id()).orElseThrow(EsignException::providerResultUnknown);
        });
        if (allocation.rejected()) throw EsignException.providerRejected();
        if (!allocation.confirmed() || !digest.equals(allocation.requestDigest())
                || transfer != null && !digest.equals(transfer.requestDigest())) throw EsignException.providerResultUnknown();
        String file = allocation.providerResourceId();
        if (transfer != null) return recoverUpload(execution, owner, client, transfer, file);

        var receipt = store.receipt(owner, allocation, Operation.UPLOAD_FILE, clock.instant());
        Instant deadline = earliest(receipt.expiresAt(), authority.requestedDeadline(execution));
        Duration timeout = Duration.between(clock.instant(), earliest(deadline, clock.instant().plus(target.properties().requestTimeout())));
        if (timeout.isNegative() || timeout.isZero()) throw EsignException.providerResultUnknown();
        var admitted = new AtomicReference<Long>();
        try {
            client.putAllocatedFile(receipt.uri(), contentType, content, timeout, () ->
                    admitted.set(credentials.admitTransfer(execution, target, digest, deadline, allocation)));
            store.observe(owner, Objects.requireNonNull(admitted.get()), Operation.UPLOAD_PUT, Observation.CONFIRMED, file, null, clock.instant());
            clearUploadReceipt(owner, allocation.id());
            return file;
        } catch (RuntimeException error) {
            if (admitted.get() != null) throw EsignException.providerResultUnknown();
            throw error;
        }
    }

    private String recoverUpload(EsignProviderExecution execution, Owner owner, DefaultEsignbaoHttpClient client,
            JdbcEsignbaoCredentials.Effect transfer, String file) {
        if (transfer.rejected()) throw EsignException.providerRejected();
        if (transfer.confirmed()) {
            authorityTransaction.executeWithoutResult(status ->
                    authority.authorize(execution, Call.UPLOAD_FILE, "/v3/files/file-upload-url", null, null,
                            authority.requestedDeadline(execution)));
            return file;
        }
        try {
            var status = client.queryFileStatus(file);
            if (file.equals(status.providerFileId()) && (status.uploadReady() || status.pdfReady())) {
                try {
                    store.observe(owner, transfer.id(), Operation.UPLOAD_PUT, Observation.CONFIRMED, file, null, clock.instant());
                } catch (EsignException concurrent) {
                    if (!store.effect(owner, Operation.UPLOAD_PUT, owner.id()).filter(JdbcEsignbaoCredentials.Effect::confirmed)
                            .filter(effect -> effect.id().equals(transfer.id()) && file.equals(effect.providerResourceId())).isPresent()) {
                        throw concurrent;
                    }
                }
                store.effect(owner, Operation.UPLOAD_FILE, owner.id()).ifPresent(allocation -> clearUploadReceipt(owner, allocation.id()));
                return file;
            }
        } catch (RuntimeException ignored) {
            // A failed verification read does not authorize replay of the original PUT.
        }
        throw EsignException.providerResultUnknown();
    }

    private void clearUploadReceipt(Owner owner, Long allocationId) {
        try {
            store.clearReceipt(owner, allocationId);
        } catch (DataAccessException unavailable) {
            // The confirmed PUT remains authoritative and the independent fixed-TTL retention will erase the receipt.
        }
    }

    private static Instant earliest(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private <T> T outside(Supplier<T> action) {
        return outside.execute(status -> action.get());
    }

    private final class ScopedSigning implements EsignProviderPort {
        private final EsignProviderExecution execution;
        private final Owner owner;

        private ScopedSigning(EsignProviderExecution execution) {
            this.execution = execution;
            owner = EsignbaoExecutionAuthority.owner(execution);
        }

        @Override
        public EsignProvider provider() { return EsignProvider.ESIGNBAO; }

        @Override
        public EsignProviderCreatedFlow createFlow(EsignProviderPrepareFlowCommand command) {
            if (!owner.tenantId().equals(command.tenantId())) throw EsignException.fileAccessDenied();
            return outside(() -> {
                var created = store.effect(owner, Operation.CREATE_FLOW, owner.id());
                var uploaded = store.confirmedResource(owner, Operation.UPLOAD_PUT);
                if (created.isPresent()) {
                    if (created.orElseThrow().rejected()) throw EsignException.providerRejected();
                    String file = uploaded.orElseThrow(EsignException::providerResultUnknown);
                    authorityTransaction.executeWithoutResult(status ->
                            authority.authorize(execution, Call.CREATE_FLOW, "/v3/sign-flow/create-by-file", null, file,
                                    authority.requestedDeadline(execution)));
                    if (!"CONFIRMED".equals(created.orElseThrow().status()) || created.orElseThrow().providerResourceId() == null) {
                        throw EsignException.providerResultUnknown();
                    }
                    var sms = credentials.target(execution).configuration().smsNotice()
                            ? EsignProviderSmsNoticeStatus.ACCEPTED : EsignProviderSmsNoticeStatus.NOT_REQUESTED;
                    return new EsignProviderCreatedFlow(created.orElseThrow().providerResourceId(), file, sms, null);
                }
                String file = uploaded.orElseGet(() -> upload(execution, owner, command.filename(),
                        command.contentType(), command.content(), false));
                return delegate(execution, null).createFlowWithUploadedFile(command, file);
            });
        }

        @Override
        public EsignProviderPreparedSigner prepareSigner(String providerFlowId, EsignSigner signer) {
            if (!owner.tenantId().equals(signer.tenantId()) || !owner.sourceAppId().equals(signer.sourceAppId())
                    || !owner.id().equals(signer.flowId())) throw EsignException.fileAccessDenied();
            return outside(() -> {
                var existing = store.effect(owner, Operation.SIGN_URL, signer.id());
                if (existing.isEmpty()) {
                    delegate(execution, signer.id()).prepareSigner(providerFlowId, signer);
                } else {
                    String path = "/v3/sign-flow/" + URLEncoder.encode(providerFlowId, StandardCharsets.UTF_8) + "/sign-url";
                    authorityTransaction.executeWithoutResult(status ->
                            authority.authorize(execution, Call.SIGN_URL, path, signer.id(), null, authority.requestedDeadline(execution)));
                }
                var effect = store.effect(owner, Operation.SIGN_URL, signer.id()).orElseThrow(EsignException::providerResultUnknown);
                if (effect.rejected()) throw EsignException.providerRejected();
                var receipt = store.receipt(owner, effect, Operation.SIGN_URL, clock.instant());
                return new EsignProviderPreparedSigner(signer.signerKey(), null, signer.providerAccountId(),
                        signer.providerOrganizationId(), receipt.uri(), receipt.expiresAt());
            });
        }

        @Override
        public EsignProviderCallback verifyAndParseCallback(EsignProviderCallbackRequest request) {
            throw EsignException.callbackInvalid();
        }

        @Override
        public EsignSignedFileDownload downloadSignedFile(long tenantId, String providerFlowId) {
            if (!owner.tenantId().equals(tenantId)) throw EsignException.fileAccessDenied();
            return outside(() -> delegate(execution, null).downloadSignedFile(tenantId, providerFlowId));
        }

        @Override
        public PendingCreation inspectPendingCreation(Long prepareJobId) {
            return authority.inspectPendingCreation(execution, prepareJobId);
        }

        @Override
        public void cancelFlow(long tenantId, String providerFlowId) {
            if (!owner.tenantId().equals(tenantId)) throw EsignException.fileAccessDenied();
            outside(() -> {
                var previous = store.effect(owner, Operation.CANCEL_FLOW, owner.id());
                if (previous.isPresent()) {
                    String path = "/v3/sign-flow/" + URLEncoder.encode(providerFlowId, StandardCharsets.UTF_8) + "/revoke";
                    authorityTransaction.executeWithoutResult(status ->
                            authority.authorize(execution, Call.CANCEL_FLOW, path, null, null, authority.requestedDeadline(execution)));
                    if (previous.orElseThrow().rejected()) throw EsignException.providerRejected();
                    if (!previous.orElseThrow().confirmed()) throw EsignException.providerResultUnknown();
                } else {
                    delegate(execution, null).cancelFlow(tenantId, providerFlowId);
                }
                return null;
            });
        }
    }

    private final class ScopedDocuments implements EsignDocumentProviderPort.ExecutionBound {
        private final EsignProviderExecution.DocumentJob execution;
        private ProviderDocumentReference authorizedReference;
        private URI authorizedDownload;

        private ScopedDocuments(EsignProviderExecution.DocumentJob execution) { this.execution = execution; }

        @Override
        public boolean supportsUploadRecovery() { return true; }

        @Override
        public EsignDocumentProviderPort bindDocument(EsignProviderExecution.DocumentJob proof) {
            if (execution != null) throw EsignException.fileAccessDenied();
            return new ScopedDocuments(proof);
        }

        @Override
        public ProviderDocumentReference upload(ProviderDocumentUpload request) {
            requireTenant(request.tenantId());
            return outside(() -> new ProviderDocumentReference(ManagedEsignbaoProvider.this.upload(execution,
                    EsignbaoExecutionAuthority.owner(execution), request.filename(), request.contentType(), request.content(), request.convertToPdf())));
        }

        @Override
        public ProviderDocumentState queryStatus(Long tenantId, ProviderDocumentReference reference, boolean requirePdfReady) {
            requireTenant(tenantId);
            ProviderDocumentState result = outside(() -> delegate(execution, null).queryStatus(tenantId, reference, requirePdfReady));
            authorizedReference = reference;
            authorizedDownload = result.status() == Status.COMPLETE ? result.downloadUri() : null;
            return result;
        }

        @Override
        public DownloadedProviderDocument download(Long tenantId, ProviderDocumentReference reference, URI downloadUri) {
            requireTenant(tenantId);
            if (!reference.equals(authorizedReference) || downloadUri == null || !downloadUri.equals(authorizedDownload)) {
                throw EsignException.fileAccessDenied();
            }
            return outside(() -> {
                String path = "/v3/files/" + URLEncoder.encode(reference.providerFileId(), StandardCharsets.UTF_8);
                authorityTransaction.executeWithoutResult(status ->
                        authority.authorize(execution, Call.FILE_STATUS, path, null, null, authority.requestedDeadline(execution)));
                return delegate(execution, null).download(tenantId, reference, downloadUri);
            });
        }

        @Override
        public List<ProviderKeywordPosition> resolveKeywordPositions(
                Long tenantId, ProviderDocumentReference reference, List<EsignKeywordQuery> keywords) {
            requireTenant(tenantId);
            return outside(() -> delegate(execution, null).resolveKeywordPositions(tenantId, reference, keywords));
        }

        private void requireTenant(Long tenantId) {
            if (execution == null || !execution.claim().tenantId().equals(tenantId)) throw EsignException.fileAccessDenied();
        }
    }
}
