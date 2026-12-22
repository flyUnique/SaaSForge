package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisReleaseAttachmentRepository implements ReleaseAttachmentRepository {
    private final ReleaseAttachmentMapper mapper;
    private final ReleaseInstallationRepository installations;
    private final ObjectMapper json;

    public MybatisReleaseAttachmentRepository(ReleaseAttachmentMapper mapper, ReleaseInstallationRepository installations, ObjectMapper json) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.installations = Objects.requireNonNull(installations, "installations");
        this.json = Objects.requireNonNull(json, "json");
    }

    @Override public Optional<Reception> reception(Long appId, Long installationId) { return reception(appId, installationId, false); }
    @Override public Optional<Reception> lockReception(Long appId, Long installationId) { requireTransaction(); return reception(appId, installationId, true); }
    private Optional<Reception> reception(Long appId, Long installationId, boolean lock) {
        var row = mapper.reception(positive(appId), positive(installationId), lock);
        return Optional.ofNullable(row).map(value -> {
            if (value.schemaVersion()!=2) throw new IllegalArgumentException("RELEASE_ATTACHMENT_FORMAT_UNSUPPORTED");
            return new Reception(value.id(),value.operationTenantId(),value.receivedById(),value.state(),value.schemaVersion(),
                    installations.loadBundle(appId,value.bundleId()).artifacts(),value.supersedesInstallationId());
        });
    }

    @Override public Optional<AttachmentTransfer> find(AttachmentTransfer.Key key, boolean lock) {
        if (lock) requireTransaction();
        return Optional.ofNullable(mapper.find(key, lock)).map(this::transfer);
    }
    @Override public Optional<AttachmentTransfer> findById(Long appId, Long id, boolean lock) {
        if (lock) requireTransaction();
        return Optional.ofNullable(mapper.findById(positive(appId), positive(id), lock)).map(this::transfer);
    }
    @Override public List<AttachmentTransfer> list(Long appId, Long installationId) {
        return mapper.list(positive(appId), positive(installationId)).stream().map(this::transfer).toList();
    }

    @Override public boolean isReferenced(Long appId, Long transferId) {
        return mapper.isReferenced(positive(appId), positive(transferId));
    }

    @Override
    public AttachmentTransfer create(ReleaseAccess access, Long installationId, ArtifactRef source, PortableAttachment descriptor,
            AttachmentTransfer.Purpose purpose, NativeMetadataOwner owner, Long inheritedFromTransferId, Instant now) {
        requireTransaction();
        requireOperationTenant(access, installationId);
        var id = MybatisPlusIdGenerator.nextId();
        var key = new AttachmentTransfer.Key(access.appId(), installationId, source.portableDigest(), descriptor.logicalKey(), purpose, owner);
        var row = new AttachmentTransfer(id, key, descriptor, owner.tenantId() == null ? access.operationTenantId() : owner.tenantId(),
                AttachmentTransfer.State.RESERVED, 0, null, null, access.actor().id(), "metadata-attachment:" + id, inheritedFromTransferId);
        mapper.insert(row, write(descriptor), now);
        var saved = find(key, true).orElseThrow(() -> new IllegalStateException("RELEASE_ATTACHMENT_NOT_RESERVED"));
        return saved;
    }

    @Override public AttachmentTransfer attachFile(AttachmentTransfer expected, TargetFileReference file, Instant now) {
        requireTransaction();
        if (!expected.key().appId().equals(file.sourceAppId()) || !expected.storageTenantId().equals(file.tenantId())
                || !expected.descriptor().equals(file.descriptor())) throw new IllegalArgumentException("RELEASE_ATTACHMENT_NATIVE_FILE_MISMATCH");
        requireOne(mapper.attachFile(expected, file.fileId(), file.fileCode(), now));
        return changed(expected);
    }
    @Override public AttachmentTransfer claim(AttachmentTransfer expected, Instant expires, Instant now) {
        requireTransaction(); requireOne(mapper.claim(expected, expires, now));
        return changed(expected);
    }
    @Override public AttachmentTransfer complete(AttachmentTransfer expected, Instant now) {
        requireTransaction(); requireOne(mapper.complete(expected, now));
        return changed(expected);
    }
    @Override public void fail(AttachmentTransfer expected, String error, Instant now) {
        requireTransaction();
        if (!"RELEASE_ATTACHMENT_TRANSFER_FAILED".equals(error)) throw new IllegalArgumentException("Invalid transfer error code");
        if (mapper.fail(expected, error, now) == 1) changed(expected);
    }
    @Override public void discard(AttachmentTransfer expected, ReleaseAccess access, Instant now) {
        requireTransaction();
        if (!access.appId().equals(expected.key().appId())) throw new IllegalArgumentException("RELEASE_ATTACHMENT_SCOPE_MISMATCH");
        requireOperationTenant(access, expected.key().installationId());
        requireOne(mapper.discard(expected, now));
    }

    private AttachmentTransfer changed(AttachmentTransfer before) {
        return findById(before.key().appId(), before.id(), true).orElseThrow();
    }
    private void requireOperationTenant(ReleaseAccess access, Long installationId) {
        var reception = Objects.requireNonNull(mapper.reception(access.appId(), installationId, false), "attachment installation missing");
        if (!Objects.equals(access.operationTenantId(), reception.operationTenantId()))
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_OPERATION_TENANT_MISMATCH");
    }
    private AttachmentTransfer transfer(ReleaseAttachmentMapper.TransferRow row) {
        var descriptor = read(row.descriptorJson());
        var owner = new NativeMetadataOwner(MetadataScope.valueOf(row.ownerScope()), row.ownerAppId(), row.ownerTenantId());
        var key = new AttachmentTransfer.Key(row.appId(), row.installationId(), row.artifactDigest(), row.logicalKey(), AttachmentTransfer.Purpose.valueOf(row.purpose()), owner);
        var file = row.fileId() == null ? null : new TargetFileReference(row.fileId(), row.fileCode(), row.storageTenantId(), row.appId(), descriptor);
        return new AttachmentTransfer(row.id(), key, descriptor, row.storageTenantId(), AttachmentTransfer.State.valueOf(row.state()),
                row.versionNo(), row.leaseExpiresAt(), file, row.requestedById(), row.executionReference(), row.inheritedFromTransferId());
    }
    private PortableAttachment read(String value) {
        try { return json.readValue(value, PortableAttachment.class); }
        catch (JacksonException invalid) { throw new IllegalStateException("RELEASE_ATTACHMENT_STORED_DESCRIPTOR_INVALID"); }
    }
    private String write(PortableAttachment value) {
        try { return json.writeValueAsString(value); }
        catch (JacksonException invalid) { throw new IllegalStateException("RELEASE_ATTACHMENT_DESCRIPTOR_INVALID"); }
    }
    private static void requireOne(int count) { if (count != 1) throw new IllegalStateException("RELEASE_ATTACHMENT_REVISION_CONFLICT"); }
    private static Long positive(Long value) { if (value == null || value <= 0) throw new IllegalArgumentException("Positive attachment reference required"); return value; }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("RELEASE_ATTACHMENT_PERSISTENCE_TRANSACTION_REQUIRED");
    }
}
