package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeExecutionFence;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentStoragePort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReleaseAttachmentReceptionTest {
    private final byte[] bytes = new byte[] {1, 2, 3, 4};
    private final Instant now = Instant.parse("2026-10-03T04:00:00Z");
    private final ReleaseAccess access = access(2L);
    private final PortableAttachment descriptor = new PortableAttachment("source", "SOURCE_DOCUMENT", "a.pdf", "application/pdf", 4, Sha256Digests.bytes(bytes));
    private final ArtifactRef source = new ArtifactRef(new ArtifactKey("DOCUMENT_TEMPLATE", "APP", "saasforge", null, "doc"), "source", "1", "a".repeat(64));
    private final PortableArtifact artifact = new PortableArtifact(source, 1, "{}", List.of(), List.of(), List.of(), List.of(descriptor));
    private final ReleaseAttachmentRepository repository = mock(ReleaseAttachmentRepository.class);
    private final ReleaseAttachmentStoragePort storage = mock(ReleaseAttachmentStoragePort.class);

    @Test void preparingInstallationMaterializesExactReceivedBytesWithoutAcceptingAnotherReception() {
        var service = materializationService(false);
        assertThat(service.materialize(access, 10L, source.portableDigest(), "source", new NativeMetadataOwner(MetadataScope.APP, 3L, null)))
                .isEqualTo(transfer(AttachmentTransfer.State.AVAILABLE, 3, null).file());
        verify(storage).write(eq(access), any(), org.mockito.AdditionalMatchers.aryEq(bytes));
        org.mockito.Mockito.doReturn(Optional.empty()).when(repository)
                .find(eq(transfer(AttachmentTransfer.State.AVAILABLE, 3, null).key()), eq(false));
        assertThatThrownBy(() -> service.receive(access, 10L, source.portableDigest(), "source", new ByteArrayInputStream(bytes)))
                .hasMessage("RELEASE_ATTACHMENT_INSTALLATION_IMMUTABLE");
    }

    @Test void changedInstallationStateAfterMaterializationIoRejectsCompletion() {
        var service = materializationService(true);
        assertThatThrownBy(() -> service.materialize(access, 10L, source.portableDigest(), "source", new NativeMetadataOwner(MetadataScope.APP, 3L, null)))
                .hasMessage("RELEASE_ATTACHMENT_INSTALLATION_IMMUTABLE");
        verify(repository, never()).complete(any(), any());
    }

    private ReleaseAttachmentService materializationService(boolean changesAfterIo) {
        var service = service(2L);
        var reception = new ReleaseAttachmentRepository.Reception(10L, 2L, 7L, "INSTALLING", 2, List.of(artifact), null);
        when(repository.reception(3L, 10L)).thenReturn(Optional.of(reception));
        when(repository.lockReception(3L, 10L)).thenReturn(Optional.of(reception));
        var received = transfer(AttachmentTransfer.State.AVAILABLE, 3, null);
        var key = new AttachmentTransfer.Key(3L, 10L, source.portableDigest(), "source", AttachmentTransfer.Purpose.MATERIALIZED,
                new NativeMetadataOwner(MetadataScope.APP, 3L, null));
        var candidate = new AttachmentTransfer(21L, key, descriptor, 2L, AttachmentTransfer.State.FAILED, 3, null,
                received.file(), 7L, "metadata-attachment:21", null);
        var claimed = new AttachmentTransfer(21L, key, descriptor, 2L, AttachmentTransfer.State.TRANSFERRING, 4, now.plusSeconds(120),
                received.file(), 7L, "metadata-attachment:21", null);
        var current = new java.util.concurrent.atomic.AtomicReference<>(candidate);
        when(repository.find(any(), any(Boolean.class))).thenAnswer(call ->
                Optional.of(call.<AttachmentTransfer.Key>getArgument(0).purpose() == AttachmentTransfer.Purpose.RECEIVED ? received : current.get()));
        when(storage.open(eq(access), eq(received), org.mockito.ArgumentMatchers.anyInt())).thenReturn(new ByteArrayInputStream(bytes));
        when(repository.claim(eq(candidate), any(), any())).thenAnswer(call -> { current.set(claimed); return claimed; });
        when(repository.complete(eq(claimed), any())).thenReturn(new AttachmentTransfer(21L, key, descriptor, 2L,
                AttachmentTransfer.State.AVAILABLE, 5, null, received.file(), 7L, "metadata-attachment:21", null));
        if (changesAfterIo) org.mockito.Mockito.doAnswer(call -> {
            when(repository.lockReception(3L, 10L)).thenReturn(Optional.of(new ReleaseAttachmentRepository.Reception(
                    10L, 2L, 7L, "READY", 2, List.of(artifact), null)));
            return null;
        }).when(storage).write(eq(access), any(), any());
        return service;
    }

    @Test
    void tamperingAndForeignReceptionTenantAreRejectedBeforeClaimOrFileWrite() {
        var service = service(2L);
        assertThatThrownBy(() -> service.receive(access, 10L, source.portableDigest(), "source", new ByteArrayInputStream(new byte[] {4, 3, 2, 1})))
                .hasMessage("RELEASE_ATTACHMENT_CHECKSUM_MISMATCH");
        assertThatThrownBy(() -> service.receive(access(3L), 10L, source.portableDigest(), "source", new ByteArrayInputStream(bytes)))
                .hasMessage("RELEASE_ATTACHMENT_RECEPTION_SCOPE_DENIED");
        verify(repository, never()).create(any(), anyLong(), any(), any(), any(), any(), any(), any());
        verify(storage, never()).reserve(any(), any());
    }

    @Test
    void retryAvailableFileVerifiesExactNativeReferenceAndDoesNotCreateAnotherFile() {
        var service = service(2L);
        var available = transfer(AttachmentTransfer.State.AVAILABLE, 3, null);
        when(repository.find(any(), eq(false))).thenReturn(Optional.of(available));
        assertThat(service.receive(access, 10L, source.portableDigest(), "source", new ByteArrayInputStream(bytes)))
                .isEqualTo(available.file());
        verify(storage).verify(access, available);
        verify(storage, never()).reserve(any(), any());
        verify(storage, never()).write(any(), any(), any());
    }

    @Test
    void activeLeaseAndNativeReferenceDriftBlockAConcurrentRetry() {
        var service = service(2L);
        when(repository.find(any(), eq(false))).thenReturn(Optional.of(transfer(AttachmentTransfer.State.TRANSFERRING, 3, now.plusSeconds(60))));
        when(repository.find(any(), eq(true))).thenReturn(Optional.of(transfer(AttachmentTransfer.State.TRANSFERRING, 3, now.plusSeconds(60))));
        assertThatThrownBy(() -> service.receive(access, 10L, source.portableDigest(), "source", new ByteArrayInputStream(bytes)))
                .hasMessage("RELEASE_ATTACHMENT_TRANSFER_IN_PROGRESS");
        verify(storage, never()).write(any(), any(), any());
    }

    @Test
    void discardRejectsNativeReferencesBeforeChangingTheReceipt() {
        var service = service(2L);
        var available = transfer(AttachmentTransfer.State.AVAILABLE, 3, null);
        when(repository.findById(3L, 20L, false)).thenReturn(Optional.of(available));
        when(repository.findById(3L, 20L, true)).thenReturn(Optional.of(available));
        org.mockito.Mockito.doThrow(new IllegalStateException("still referenced")).when(storage).discard(access, available);
        assertThatThrownBy(() -> service.discard(access, 20L, 3)).hasMessage("still referenced");
        verify(repository, never()).discard(any(), any(), any());
        verify(storage, never()).cleanup(any(), any());
    }

    private ReleaseAttachmentService service(Long tenant) {
        when(repository.reception(3L, 10L)).thenReturn(Optional.of(new ReleaseAttachmentRepository.Reception(
                10L, tenant, 7L, "RECEIVED", 2, List.of(artifact), null)));
        var reception = repository.reception(3L, 10L);
        when(repository.lockReception(3L, 10L)).thenReturn(reception);
        return new ReleaseAttachmentService(repository, storage, TransactionOperations.withoutTransaction(),
                Clock.fixed(now, ZoneOffset.UTC), ReleaseAttachmentLimits.defaults());
    }

    private AttachmentTransfer transfer(AttachmentTransfer.State state, long revision, Instant lease) {
        var key = new AttachmentTransfer.Key(3L, 10L, source.portableDigest(), "source", AttachmentTransfer.Purpose.RECEIVED,
                new NativeMetadataOwner(MetadataScope.TENANT, 3L, 2L));
        return new AttachmentTransfer(20L, key, descriptor, 2L, state, revision, lease,
                new TargetFileReference(30L, "TARGET_FILE", 2L, 3L, descriptor), 7L, "metadata-attachment:20", null);
    }
    private static ReleaseAccess access(Long tenant) {
        var context = new SecurityContext(new TenantContext(tenant, "tenant-" + tenant, "ORGANIZATION", "Tenant", 0),
                new AppContext(3L, "saasforge", "SaaSForge", 0), new SecurityActor(PrincipalType.SYS_USER, 7L, "User", "ADMIN"),
                Set.of(), Set.of(ReleaseAttachmentService.RECEIVE_PERMISSION, ReleaseAttachmentService.MANAGE_PERMISSION), List.of(), "receiver").withSessionId(71L);
        var original = new ReleaseAccess(3L, "saasforge", tenant, new ReleaseActor(PrincipalType.SYS_USER, 7L, null), context);
        // This unit fixture authorizes this exact caller and materialization intent; native lease/reception state is checked by the service.
        NativeExecutionFence execution = lock -> {
            assertThat(original.appId()).isEqualTo(3L);
            assertThat(original.operationTenantId()).isEqualTo(tenant);
            assertThat(original.securityContext().sessionId()).isEqualTo(71L);
            assertThat(original.actor()).isEqualTo(new ReleaseActor(PrincipalType.SYS_USER, 7L, null));
            if (!original.securityContext().hasExplicitPermission(ReleaseAttachmentService.MANAGE_PERMISSION))
                throw new IllegalStateException("TEST_MATERIALIZATION_PERMISSION_REVOKED");
        };
        return original.withExecutionFence(execution);
    }
}
