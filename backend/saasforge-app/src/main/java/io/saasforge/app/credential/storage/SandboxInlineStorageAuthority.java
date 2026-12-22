package io.saasforge.app.credential.storage;

import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.InternalArtifactFilenamePolicy;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.sandbox.adapter.file.SandboxFileInlineInputProof;
import io.saasforge.sandbox.application.SandboxOperationFactory;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.port.SandboxInlineInputWrite;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.port.SandboxInlineInputWitness;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxWorkspaceArtifactRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;
import static io.saasforge.app.credential.storage.StorageExecutionAuthority.earlier;

/** Revalidates an exact inline File against the original authenticated Sandbox CREATE. */
final class SandboxInlineStorageAuthority {
    private final ObjectProvider<SandboxInstanceRepository> instances;
    private final ObjectProvider<SandboxOperationRepository> operations;
    private final ObjectProvider<SandboxWorkspaceArtifactRepository> artifacts;
    private final Clock clock;
    private final InternalArtifactFilenamePolicy types = new InternalArtifactFilenamePolicy();

    SandboxInlineStorageAuthority(ObjectProvider<SandboxInstanceRepository> instances,
            ObjectProvider<SandboxOperationRepository> operations, ObjectProvider<SandboxWorkspaceArtifactRepository> artifacts, Clock clock) {
        this.instances = instances;
        this.operations = operations;
        this.artifacts = artifacts;
        this.clock = clock;
    }

    Instant require(SandboxFileInlineInputProof proof, DirectFileStorageAuthority.Intent intent) {
        var binding = intent.binding();
        var content = intent.content();
        if (proof.artifact() != null || content == null || !matches(proof, intent.execution(), binding.bizType(),
                binding.bizId(), binding.bizRole(), intent.idempotencyKey(), content.contentType(), content.sizeBytes(),
                content.checksumSha256(), intent.purpose())) throw denied();
        return requireAcceptedCreate(proof, true);
    }

    Instant require(SandboxFileInlineInputProof proof, FileStorageOperation operation, boolean lock) {
        var action = operation.action();
        if (operation.legacyRead() != null || action != FileStorageOperation.Action.WRITE
                && action != FileStorageOperation.Action.READ) throw denied();
        var id = operation.identity();
        if (id.mode() != Mode.DIRECT || !proof.scope().tenantId().equals(id.ownerTenantId())
                || !proof.scope().sourceAppId().equals(id.sourceAppId())
                || !matches(proof, operation.execution(), id.bizType(), id.bizId(), id.bizRole(), id.idempotencyKey(),
                        id.contentType(), id.sizeBytes(), id.checksumSha256(), operation.internalPurpose())) throw denied();
        var deadline = requireAcceptedCreate(proof, lock);
        if (action == FileStorageOperation.Action.WRITE) {
            if (proof.artifact() != null || operation.validatedBinding() != null) throw denied();
        } else {
            requireOriginalArtifact(proof, operation);
        }
        return deadline;
    }

    Instant lockProviderRegistration(SandboxInlineInputWrite input) {
        var witness = input.witness();
        var artifact = input.artifact();
        var scope = witness.creation().scope();
        var proof = new SandboxFileInlineInputProof(scope, artifact.sandboxId(),
                SandboxFileInlineInputProof.key(witness, input.input()), input.input(), witness, artifact);
        var deadline = requireAcceptedCreate(proof, true);
        requireArtifactRow(proof);
        return deadline;
    }

    Instant lockProviderDispatch(SandboxRuntimeScope scope, SandboxOperation operation, SandboxInlineInputOrigin witness) {
        var instanceRepository = instances.getIfAvailable();
        var operationRepository = operations.getIfAvailable();
        var artifactRepository = artifacts.getIfAvailable();
        if (instanceRepository == null || operationRepository == null || artifactRepository == null
                || operation.operationType() != SandboxOperationType.FILE_WRITE || !scope.equals(operation.scope())) throw denied();

        var instance = instanceRepository.findByIdForUpdate(scope, operation.sandboxId()).orElseThrow(StorageExecutionAuthority::denied);
        if (instance.status() != SandboxInstanceStatus.RUNNING || instance.fencingToken() != witness.fence()) throw denied();
        var create = operationRepository.findByIdForUpdate(scope, witness.createOperationId()).orElseThrow(StorageExecutionAuthority::denied);
        var original = instanceRepository.findCreation(scope, create.idempotencyKey()).orElseThrow(StorageExecutionAuthority::denied);
        requireCreateOperation(create, original, instance.id());
        var current = operationRepository.findByIdForUpdate(scope, operation.id()).orElseThrow(StorageExecutionAuthority::denied);
        var origin = current.origin();
        if (current.status() != SandboxOperationStatus.IN_FLIGHT || current.operationType() != SandboxOperationType.FILE_WRITE
                || !current.sandboxId().equals(instance.id()) || origin == null || !origin.equals(operation.origin())
                || !current.canonicalRequestDigest().equals(operation.canonicalRequestDigest())
                || current.fencingToken() != operation.fencingToken()
                || !origin.actorType().equals(original.requestedByType()) || !Objects.equals(origin.actorId(), original.requestedById())
                || original.executionReference() != null) throw denied();
        var artifact = artifactRepository.findById(scope, witness.artifactId()).orElseThrow(StorageExecutionAuthority::denied);
        if (!scope.equals(artifact.scope()) || !instance.id().equals(artifact.sandboxId())
                || !create.id().equals(artifact.operationId()) || !SandboxFileInlineInputProof.ROLE.equals(artifact.role())) throw denied();
        return earlier(witness.deadline(), instance.expiresAt());
    }

    private boolean matches(SandboxFileInlineInputProof proof, Execution execution, String type, String sandboxId,
            String role, String key, String contentType, long size, String digest, String purpose) {
        var input = proof.input();
        return SandboxFileInlineInputProof.protects(type, role) && proof.sandboxId().toString().equals(sandboxId)
                && proof.key().equals(key) && SandboxFileInlineInputProof.PURPOSE.equals(purpose)
                && input.size() == size && size > 0 && size <= 64L * 1024 * 1024
                && types.canonicalMimeType(input.contentType()).equals(contentType) && input.digest().equals("sha256:" + digest)
                && execution.actorType() == FileActorType.SYSTEM && proof.reference().equals(execution.executionReference())
                && proof.scope().tenantId().equals(execution.tenantId()) && proof.scope().sourceAppId().equals(execution.sourceAppId());
    }

    private Instant requireAcceptedCreate(SandboxFileInlineInputProof proof, boolean lock) {
        var witness = proof.witness();
        var create = witness.creation();
        var viewer = witness.viewer();
        var scope = proof.scope();
        var actor = viewer.actor();
        if (!scope.equals(create.scope()) || !scope.tenantId().equals(viewer.tenantId()) || !scope.sourceAppId().equals(viewer.appId())
                || actor == null || viewer.authMethod() != AuthenticationMethod.BEARER
                || actor.actorType() != PrincipalType.SYS_USER && actor.actorType() != PrincipalType.CUSTOMER
                || !actor.actorType().name().equals(create.actor().actorType()) || !actor.actorId().equals(create.actor().actorId())
                || create.actor().executionReference() != null || !witness.inputs().contains(proof.input())
                || !proof.key().equals(SandboxFileInlineInputProof.key(witness, proof.input()))
                || !SandboxInlineInputWitness.digest(viewer.sessionId(), witness.inputs(), witness.timeout()).equals(create.inlineInputDigest())) {
            throw denied();
        }
        var instanceRepository = instances.getIfAvailable();
        var operationRepository = operations.getIfAvailable();
        if (instanceRepository == null || operationRepository == null) throw denied();
        var instance = (lock ? instanceRepository.findByIdForUpdate(scope, proof.sandboxId())
                : instanceRepository.findById(scope, proof.sandboxId())).orElseThrow(StorageExecutionAuthority::denied);
        var original = instanceRepository.findCreation(scope, create.idempotencyKey()).orElseThrow(StorageExecutionAuthority::denied);
        if (!original.sandboxId().equals(instance.id()) || !scope.equals(original.scope())
                || !original.requestDigest().equals(SandboxOperationFactory.creationIdentityDigest(create))
                || !create.actor().actorType().equals(original.requestedByType())
                || !create.actor().actorId().equals(original.requestedById()) || original.executionReference() != null
                || !create.ownerType().equals(instance.ownerType()) || !create.ownerRef().equals(instance.ownerRef())
                || instance.status() != SandboxInstanceStatus.RUNNING || instance.fencingToken() != witness.fence()) throw denied();
        var operation = (lock ? operationRepository.findByIdForUpdate(scope, witness.creationOperationId())
                : operationRepository.findById(scope, witness.creationOperationId())).orElseThrow(StorageExecutionAuthority::denied);
        requireCreateOperation(operation, original, instance.id());
        var deadline = earlier(earlier(instance.expiresAt(), witness.deadline()), original.requestedAt().plus(witness.timeout()));
        if (!deadline.isAfter(clock.instant())) throw denied();
        return deadline;
    }

    private static void requireCreateOperation(SandboxOperation operation,
            SandboxInstanceRepository.SandboxCreationIdentity original, Long sandboxId) {
        var origin = operation.origin();
        if (!original.scope().equals(operation.scope()) || !sandboxId.equals(original.sandboxId()) || !sandboxId.equals(operation.sandboxId())
                || operation.operationType() != SandboxOperationType.SANDBOX_CREATE || operation.status() != SandboxOperationStatus.SUCCEEDED
                || !original.idempotencyKey().equals(operation.idempotencyKey()) || origin == null
                || !original.requestedByType().equals(origin.actorType()) || !Objects.equals(original.requestedById(), origin.actorId())
                || origin.executionReference() != null || !"SANDBOX_CREATE".equals(origin.reason())) throw denied();
    }

    private void requireOriginalArtifact(SandboxFileInlineInputProof proof, FileStorageOperation operation) {
        var artifact = proof.artifact();
        var binding = operation.validatedBinding();
        var id = operation.identity();
        if (artifact == null || binding == null
                || !artifact.sandboxId().equals(proof.sandboxId()) || !artifact.workspacePath().equals(proof.input().path())
                || !SandboxFileInlineInputProof.ROLE.equals(artifact.role()) || !id.fileCode().equals(artifact.fileCode())
                || !id.contentType().equals(artifact.contentType()) || id.sizeBytes() != artifact.sizeBytes()
                || !proof.input().digest().equals(artifact.digest())
                || !id.bindingId().equals(binding.bindingId()) || !id.fileId().equals(binding.fileId())
                || !id.sourceAppId().equals(binding.sourceAppId()) || !id.ownerTenantId().equals(binding.tenantId())
                || binding.unboundAt() != null || binding.boundByType() != FileActorType.SYSTEM || binding.boundById() != null
                || !proof.reference().equals(binding.boundExecutionReference())
                || !binding.matchesRole(id.bizType(), id.bizId(), id.bizRole())) throw denied();
        requireArtifactRow(proof);
    }

    private void requireArtifactRow(SandboxFileInlineInputProof proof) {
        var artifact = proof.artifact();
        var repository = artifacts.getIfAvailable();
        if (repository == null) throw denied();
        var row = repository.findById(proof.scope(), artifact.artifactId()).orElseThrow(StorageExecutionAuthority::denied);
        if (!proof.scope().equals(row.scope()) || !artifact.sandboxId().equals(row.sandboxId())
                || !proof.witness().creationOperationId().equals(row.operationId()) || !artifact.role().equals(row.role())
                || !artifact.workspacePath().equals(row.workspacePath()) || !artifact.fileCode().equals(row.fileCode())
                || !artifact.contentType().equals(row.contentType()) || artifact.sizeBytes() != row.sizeBytes()
                || !artifact.digest().equals(row.digest())) throw denied();
    }
}
