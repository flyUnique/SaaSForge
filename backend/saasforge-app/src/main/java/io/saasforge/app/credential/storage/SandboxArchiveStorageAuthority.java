package io.saasforge.app.credential.storage;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.sandbox.adapter.file.SandboxFileArchiveProof;
import io.saasforge.sandbox.adapter.file.SandboxFileArchiveRecoveryProof;
import io.saasforge.sandbox.application.SandboxOperationResultCodec;
import io.saasforge.sandbox.application.SandboxProviderRequestCodec;
import io.saasforge.sandbox.application.file.DefaultSandboxFileTransferFacade;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationStatus;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxOperationResultRepository;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileReadRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxFileStatRequest;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxKillProviderRequest;
import io.saasforge.sandbox.provider.SandboxProviderResultPayload;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileReadResult;
import io.saasforge.sandbox.provider.SandboxProviderViews.SandboxFileStat;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;

/** Proves the archive body against the original scoped, accepted Sandbox read. */
final class SandboxArchiveStorageAuthority {
    private final ObjectProvider<SandboxInstanceRepository> instances;
    private final ObjectProvider<SandboxOperationRepository> operations;
    private final ObjectProvider<SandboxOperationResultRepository> results;
    private final ObjectProvider<ObjectMapper> mappers;
    private final Clock clock;

    SandboxArchiveStorageAuthority(ObjectProvider<SandboxInstanceRepository> instances,
            ObjectProvider<SandboxOperationRepository> operations, ObjectProvider<SandboxOperationResultRepository> results,
            ObjectProvider<ObjectMapper> mappers, Clock clock) {
        this.instances = instances;
        this.operations = operations;
        this.results = results;
        this.mappers = mappers;
        this.clock = clock;
    }

    Instant require(SandboxFileArchiveProof proof, DirectFileStorageAuthority.Intent intent) {
        return require(proof, intent, null);
    }

    Instant requireRecovery(SandboxFileArchiveRecoveryProof proof, DirectFileStorageAuthority.Intent intent) {
        return require(proof.archive(), intent, proof.terminationOperationId());
    }

    private Instant require(SandboxFileArchiveProof proof, DirectFileStorageAuthority.Intent intent, Long terminationOperationId) {
        var binding = intent.binding();
        var content = intent.content();
        if (content == null || !matches(proof, intent.execution(), binding.bizType(), binding.bizId(),
                binding.bizRole(), intent.idempotencyKey(), content.contentType(), content.sizeBytes(),
                content.checksumSha256(), intent.purpose())) throw denied();
        return requireAcceptedRead(proof, true, terminationOperationId);
    }

    Instant require(SandboxFileArchiveProof proof, FileStorageOperation operation, boolean lock) {
        if (operation.action() != FileStorageOperation.Action.WRITE || operation.legacyRead() != null
                || operation.validatedBinding() != null) throw denied();
        var identity = operation.identity();
        if (identity.mode() != Mode.DIRECT || !proof.scope().tenantId().equals(identity.ownerTenantId())
                || !proof.scope().sourceAppId().equals(identity.sourceAppId())
                || !matches(proof, operation.execution(), identity.bizType(), identity.bizId(), identity.bizRole(),
                        identity.idempotencyKey(), identity.contentType(), identity.sizeBytes(),
                        identity.checksumSha256(), operation.internalPurpose())) throw denied();
        return requireAcceptedRead(proof, lock, null);
    }

    private static boolean matches(SandboxFileArchiveProof proof, Execution execution, String type, String id, String role,
            String key, String contentType, long size, String sha256, String purpose) {
        var viewer = proof.witness().viewer();
        return SandboxFileArchiveProof.protects(type, role) && proof.sandboxId().toString().equals(id)
                && proof.key().equals(key) && proof.size() == size && size > 0 && size <= 64L * 1024 * 1024
                && "application/octet-stream".equals(contentType) && contentType.equals(proof.contentType())
                && proof.digest().equals("sha256:" + sha256) && SandboxFileArchiveProof.PURPOSE.equals(purpose)
                && execution.actorType() == FileActorType.SYSTEM && proof.reference().equals(execution.executionReference())
                && proof.scope().tenantId().equals(execution.tenantId()) && proof.scope().sourceAppId().equals(execution.sourceAppId())
                && viewer.actor().actorType() == PrincipalType.SYS_USER && viewer.authMethod() == AuthenticationMethod.BEARER
                && viewer.sessionId() != null && proof.scope().tenantId().equals(viewer.tenantId())
                && proof.scope().sourceAppId().equals(viewer.appId());
    }

    private Instant requireAcceptedRead(SandboxFileArchiveProof proof, boolean lock, Long terminationOperationId) {
        var instanceRepository = instances.getIfAvailable();
        var operationRepository = operations.getIfAvailable();
        var resultRepository = results.getIfAvailable();
        var mapper = mappers.getIfAvailable();
        if (instanceRepository == null || operationRepository == null || resultRepository == null || mapper == null) throw denied();
        var scope = proof.scope();
        var instance = (lock ? instanceRepository.findByIdForUpdate(scope, proof.sandboxId())
                : instanceRepository.findById(scope, proof.sandboxId())).orElseThrow(StorageExecutionAuthority::denied);
        if (terminationOperationId == null) {
            if (!proof.matchesLiveInstance(instance, clock.instant())) throw denied();
        } else if (instance.status() != SandboxInstanceStatus.TERMINATED
                || instance.fencingToken() != proof.witness().fence() || !proof.witness().deadline().isAfter(clock.instant())) {
            throw denied();
        }
        var provider = instance.providerInstanceReference().orElseThrow(StorageExecutionAuthority::denied);
        var witness = proof.witness();
        var path = proof.path().value();
        String suffix = ":archive-output:" + path;
        if (!proof.key().endsWith(suffix) || proof.key().length() == suffix.length() || witness.readOperationIds().isEmpty()
                || witness.readOperationIds().size() > proof.size()) throw denied();
        String executionKey = proof.key().substring(0, proof.key().length() - suffix.length());
        String readKey = executionKey + ":output-read:" + path;
        var source = new AcceptedSource(operationRepository, resultRepository, new SandboxProviderRequestCodec(mapper),
                new SandboxOperationResultCodec(mapper), proof, lock);
        try {
            Instant terminatedAt = null;
            if (terminationOperationId != null) {
                var termination = source.requireOperation(terminationOperationId, SandboxOperationType.SANDBOX_KILL,
                        executionKey + ":sandbox-terminate", new SandboxKillProviderRequest(provider));
                if (!"EXECUTION_FAILED".equals(termination.origin().reason())
                        && !"EXECUTION_COMPLETE".equals(termination.origin().reason())) throw denied();
                terminatedAt = termination.createdAt();
            }
            var stat = source.require(witness.statOperationId(), SandboxOperationType.FILE_STAT, readKey + ":file-stat:" + path,
                    new SandboxFileStatRequest(provider, proof.path()));
            var expectedStat = new SandboxFileStat(proof.path(), false, proof.size(), proof.digest());
            source.requirePayload(stat, expectedStat);
            if (terminatedAt != null && stat.result().createdAt().isAfter(terminatedAt)) throw denied();
            if (!path.equals(stat.payload().get("path")) || !Boolean.FALSE.equals(stat.payload().get("directory"))
                    || proof.size() != number(stat.payload(), "sizeBytes") || !proof.digest().equals(stat.payload().get("digest")))
                throw denied();

            long offset = 0;
            var wholeDigest = sha256();
            for (int index = 0; index < witness.readOperationIds().size(); index++) {
                var now = clock.instant();
                if (!witness.deadline().isAfter(now) || offset >= proof.size()
                        || (terminationOperationId == null && !proof.matchesLiveInstance(instance, now))) throw denied();
                int maximum = (int) Math.min(DefaultSandboxFileTransferFacade.MAX_CHUNK_BYTES, proof.size() - offset);
                var read = source.require(witness.readOperationIds().get(index), SandboxOperationType.FILE_READ,
                        readKey + ":file-read:" + path + ":" + index,
                        new SandboxFileReadRequest(provider, proof.path(), offset, maximum));
                if (terminatedAt != null && read.result().createdAt().isAfter(terminatedAt)) throw denied();
                var payload = read.payload();
                if (!(payload.get("bytesBase64") instanceof String encoded) || encoded.length() > ((maximum + 2) / 3) * 4
                        || !(payload.get("eof") instanceof Boolean eof) || number(payload, "offset") != offset) throw denied();
                byte[] chunk = Base64.getDecoder().decode(encoded);
                if (chunk.length == 0 || chunk.length > maximum || eof && offset + chunk.length != proof.size()) throw denied();
                String digest = SandboxContentDigests.sha256(chunk);
                if (!digest.equals(payload.get("chunkDigest"))) throw denied();
                source.requirePayload(read, new SandboxFileReadResult(chunk, offset, eof, digest));
                wholeDigest.update(chunk);
                offset += chunk.length;
            }
            if (offset != proof.size() || !proof.digest().equals("sha256:" + HexFormat.of().formatHex(wholeDigest.digest())))
                throw denied();
        } catch (IllegalArgumentException | IllegalStateException invalidEvidence) {
            throw denied();
        }
        return terminationOperationId == null ? StorageExecutionAuthority.earlier(instance.expiresAt(), witness.deadline())
                : witness.deadline();
    }

    private static long number(Map<String, Object> value, String field) {
        return LongValueContract.nonNegativeNumber(value.get(field), field);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }

    private record AcceptedSource(SandboxOperationRepository operations, SandboxOperationResultRepository results,
            SandboxProviderRequestCodec requestCodec, SandboxOperationResultCodec resultCodec,
            SandboxFileArchiveProof proof, boolean lock) {

        AcceptedRead require(Long id, SandboxOperationType type, String key, SandboxProviderRequest expectedRequest) {
            var operation = requireOperation(id, type, key, expectedRequest);
            var result = results.findByOperationId(proof.scope(), id).orElseThrow(StorageExecutionAuthority::denied);
            if (!proof.sandboxId().equals(result.sandboxId()) || result.operationType() != type
                    || !type.name().equals(result.payloadKind())) throw denied();
            return new AcceptedRead(operation, result, resultCodec.view(result).payload());
        }

        io.saasforge.sandbox.core.runtime.SandboxOperation requireOperation(Long id, SandboxOperationType type,
                String key, SandboxProviderRequest expectedRequest) {
            var scope = proof.scope();
            var operation = (lock ? operations.findByIdForUpdate(scope, id) : operations.findById(scope, id))
                    .orElseThrow(StorageExecutionAuthority::denied);
            if (!operation.sandboxId().equals(proof.sandboxId()) || operation.operationType() != type
                    || operation.status() != SandboxOperationStatus.SUCCEEDED || !key.equals(operation.idempotencyKey())
                    || operation.origin() == null || !PrincipalType.SYS_USER.name().equals(operation.origin().actorType())
                    || !proof.witness().viewer().actor().actorId().equals(operation.origin().actorId())) throw denied();
            var request = requestCodec.decode(type, operations.findTypedRequestJson(scope, id)
                    .orElseThrow(StorageExecutionAuthority::denied));
            if (!expectedRequest.equals(request) || !operation.canonicalRequestDigest().equals(
                    SandboxContentDigests.sha256(requestCodec.encode(type, request).getBytes(StandardCharsets.UTF_8)))) throw denied();
            return operation;
        }

        void requirePayload(AcceptedRead read, SandboxProviderResultPayload expected) {
            if (!resultCodec.record(read.operation(), expected, read.result().createdAt()).payloadDigest()
                    .equals(read.result().payloadDigest())) throw denied();
        }
    }

    private record AcceptedRead(io.saasforge.sandbox.core.runtime.SandboxOperation operation,
            io.saasforge.sandbox.port.SandboxOperationResultRecord result, Map<String, Object> payload) { }
}
