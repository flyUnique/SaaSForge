package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.asynctask.core.AsyncJobInvocationLease;
import io.saasforge.file.application.DescribeInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseStageEnvelopeCodec;
import io.saasforge.fileparsing.core.stage.FileParseRemoteDispatchStorageProof.Attempt;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.port.ManagedFunctionOwnedAsyncAuthority;
import io.saasforge.fileparsing.core.stage.StageInvocation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.security.AppContextResolver;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Owns the one committed remote handoff. A committed claim is ambiguous until evidence refines it. */
public final class FileParseRemoteDispatchPublication implements ManagedFunctionOwnedAsyncAuthority {
    private final FileParseRemoteDispatchOwner owner;
    private final FileParseStageReceiptRepository receipts;
    private final FileParseArtifactRepository artifacts;
    private final FileApplicationService files;
    private final InternalArtifactApplicationService uploads;
    private final AppContextResolver apps;
    private final FileParseStageTransactions transactions;
    private final Clock clock;
    private final FileParseStageEnvelopeCodec codec;

    public FileParseRemoteDispatchPublication(FileParseRemoteDispatchOwner owner, FileParseStageReceiptRepository receipts,
            FileParseArtifactRepository artifacts, FileApplicationService files, InternalArtifactApplicationService uploads,
            AppContextResolver apps, FileParseStageTransactions transactions, Clock clock, FileParseStageEnvelopeCodec codec) {
        this.owner = owner;
        this.receipts = receipts;
        this.artifacts = artifacts;
        this.files = files;
        this.uploads = uploads;
        this.apps = apps;
        this.transactions = transactions;
        this.clock = clock;
        this.codec = codec;
    }

    record PublicationProof(Attempt attempt, StageInvocation invocation, Map<String, Long> signedBindings) implements Proof {
        PublicationProof { signedBindings = Map.copyOf(signedBindings); }
    }

    @Override
    public boolean supports(Proof proof) {
        return proof instanceof PublicationProof;
    }

    @Override
    public AsyncJobInvocationLease claim(ManagedFunctionInvokeCommand command, Proof proof) {
        if (!(proof instanceof PublicationProof handoff)) throw changed();
        var attempt = handoff.attempt();
        var invocation = handoff.invocation();
        var signedBindings = handoff.signedBindings();
        if (!FileParseStageDispatcher.functionCode(invocation.stageCode()).equals(command.functionCode())
                || !attempt.tenantId().toString().equals(command.tenantId()) || !attempt.sourceAppId().toString().equals(command.appId())
                || !attempt.parentJobId().toString().equals(command.jobId()) || !invocation.invocationCode().equals(command.invocationCode())
                || !codec.encodeInvocation(invocation).equals(command.input())) throw changed();
        return transactions.execute(() -> {
            var current = owner.requireCurrent(attempt, true);
            var receipt = current.receipt();
            var context = apps.requireAppContext(attempt.sourceAppId());
            var tenantId = attempt.tenantId();
            var appId = attempt.sourceAppId();
            var requestId = attempt.requestId();
            if (!receipt.invocationCode().equals(invocation.invocationCode())
                    || invocation.inputArtifacts().size() != receipt.inputArtifactRefs().size()
                    || invocation.outputUploads().size() != receipt.outputArtifactRefs().size()
                    || signedBindings.size() != invocation.inputArtifacts().size() + invocation.outputUploads().size()) throw changed();
            for (var input : invocation.inputArtifacts()) {
                var file = files.lockInternalFile(new DescribeInternalFileCommand(tenantId,
                        InternalFileReference.fileCode(input.fileCode()), binding(requestId, input.artifactRole()), context),
                        signedBinding(signedBindings, input.fileCode()));
                if (!file.contentType().equals(input.contentType()) || file.sizeBytes() != input.sizeBytes()
                        || !Objects.equals(file.checksumSha256(), input.checksumSha256())
                        || !artifacts.existsWithFileAndRole(tenantId, appId, requestId, input.fileCode(),
                                FileParseArtifactRole.valueOf(input.artifactRole()))
                        || receipt.inputArtifactRefs().values().stream().noneMatch(value -> value instanceof Map<?, ?> ref
                                && input.fileCode().equals(ref.get("fileCode")) && input.artifactRole().equals(ref.get("artifactRole"))))
                    throw changed();
            }
            for (var output : invocation.outputUploads()) {
                if (!(receipt.outputArtifactRefs().get(output.fileCode()) instanceof Map<?, ?> slot)
                        || !output.fileCode().equals(slot.get("fileCode")) || !output.artifactRole().equals(slot.get("artifactRole"))
                        || !output.slotCode().equals(slot.get("slotCode")) || !output.allowedContentTypes().equals(slot.get("allowedContentTypes"))
                        || !output.allowedContentTypes().getFirst().equals(output.uploadHeaders().get("Content-Type")))
                    throw changed();
                uploads.lockPendingUploadForPublication(tenantId, appId, output.fileCode(), binding(requestId, output.artifactRole()),
                        signedBinding(signedBindings, output.fileCode()),
                        FileParseRemoteStagePreparationService.executionRef(receipt.asyncJobId(), receipt.jobAttempt()),
                        output.maximumBytes(), Instant.parse((String) slot.get("expiresAt")));
            }
            Instant now = clock.instant();
            Instant expiry = earlier(current.grantUntil(), invocation.deadlineAt());
            if (!expiry.isAfter(now) || !current.child().timeoutAt().isAfter(now)
                    || invocation.inputArtifacts().stream().anyMatch(input -> !input.expiresAt().isAfter(now))
                    || invocation.outputUploads().stream().anyMatch(output -> !output.expiresAt().isAfter(now))) throw changed();
            if (!receipts.claimRemoteDispatchPublication(tenantId, appId, receipt.receiptId(), receipt.versionNo(), now,
                    attempt.reference(), attempt.jobId(), attempt.attemptNo()))
                throw changed();
            return new AsyncJobInvocationLease(tenantId, appId, receipt.asyncJobId(), receipt.jobAttempt(), receipt.invocationCode(), now, expiry);
        });
    }

    void record(Attempt attempt, boolean acceptanceUnknown, String providerRequestId) {
        receipts.recordRemoteDispatchOutcome(attempt.tenantId(), attempt.sourceAppId(), attempt.receiptId(),
                attempt.receiptVersion() + 1, acceptanceUnknown, providerRequestId);
    }

    private static Long signedBinding(Map<String, Long> signedBindings, String fileCode) {
        var bindingId = signedBindings.get(fileCode);
        if (bindingId == null || bindingId < 1) throw changed();
        return bindingId;
    }

    private static ExpectedFileBinding binding(Long requestId, String role) {
        return new ExpectedFileBinding("FILE_PARSE_REQUEST", requestId.toString(), role);
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private static IllegalStateException changed() {
        return new IllegalStateException("FILE_PARSE_REMOTE_PUBLICATION_NOT_CURRENT");
    }
}
