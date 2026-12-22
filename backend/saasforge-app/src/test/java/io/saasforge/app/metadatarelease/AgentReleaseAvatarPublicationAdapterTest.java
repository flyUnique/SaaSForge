package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.port.metadata.AgentDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentReleasePublicationFilePort;
import io.saasforge.app.agent.file.AgentReleaseAvatarPublicationAdapter;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentReleaseAvatarPublicationAdapterTest {
    private final AgentDefinitionRepository definitions = mock(AgentDefinitionRepository.class);
    private final AgentReleaseRepository releases = mock(AgentReleaseRepository.class);
    private final AgentPublicationSelectionPort selections = mock(AgentPublicationSelectionPort.class);
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final ReleaseAttachmentRepository transfers = mock(ReleaseAttachmentRepository.class);
    private final FileApplicationService files = mock(FileApplicationService.class);
    private final MetadataOwnerAuthorizationPort authority = mock(MetadataOwnerAuthorizationPort.class);
    private final NativeInstallationJournal journal = mock(NativeInstallationJournal.class);
    private final AgentReleaseInstallationService service = mock(AgentReleaseInstallationService.class);
    private final AgentReleaseAvatarPublicationAdapter adapter = new AgentReleaseAvatarPublicationAdapter(
            definitions, releases, selections, materials, transfers, files, authority, journal, () -> service);

    private static AgentReleasePublicationFilePort.Request request(NativeMetadataOwner owner) {
        return new AgentReleasePublicationFilePort.Request(owner, new NativeInstallationReference(901L, 1, "a".repeat(64)),
                "test_release", AgentReleaseOwnedApplicationPostgresTest.content(), AgentReleasePublicationFilePort.Operation.INSTALL);
    }
    @Test void avatarFreeAdmissionIsExplicitAndKeepsBothAppOwnersWithoutStorageCalls() {
        String previous = null;
        for (long appId : new long[] {1L, 2L}) {
            var original = AgentReleaseTargetResourceAdapterTest.context(appId); var owner = new NativeMetadataOwner(MetadataScope.APP, appId, null);
            when(authority.requireAllowed(original, owner, "agent:definition:manage")).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, null, false));
            var proof = adapter.inspect(original, request(owner));
            assertThat(proof).matches("[0-9a-f]{64}").isEqualTo(adapter.lock(original, request(owner)));
            if (previous != null) assertThat(proof).isNotEqualTo(previous);
            previous = proof;
        }
        verifyNoInteractions(definitions, releases, selections, materials, transfers, files, journal, service);
    }
    @Test void wrongAppAndRevokedOwnerPermissionAreRejectedBeforeFileDiscovery() {
        var original = AgentReleaseTargetResourceAdapterTest.context(1L); var owner = new NativeMetadataOwner(MetadataScope.APP, 1L, null);
        assertThatThrownBy(() -> adapter.inspect(original, request(new NativeMetadataOwner(MetadataScope.APP, 2L, null))))
                .isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        when(authority.requireAllowed(original, owner, "agent:definition:manage")).thenThrow(new IllegalArgumentException("REVOKED"));
        assertThatThrownBy(() -> adapter.lock(original, request(owner))).hasMessage("REVOKED");
        verifyNoInteractions(definitions, releases, selections, materials, transfers, files, journal, service);
    }
    @Test void inspectionCannotReadObjectsInsideATransactionAndBindingRequiresAWriteTransaction() {
        var original = AgentReleaseTargetResourceAdapterTest.context(1L); var request = request(new NativeMetadataOwner(MetadataScope.APP, 1L, null));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { assertThatThrownBy(() -> adapter.inspect(original, request)).isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class); }
        finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        assertThatThrownBy(() -> adapter.bindPublished(original, request, null)).isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        verifyNoInteractions(authority, definitions, releases, selections, materials, transfers, files, journal, service);
    }
}
