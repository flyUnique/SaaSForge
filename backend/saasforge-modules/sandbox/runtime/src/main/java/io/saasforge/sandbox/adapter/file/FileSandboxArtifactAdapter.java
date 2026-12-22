package io.saasforge.sandbox.adapter.file;

import io.saasforge.file.application.CreateInternalArtifactCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.file.application.ReadOwnedInternalFileCommand;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxArtifactInputRequest;
import io.saasforge.sandbox.port.SandboxArtifactOutputRequest;
import io.saasforge.sandbox.port.SandboxArtifactPort;
import io.saasforge.sandbox.port.SandboxArtifactReference;
import io.saasforge.sandbox.port.SandboxArtifactSource;
import io.saasforge.sandbox.port.SandboxArtifactStagingRequest;
import io.saasforge.sandbox.port.SandboxInlineInputWitness;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository.SandboxWorkspaceArtifactRecord;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import io.saasforge.security.AppContextResolver;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public final class FileSandboxArtifactAdapter implements SandboxArtifactPort {

    private final InternalArtifactApplicationService internalArtifacts;
    private final FileApplicationService files;
    private final SandboxWorkspaceArtifactRepository artifacts;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final AppContextResolver appContextResolver;

    public FileSandboxArtifactAdapter(
            InternalArtifactApplicationService internalArtifacts,
            FileApplicationService files,
            SandboxWorkspaceArtifactRepository artifacts,
            Supplier<Long> idSupplier,
            Clock clock,
            AppContextResolver appContextResolver
    ) {
        this.internalArtifacts = Objects.requireNonNull(internalArtifacts, "internalArtifacts must not be null");
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.artifacts = Objects.requireNonNull(artifacts, "artifacts must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public SandboxArtifactReference stageInput(SandboxRuntimeScope scope, SandboxArtifactStagingRequest request) {
        SandboxArtifactStagingRequest requiredRequest = Objects.requireNonNull(request, "request must not be null");
        if (!SandboxFileInlineInputProof.ROLE.equals(requiredRequest.role())) {
            throw new FileValidationException("sandbox staged input role must be INPUT");
        }
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        if (supportsManagedInputStaging()) return stageManagedInput(requiredScope, requiredRequest);
        return archive(
                requiredScope,
                requiredRequest.sandboxId(),
                null,
                requiredRequest.role(),
                requiredRequest.workspacePath(),
                requiredRequest.filename(),
                requiredRequest.contentType(),
                requiredRequest.sizeBytes(),
                requiredRequest.digest(),
                requiredRequest.source(),
                requiredRequest.idempotencyKey(),
                null,
                null
        );
    }

    @Override
    public boolean supportsManagedInputStaging() {
        return files.usesScopedStorageDispatch();
    }

    private SandboxArtifactReference stageManagedInput(SandboxRuntimeScope scope, SandboxArtifactStagingRequest request) {
        var witness = request.witness();
        var input = requireInlineInput(witness, request.workspacePath());
        if (!input.filename().equals(request.filename()) || !input.contentType().equals(request.contentType())
                || input.size() != request.sizeBytes() || !input.digest().equals(request.digest())
                || !request.idempotencyKey().equals(SandboxFileInlineInputProof.key(witness, input))
                || request.source().sizeBytes() != input.size() || !input.digest().equals(request.source().digest())) {
            throw new FileValidationException("Sandbox inline input does not match the original request");
        }
        var proof = new SandboxFileInlineInputProof(scope, request.sandboxId(), request.idempotencyKey(), input, witness, null);
        try (var source = request.source(); var content = source.openStream()) {
            var command = new CreateInternalArtifactCommand(scope.tenantId(), targetBinding(proof.sandboxId(), request.role()),
                    input.contentType(), input.size(), withoutSha256Prefix(input.digest()), content, proof.key(),
                    appContextResolver.requireAppContext(scope.sourceAppId()), proof.reference(), proof, SandboxFileInlineInputProof.PURPOSE);
            var descriptor = internalArtifacts.createOwnedDirectAndPublish(command, file -> {
                if (originalInput(proof).isPresent()) throw new FileValidationException("Original Sandbox input reference already exists");
                persistReference(scope, proof.sandboxId(), witness.creationOperationId(), request.role(), input.path(), file, input.digest());
            });
            var row = originalInput(proof).orElseThrow(() -> new FileValidationException("Original Sandbox input reference is unavailable"));
            if (!row.fileCode().equals(descriptor.fileCode()) || !row.contentType().equals(descriptor.contentType())
                    || row.sizeBytes() != input.size() || !row.digest().equals(input.digest())) {
                throw new FileValidationException("Original Sandbox input reference differs from the adopted File");
            }
            return reference(row);
        } catch (IOException exception) {
            throw new FileStorageException("failed to read sandbox inline input", exception);
        }
    }

    private java.util.Optional<SandboxWorkspaceArtifactRecord> originalInput(SandboxFileInlineInputProof proof) {
        return artifacts.findInput(proof.scope(), proof.sandboxId(), proof.witness().creationOperationId(), proof.input().path());
    }

    private static SandboxInlineInputWitness.Input requireInlineInput(SandboxInlineInputWitness witness, SandboxWorkspacePath path) {
        if (witness == null) throw new FileValidationException("Managed Sandbox input requires the original accepted CREATE");
        return witness.inputs().stream().filter(input -> input.path().equals(path)).findFirst()
                .orElseThrow(() -> new FileValidationException("Sandbox input path is unavailable in the original request"));
    }

    @Override
    public SandboxArtifactSource authorizeInput(SandboxRuntimeScope scope, SandboxArtifactInputRequest request) {
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        SandboxArtifactInputRequest requiredRequest = Objects.requireNonNull(request, "request must not be null");
        SandboxArtifactReference reference = requiredRequest.reference();
        if (!requiredRequest.sandboxId().equals(reference.sandboxId())) {
            throw new FileValidationException("sandbox input reference does not belong to sandbox");
        }
        ExpectedFileBinding expectedBinding = targetBinding(reference.sandboxId(), reference.role());
        if (supportsManagedInputStaging()) return readManagedInput(requiredScope, requiredRequest, expectedBinding);
        InternalFileContent content = files.readInternalContent(
                new ReadInternalFileContentCommand(
                        requiredScope.tenantId(),
                        reference.fileCode(),
                        "sandbox-input:" + requiredRequest.purpose(),
                        Set.of(reference.contentType()),
                        expectedBinding
                ),
                new io.saasforge.file.application.InternalFileExecutionContext(
                        appContextResolver.requireAppContext(requiredScope.sourceAppId()),
                        "sandbox-input:" + requiredRequest.sandboxId()
                )
        );
        return verifiedInput(reference, content);
    }

    private SandboxArtifactSource readManagedInput(SandboxRuntimeScope scope, SandboxArtifactInputRequest request,
            ExpectedFileBinding expectedBinding) {
        var witness = request.witness();
        var input = requireInlineInput(witness, request.targetPath());
        var reference = request.reference();
        if (!SandboxFileInlineInputProof.ROLE.equals(reference.role()) || !input.path().equals(reference.workspacePath())
                || !input.classification().equals(request.purpose()) || !input.digest().equals(reference.digest())
                || input.size() != reference.sizeBytes() || input.size() <= 0 || input.size() > 64L * 1024 * 1024) {
            throw new FileValidationException("Sandbox inline read does not match the original request");
        }
        var proof = new SandboxFileInlineInputProof(scope, request.sandboxId(), SandboxFileInlineInputProof.key(witness, input),
                input, witness, reference);
        var context = new InternalFileExecutionContext(appContextResolver.requireAppContext(scope.sourceAppId()), proof.reference(), proof);
        var command = new ReadOwnedInternalFileCommand(context, scope.tenantId(), scope.tenantId(), reference.fileCode(),
                expectedBinding, Set.of(reference.contentType()), SandboxFileInlineInputProof.PURPOSE);
        return verifiedInput(reference, files.readOwnedInternalFile(command, Math.toIntExact(input.size())));
    }

    private static SandboxArtifactSource verifiedInput(SandboxArtifactReference reference, InternalFileContent content) {
        if (!reference.fileCode().equals(content.fileCode())
                || reference.sizeBytes() != content.sizeBytes()
                || !reference.digest().equals(withSha256Prefix(content.checksumSha256()))) {
            throw new FileValidationException("sandbox input reference metadata does not match file content");
        }
        return new InMemorySandboxArtifactSource(content.bytes(), reference.digest());
    }

    @Override
    public SandboxArtifactReference archiveOutput(SandboxRuntimeScope scope, SandboxArtifactOutputRequest request) {
        return archiveOutput(scope, request, null);
    }

    @Override
    public boolean supportsConfirmedOutputRecovery() {
        return files.usesScopedStorageDispatch();
    }

    @Override
    public SandboxArtifactReference recoverConfirmedOutput(SandboxRuntimeScope scope, SandboxArtifactOutputRequest request,
            Long terminationOperationId) {
        if (!supportsConfirmedOutputRecovery() || !SandboxFileArchiveProof.ROLE.equals(request.role())) {
            throw new FileValidationException("managed sandbox output recovery is unavailable");
        }
        return archiveOutput(scope, request, Objects.requireNonNull(terminationOperationId));
    }

    private SandboxArtifactReference archiveOutput(SandboxRuntimeScope scope, SandboxArtifactOutputRequest request,
            Long terminationOperationId) {
        SandboxArtifactOutputRequest requiredRequest = Objects.requireNonNull(request, "request must not be null");
        SandboxRuntimeScope requiredScope = Objects.requireNonNull(scope, "scope must not be null");
        SandboxFileArchiveProof proof = null;
        if (SandboxFileArchiveProof.ROLE.equals(requiredRequest.role()) && files.usesScopedStorageDispatch()) {
            var witness = requiredRequest.archiveWitness();
            if (witness == null
                    || !requiredRequest.operationId().equals(witness.terminalOperationId())) {
                throw new FileValidationException("managed sandbox output requires its original accepted read");
            }
            proof = new SandboxFileArchiveProof(requiredScope, requiredRequest.sandboxId(), requiredRequest.workspacePath(),
                    requiredRequest.idempotencyKey(), requiredRequest.contentType(), requiredRequest.sizeBytes(),
                    requiredRequest.digest(), witness);
        }
        return archive(
                requiredScope,
                requiredRequest.sandboxId(),
                requiredRequest.operationId(),
                requiredRequest.role(),
                requiredRequest.workspacePath(),
                requiredRequest.filename(),
                requiredRequest.contentType(),
                requiredRequest.sizeBytes(),
                requiredRequest.digest(),
                requiredRequest.source(),
                requiredRequest.idempotencyKey(),
                proof,
                terminationOperationId
        );
    }

    private SandboxArtifactReference archive(
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String role,
            SandboxWorkspacePath workspacePath,
            String filename,
            String contentType,
            long sizeBytes,
            String digest,
            SandboxArtifactSource source,
            String idempotencyKey,
            SandboxFileArchiveProof proof,
            Long terminationOperationId
    ) {
        Objects.requireNonNull(workspacePath, "workspacePath must not be null");
        Objects.requireNonNull(source, "source must not be null");
        requireText(filename, "filename must not be blank");
        requireText(contentType, "contentType must not be blank");
        if (source.sizeBytes() != sizeBytes || !digest.equals(source.digest())) {
            throw new FileValidationException("sandbox artifact source metadata does not match declaration");
        }
        try (source; InputStream content = source.openStream()) {
            var command = new CreateInternalArtifactCommand(
                    scope.tenantId(),
                    targetBinding(sandboxId, role),
                    contentType,
                    sizeBytes,
                    withoutSha256Prefix(digest),
                    content,
                    idempotencyKey,
                    appContextResolver.requireAppContext(scope.sourceAppId()),
                    operationId == null ? "sandbox-input:" + sandboxId : "sandbox-operation:" + operationId,
                    proof,
                    proof == null ? null : SandboxFileArchiveProof.PURPOSE
            );
            if (proof != null) {
                return terminationOperationId == null ? publishOrRecoverManaged(command, proof)
                        : recoverManagedReference(command, proof, terminationOperationId);
            }
            var descriptor = internalArtifacts.createDirect(command);
            return persistReference(
                    scope,
                    sandboxId,
                    operationId,
                    role,
                    workspacePath,
                    descriptor,
                    digest
            );
        } catch (IOException exception) {
            throw new FileStorageException("failed to read sandbox artifact content", exception);
        }
    }

    private SandboxArtifactReference publishOrRecoverManaged(CreateInternalArtifactCommand command, SandboxFileArchiveProof proof) {
        try {
            var descriptor = internalArtifacts.createOwnedDirectAndPublish(command, adopted -> publishManagedReference(proof, adopted));
            return requirePublishedReference(proof, descriptor);
        } catch (DataAccessException | TransactionException failure) {
            try {
                return recoverManagedReference(command, proof, null);
            } catch (RuntimeException recoveryFailed) {
                failure.addSuppressed(new FileStorageException("Confirmed Sandbox output publication recovery did not complete", null));
                throw failure;
            }
        }
    }

    private SandboxArtifactReference recoverManagedReference(CreateInternalArtifactCommand command, SandboxFileArchiveProof proof,
            Long terminationOperationId) {
        var local = new CreateInternalArtifactCommand(command.tenantId(), command.targetBinding(), command.contentType(),
                command.sizeBytes(), command.checksumSha256(), InputStream.nullInputStream(), command.idempotencyKey(),
                command.appContext(), command.executionReference(), new SandboxFileArchiveRecoveryProof(proof, terminationOperationId),
                command.storagePurpose());
        var descriptor = internalArtifacts.recoverConfirmedOwnedDirectAndPublish(local, adopted -> publishManagedReference(proof, adopted));
        return requirePublishedReference(proof, descriptor);
    }

    private void publishManagedReference(SandboxFileArchiveProof proof, InternalFileDescriptor descriptor) {
        var operationId = proof.witness().terminalOperationId();
        if (artifacts.findOutput(proof.scope(), proof.sandboxId(), operationId, proof.path()).isPresent()) {
            throw new FileValidationException("sandbox archive reference already exists for the original read");
        }
        persistReference(proof.scope(), proof.sandboxId(), operationId, SandboxFileArchiveProof.ROLE,
                proof.path(), descriptor, proof.digest());
    }

    private SandboxArtifactReference requirePublishedReference(SandboxFileArchiveProof proof, InternalFileDescriptor descriptor) {
        var row = artifacts.findOutput(proof.scope(), proof.sandboxId(), proof.witness().terminalOperationId(), proof.path())
                .orElseThrow(() -> new FileValidationException("original sandbox archive reference is unavailable"));
        if (!row.fileCode().equals(descriptor.fileCode()) || !row.contentType().equals(descriptor.contentType())
                || row.sizeBytes() != descriptor.sizeBytes() || !row.digest().equals(proof.digest())) {
            throw new FileValidationException("sandbox archive reference disagrees with the original File");
        }
        return reference(row);
    }

    private SandboxArtifactReference persistReference(
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String role,
            SandboxWorkspacePath workspacePath,
            InternalFileDescriptor descriptor,
            String digest
    ) {
        Long artifactId = nextId();
        Instant now = clock.instant();
        SandboxWorkspaceArtifactRecord record = new SandboxWorkspaceArtifactRecord(
                artifactId,
                scope,
                sandboxId,
                operationId,
                role,
                workspacePath,
                descriptor.fileCode(),
                descriptor.contentType(),
                descriptor.sizeBytes(),
                digest,
                now
        );
        artifacts.insert(record);
        return reference(record);
    }

    private static SandboxArtifactReference reference(SandboxWorkspaceArtifactRecord record) {
        return new SandboxArtifactReference(record.id(), record.sandboxId(), record.role(), record.workspacePath(),
                record.fileCode(), record.contentType(), record.sizeBytes(), record.digest());
    }

    private static ExpectedFileBinding targetBinding(Long sandboxId, String role) {
        return new ExpectedFileBinding(SandboxInternalArtifactBindingPolicy.BIZ_TYPE, sandboxId.toString(), role);
    }

    private Long nextId() {
        Long id = idSupplier.get();
        if (id == null || id <= 0) {
            throw new IllegalStateException("sandbox artifact id supplier returned an invalid id");
        }
        return id;
    }

    private static String withoutSha256Prefix(String digest) {
        if (digest == null || !digest.matches("^sha256:[0-9a-f]{64}$")) {
            throw new FileValidationException("sandbox artifact digest must be a sha256 digest");
        }
        return digest.substring("sha256:".length());
    }

    private static String withSha256Prefix(String digest) {
        String value = requireText(digest, "checksumSha256 must not be blank");
        if (value.startsWith("sha256:")) {
            return value;
        }
        if (!value.matches("^[0-9a-f]{64}$")) {
            throw new FileValidationException("checksumSha256 must be a sha256 digest");
        }
        return "sha256:" + value;
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new FileValidationException(message);
        }
        return value;
    }

    private record InMemorySandboxArtifactSource(byte[] bytes, String digest) implements SandboxArtifactSource {

        private InMemorySandboxArtifactSource {
            bytes = Objects.requireNonNull(bytes, "bytes must not be null").clone();
            withoutSha256Prefix(digest);
        }

        @Override
        public InputStream openStream() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public long sizeBytes() {
            return bytes.length;
        }

        @Override
        public String digest() {
            return digest;
        }

        @Override
        public void close() {
        }

        public byte[] bytes() {
            return bytes.clone();
        }
    }
}
