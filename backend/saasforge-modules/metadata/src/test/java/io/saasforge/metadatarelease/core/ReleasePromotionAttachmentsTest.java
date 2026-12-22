package io.saasforge.metadatarelease.core;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.ReleaseTargetRegistrationPort;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import io.saasforge.metadatarelease.port.ReleaseTransportPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReleasePromotionAttachmentsTest {
    private final byte[] bytes = {1, 2, 3};
    private final PortableAttachment attachment = new PortableAttachment("source", "STATIC_ATTACHMENT", "source.pdf",
            "application/pdf", bytes.length, Sha256Digests.bytes(bytes));
    private final ArtifactRef ref = new ArtifactRef(new ArtifactKey("MESSAGE_TEMPLATE", "TENANT", "app-a", "tenant-a", "message"),
            "source", "7", "a".repeat(64));
    private final ReleaseBundle bundle = new ReleaseBundle(2, "b".repeat(64), List.of(ref), List.of(new PortableArtifact(ref, 1,
            "{}", List.of(), List.of(), List.of(), List.of(attachment))), "c".repeat(64));
    private final ReleaseBundleService bundles = mock(ReleaseBundleService.class);
    private final ReleaseInstallationRepository installations = mock(ReleaseInstallationRepository.class);
    private final ReleasePromotionRepository repository = mock(ReleasePromotionRepository.class);
    private final ReleaseTransportPort transport = mock(ReleaseTransportPort.class);
    private final TransactionOperations transactions = mock(TransactionOperations.class);
    private final AtomicBoolean inTransaction = new AtomicBoolean();
    private final ReleaseAccess access = access();
    private final ReleaseTransportPort.Receipt receipt = new ReleaseTransportPort.Receipt("target", 9007199254740993L,
            InstallationState.RECEIVED, new ReleaseTransportPort.ReceiptProof("app-a", "retry", bundle.bundleDigest()));
    private final ReleasePromotionService service = new ReleasePromotionService(bundles, installations, repository,
            transport, transactions, "source", mock(ReleaseTargetRegistrationPort.class));

    @Test
    void savesStableManifestReceiptBeforeAttachmentIoAndRetriesMissingFiles() {
        configure(null);
        when(transport.push(any(ReleaseTransportPort.Execution.class), eq(bundle), eq("retry"))).thenReturn(receipt);
        when(transport.pushAttachment(any(ReleaseTransportPort.Execution.class), eq(receipt.installationId()), eq(ref), eq(attachment), any(), eq(1024)))
                .thenAnswer(call -> {
                    assertThat(inTransaction).isFalse();
                    assertThat(call.<java.io.InputStream>getArgument(4).readAllBytes()).containsExactly(bytes);
                    throw new IllegalStateException("interrupted");
                });

        assertThatThrownBy(() -> service.push(access, 81L, 91L, "retry")).hasMessage("interrupted");
        var order = inOrder(repository, transport);
        order.verify(transport).push(any(ReleaseTransportPort.Execution.class), eq(bundle), eq("retry"));
        order.verify(repository).recordPromotionReceipt(access, 51L, receipt);
        order.verify(transport).pushAttachment(any(ReleaseTransportPort.Execution.class), eq(receipt.installationId()), eq(ref), eq(attachment), any(), eq(1024));

        configure(receipt.installationId());
        when(transport.lookup(any(ReleaseTransportPort.Execution.class), eq("retry"))).thenReturn(receipt);
        doReturn(new ReleaseTransportPort.AttachmentReceipt(ref.portableDigest(), attachment.logicalKey(),
                attachment.checksumSha256(), 9007199254740995L, "target-file", "AVAILABLE"))
                .when(transport).pushAttachment(any(ReleaseTransportPort.Execution.class), eq(receipt.installationId()), eq(ref), eq(attachment), any(), eq(1024));
        assertThat(service.push(access, 81L, 91L, "retry")).isEqualTo(receipt);
    }

    @Test
    void repeatPushReauthorizesSourceAndRejectsChangedTargetInstallation() {
        configure(receipt.installationId());
        when(transport.lookup(any(ReleaseTransportPort.Execution.class), eq("retry"))).thenReturn(receipt);
        doThrow(new IllegalArgumentException("SOURCE_UNBOUND"))
                .when(bundles).openSourceAttachment(access, bundle.artifacts().getFirst(), attachment);
        assertThatThrownBy(() -> service.push(access, 81L, 91L, "retry")).hasMessage("SOURCE_UNBOUND");
        verify(transport, never()).pushAttachment(any(), any(), any(), any(), any(), anyInt());
        when(transport.lookup(any(ReleaseTransportPort.Execution.class), eq("retry"))).thenReturn(new ReleaseTransportPort.Receipt("target", 77L, InstallationState.RECEIVED, receipt.proof()));
        assertThatThrownBy(() -> service.push(access, 81L, 91L, "retry"))
                .hasMessage("METADATA_RELEASE_TARGET_INSTALLATION_MISMATCH");
    }

    private void configure(Long targetInstallationId) {
        when(repository.findTarget(11L, 91L)).thenReturn(Optional.of(new ReleasePromotionRepository.TargetRecord(91L, 11L,
                "target", "target", "app-a", URI.create("https://target.example.test"), "ACTIVE", 0)));
        when(installations.loadBundle(11L, 81L)).thenReturn(bundle);
        when(repository.preparePromotion(access, 91L, 81L, "retry", "target"))
                .thenReturn(new ReleasePromotionRepository.PromotionRecord(51L, 11L, 91L, 81L, "retry", "target",
                        targetInstallationId, "RECEIVED", 0));
        doAnswer(call -> {
            inTransaction.set(true);
            try { return call.<TransactionCallback<?>>getArgument(0).doInTransaction(mock(TransactionStatus.class)); }
            finally { inTransaction.set(false); }
        }).when(transactions).execute(any());
        doAnswer(call -> {
            inTransaction.set(true);
            try { call.<java.util.function.Consumer<TransactionStatus>>getArgument(0).accept(mock(TransactionStatus.class)); }
            finally { inTransaction.set(false); }
            return null;
        }).when(transactions).executeWithoutResult(any());
        when(bundles.openSourceAttachment(access, bundle.artifacts().getFirst(), attachment))
                .thenAnswer(call -> new ByteArrayInputStream(bytes));
        when(bundles.attachmentMaxBytes(bundle.artifacts().getFirst())).thenReturn(1024);
    }

    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(7L, "tenant-a", "INTERNAL", "Tenant", 1L),
                new AppContext(11L, "app-a", "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "User", "INTERNAL"),
                Set.of(), Set.of(ReleasePromotionService.BUNDLE_PUSH), List.of(), "trace");
        return new ReleaseAccess(11L, "app-a", 7L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
