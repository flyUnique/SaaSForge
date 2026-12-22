package io.saasforge.file.adapter.storage;

import io.saasforge.file.adapter.storage.minio.ManagedMinioObjectStorage;
import io.saasforge.file.adapter.storage.tencent.ManagedTencentCosObjectStorage;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.LegacyUploadVerification;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.file.port.StorageWriteRepository;
import io.saasforge.file.port.VerifiedUploadVersion;
import org.springframework.scheduling.TaskScheduler;

import java.io.InputStream;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** Explicit composition of the File owner port. Retains target adapters, never material or operation authority. */
public final class ManagedObjectStoragePort implements ObjectStoragePort, AutoCloseable {
    private final StorageWriteRepository targets;
    private final StorageManagedCredentialPort credentials;
    private final Function<FileStorageOperation, StorageCredentialExecution> executions;
    private final Clock clock;
    private final TaskScheduler scheduler;
    private final Function<Target, ManagedTencentCosObjectStorage> cosFactory;
    private final Map<AdapterKey, RegisteredAdapter> adapters = new HashMap<>();
    private boolean closed;

    public ManagedObjectStoragePort(StorageWriteRepository targets, StorageManagedCredentialPort credentials,
            Function<FileStorageOperation, StorageCredentialExecution> executions, Clock clock, TaskScheduler scheduler) {
        this(targets, credentials, executions, clock, scheduler,
                target -> new ManagedTencentCosObjectStorage(target, credentials, clock));
    }

    ManagedObjectStoragePort(StorageWriteRepository targets, StorageManagedCredentialPort credentials,
            Function<FileStorageOperation, StorageCredentialExecution> executions, Clock clock, TaskScheduler scheduler,
            Function<Target, ManagedTencentCosObjectStorage> cosFactory) {
        this.targets = Objects.requireNonNull(targets);
        this.credentials = Objects.requireNonNull(credentials);
        this.executions = Objects.requireNonNull(executions);
        this.clock = Objects.requireNonNull(clock);
        this.scheduler = Objects.requireNonNull(scheduler);
        this.cosFactory = Objects.requireNonNull(cosFactory);
    }

    @Override public boolean confirmsScopedDispatch() { return true; }

    @Override public java.util.Optional<io.saasforge.file.port.DirectFileStorageAuthority> directFileStorageAuthority() {
        return credentials.directFileStorageAuthority();
    }

    @Override public LegacyUploadVerification verifyLegacyUpload(FileStorageOperation operation) {
        var route = route(operation, operation.objectKey());
        return route.adapter().verifyLegacyUpload(route.execution(), operation);
    }

    @Override public void putObject(FileStorageOperation operation, PutObjectRequest request) {
        var route = route(operation, request.objectKey());
        route.adapter().putObject(route.execution(), operation, request);
    }

    @Override public GetObjectResponse getObject(FileStorageOperation operation, String key) {
        var route = route(operation, key);
        return route.adapter().getObject(route.execution(), operation, key);
    }

    @Override public GetObjectResponse getObjectBounded(FileStorageOperation operation, String key, int maxBytes) {
        var route = route(operation, key);
        return route.adapter().getObjectBounded(route.execution(), operation, key, maxBytes);
    }

    @Override public InputStream openObjectBounded(FileStorageOperation operation, String key, int maxBytes) {
        var route = route(operation, key);
        return route.adapter().openObjectBounded(route.execution(), operation, key, maxBytes);
    }

    @Override public ObjectMetadata getObjectMetadata(FileStorageOperation operation, String key) {
        var route = route(operation, key);
        return route.adapter().getObjectMetadata(route.execution(), operation, key);
    }

    @Override public VerifiedUploadVersion verifyUploadVersion(FileStorageOperation operation, String key) {
        var route = route(operation, key);
        return route.adapter().verifyUploadVersion(route.execution(), operation, key);
    }

    @Override public void requireBoundedUploadPublication(FileStorageOperation operation,
            StorageManagedCredentialPort.CredentialRevision verifiedWith) {
        credentials.requireBoundedUploadPublication(executions.apply(operation), operation, verifiedWith);
    }

    @Override public PresignedUploadResponse createPresignedUpload(FileStorageOperation operation, PresignedUploadRequest request) {
        var route = route(operation, request.objectKey());
        return route.adapter().createPresignedUpload(route.execution(), operation, request);
    }

    @Override public PresignedAccessResponse createPresignedAccess(FileStorageOperation operation, PresignedAccessRequest request) {
        var route = route(operation, request.objectKey());
        return route.adapter().createPresignedAccess(route.execution(), operation, request);
    }

    @Override public void deleteObject(FileStorageOperation operation, String key) {
        var route = route(operation, key);
        route.adapter().deleteObject(route.execution(), operation, key);
    }

    @Override public GetObjectResponse getObject(String key) {
        requireClasspath(key);
        return ClasspathObjectStorageObjects.getObject(key);
    }

    @Override public ObjectMetadata getObjectMetadata(String key) {
        requireClasspath(key);
        return ClasspathObjectStorageObjects.getObjectMetadata(key);
    }

    @Override public GetObjectResponse getObjectBounded(String key, int maxBytes) {
        requireClasspath(key);
        throw new UnsupportedOperationException("native bounded classpath read unavailable");
    }

    @Override public InputStream openObjectBounded(String key, int maxBytes) {
        requireClasspath(key);
        throw new UnsupportedOperationException("native bounded classpath stream unavailable");
    }

    @Override public void putObject(PutObjectRequest request) { throw denied(); }
    @Override public void deleteObject(String key) { throw denied(); }
    @Override public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) { throw denied(); }
    @Override public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) { throw denied(); }

    private Route route(FileStorageOperation operation, String key) {
        if (operation == null || !operation.objectKey().equals(key) || ClasspathObjectStorageObjects.supports(key)
                || !operation.targetRevisionId().equals(operation.target().revisionId())) throw denied();
        var execution = executions.apply(operation);
        return new Route(adapter(operation.target(), operation.legacyRead() != null), execution);
    }

    private synchronized ManagedNativeObjectStorage adapter(Target supplied, boolean legacyReads) {
        if (closed) throw denied();
        var key = new AdapterKey(supplied.revisionId(), legacyReads);
        var retained = adapters.get(key);
        if (retained != null) {
            if (!retained.target().equals(supplied)) throw denied();
            return retained.adapter();
        }
        var registered = targets.globalTarget(supplied.revisionId());
        if (!registered.equals(supplied)) throw denied();
        var adapter = switch (registered.provider()) {
            case "MINIO" -> legacyReads ? ManagedMinioObjectStorage.forLegacyReads(registered, credentials, clock, scheduler)
                    : new ManagedMinioObjectStorage(registered, credentials, clock, scheduler);
            case "COS" -> cosFactory.apply(registered);
            default -> throw denied();
        };
        adapters.put(key, new RegisteredAdapter(registered, adapter));
        return adapter;
    }

    @Override public synchronized void close() {
        closed = true;
        adapters.values().forEach(adapter -> adapter.adapter().close());
        adapters.clear();
    }

    private static void requireClasspath(String key) {
        if (!ClasspathObjectStorageObjects.supports(key)) throw denied();
    }

    private static FileAccessDeniedException denied() {
        return new FileAccessDeniedException("Exact scoped storage operation required");
    }

    private record AdapterKey(Long revisionId, boolean legacyReads) { }
    private record RegisteredAdapter(Target target, ManagedNativeObjectStorage adapter) { }
    private record Route(ManagedNativeObjectStorage adapter, StorageCredentialExecution execution) { }
}
