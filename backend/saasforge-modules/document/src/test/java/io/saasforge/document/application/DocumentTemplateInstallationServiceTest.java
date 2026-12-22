package io.saasforge.document.application;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplateDefinition;
import io.saasforge.document.domain.DocumentTemplateIdentity;
import io.saasforge.document.domain.DocumentTemplateRevision;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.document.port.DocumentInstallationValidator;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.Candidate;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.Evidence;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.Publication;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.RevisionFact;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.State;
import io.saasforge.document.port.DocumentTemplateInstallationRepository.Transition;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeExecutionFence;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DocumentTemplateInstallationServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-08T00:00:00Z");
    private static final String MANAGE = "document:template:manage";
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.APP, 11L, null);
    private final NativeInstallationReference reference = new NativeInstallationReference(901L, 1L, "a".repeat(64));
    private final DocumentTemplateIdentity identity = new DocumentTemplateIdentity("CURRENT_AUTHORITY", "v1");
    private final SecurityContext preparer = caller(11L, 7L, 31L, 71L, Set.of(MANAGE));
    private final SecurityContext administrator = caller(11L, 8L, 32L, 72L, Set.of(MANAGE));
    private final DocumentTemplateInstallationRepository repository = mock(DocumentTemplateInstallationRepository.class);
    private final NativeInstallationJournal journal = mock(NativeInstallationJournal.class);
    private final DocumentInstallationValidator validator = mock(DocumentInstallationValidator.class);
    private final DocumentInstallationPublicationFiles files = mock(DocumentInstallationPublicationFiles.class);
    private final DocumentTemplateContentCodec codec = new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper());
    private final AtomicReference<State> state = new AtomicReference<>();
    private final AtomicReference<Evidence> restorationEvidence = new AtomicReference<>();
    private final TransactionTemplate transactions = new TransactionTemplate(new LocalTransactionManager());
    private DocumentTemplateInstallationService service;
    private Candidate candidate;
    private Evidence installationEvidence;

    @BeforeEach void existingPublishedCandidateKeepsTheOriginalPreparationAudit() {
        var authority = mock(MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(), any(), any())).thenAnswer(call -> {
            SecurityContext context = call.getArgument(0);
            NativeMetadataOwner target = call.getArgument(1);
            String permission = call.getArgument(2);
            if (!context.appId().equals(target.appId()) || !context.hasExplicitPermission(permission))
                throw new IllegalArgumentException("DOCUMENT_OWNER_PERMISSION_DENIED");
            return new MetadataOwnerAuthorizationPort.Authorization(target, null, false);
        });
        var ids = new AtomicLong(500L);
        service = new DocumentTemplateInstallationService(repository, authority, journal, codec, validator, files,
                transactions, Clock.fixed(NOW, ZoneOffset.UTC), ids::incrementAndGet);
        var definition = new DocumentTemplateDefinition(identity, "Current authority", DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.fileAsset(97L, "qualified-source"), "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "b".repeat(64), DocumentTemplateStatus.ACTIVE, Map.of(), List.of());
        var snapshot = codec.encode(definition.withNativeIdentities(11L, 201L, 1L, Map.of()));
        var revision = new DocumentTemplateRevision(301L, 11L, 201L, 1L, snapshot, codec.digest(snapshot), "SYS_USER", 31L, null, NOW);
        var revisions = List.of(new RevisionFact(301L, 1L, revision.digest(), "SYS_USER", 31L, null, NOW));
        var baseline = new State(201L, 1L, 1L, null, null, NOW, MetadataMaintenanceActor.from(preparer), "{}", "[]", revisions, List.of());
        state.set(new State(201L, 2L, 1L, null, 301L, NOW, MetadataMaintenanceActor.from(preparer), "{}", "[]", revisions,
                List.of(new Publication(402L, 301L, 31L, NOW))));
        candidate = new Candidate(11L, 201L, 301L, identity.resourceCode(), reference, 403L, null,
                service.stateDigest(baseline), 31L, 7L, NOW);
        installationEvidence = new Evidence(401L, 11L, 201L, 301L, 301L, "INSTALL", revision.digest(), "b".repeat(64), "c".repeat(64),
                candidate.baselineDigest(), 31L, 7L, NOW, NOW.plusSeconds(600));
        when(repository.candidate(11L, identity, reference)).thenReturn(Optional.of(candidate));
        when(repository.revision(11L, 201L, 301L)).thenReturn(Optional.of(revision));
        when(repository.latestEvidence(11L, 201L, 301L, "INSTALL")).thenReturn(Optional.of(installationEvidence));
        when(repository.evidence(11L, 201L, 401L)).thenReturn(Optional.of(installationEvidence));
        when(repository.inspect(eq(11L), eq(identity), any(Boolean.class))).thenAnswer(call -> state.get());
        var fact = new NativeInstallationJournal.Fact(new NativeInstallationJournal.Key("DOCUMENT_TEMPLATE", owner, identity.resourceCode()),
                reference, 301L, NativeInstallationJournal.Action.INSTALL, "{\"publishedRevisionId\":null}", "{\"publishedRevisionId\":301}",
                service.stateDigest(state.get()));
        when(journal.findInstallation(fact.key(), reference, 301L)).thenReturn(Optional.of(fact));
        when(journal.append(any(), any())).thenReturn(404L);
        doAnswer(call -> {
            var proof = (Evidence) call.getArgument(0);
            restorationEvidence.set(proof);
            when(repository.evidence(11L, 201L, proof.id())).thenReturn(Optional.of(proof));
            return null;
        }).when(repository).appendEvidence(any());
        when(repository.latestEvidence(11L, 201L, 301L, "RESTORE")).thenAnswer(call -> Optional.ofNullable(restorationEvidence.get()));
        doAnswer(call -> {
            State before = call.getArgument(1); Long selected = call.getArgument(2); MetadataMaintenanceActor actor = call.getArgument(3);
            state.set(new State(before.templateId(), before.rowVersionNo() + 1, before.revisionNo(), before.draftRevisionId(), selected,
                    NOW, actor, before.authorJson(), before.mappingsJson(), before.revisions(), before.publications()));
            return null;
        }).when(repository).selectPublication(any(), any(), any(), any(), any());
    }

    @Test void anotherAuthorizedAdministratorCanDescribeAndRestoreWithNewEvidenceAndCurrentActionActor() {
        var prepared = service.describePreparation(administrator, owner, reference, identity);
        assertThat(prepared.evidenceId()).isEqualTo(installationEvidence.id());
        assertThat(service.candidateContent(administrator, prepared).template().id()).isEqualTo(201L);
        NativeExecutionFence fence = lock -> {
            assertThat(administrator.sessionId()).isEqualTo(72L);
            assertThat(administrator.hasExplicitPermission(MANAGE)).isTrue();
        };
        var restoration = service.prepareRestoration(administrator, prepared, fence);
        assertThat(restorationEvidence.get().actorId()).isEqualTo(32L);
        assertThat(restorationEvidence.get().operationTenantId()).isEqualTo(8L);
        assertThat(restorationEvidence.get().operation()).isEqualTo("RESTORE");
        assertThatThrownBy(() -> service.describeRestoration(preparer, prepared)).hasMessage("DOCUMENT_INSTALLATION_CONFLICT");
        transactions.executeWithoutResult(status -> service.restore(administrator, restoration));
        var transition = ArgumentCaptor.forClass(Transition.class);
        verify(repository).appendTransition(transition.capture());
        assertThat(transition.getValue().actorId()).isEqualTo(32L);
        assertThat(transition.getValue().validationId()).isEqualTo(restorationEvidence.get().id());
        assertThat(state.get().publishedRevisionId()).isNull();
        assertThat(state.get().updatedBy().id()).isEqualTo(32L);
        assertThat(candidate.actorId()).isEqualTo(31L);
        assertThat(candidate.operationTenantId()).isEqualTo(7L);
        verifyNoInteractions(validator);
    }

    @Test void historicalPreparationEvidenceMustStillMatchTheExactNativeSource() {
        var changed = new Evidence(installationEvidence.id(), 11L, 201L, 301L, 301L, "INSTALL", installationEvidence.inputDigest(),
                "d".repeat(64), installationEvidence.previewDigest(), installationEvidence.baselineDigest(), 31L, 7L, NOW, NOW.plusSeconds(600));
        when(repository.evidence(11L, 201L, 401L)).thenReturn(Optional.of(changed));
        assertThatThrownBy(() -> service.describePreparation(administrator, owner, reference, identity))
                .hasMessage("DOCUMENT_INSTALLATION_CONFLICT");
        verify(repository, never()).appendEvidence(any());
        verify(repository, never()).appendTransition(any());
    }

    @Test void candidateCannotBeDescribedFromAnotherApp() {
        assertThatThrownBy(() -> service.describePreparation(caller(12L, 8L, 32L, 72L, Set.of(MANAGE)), owner, reference, identity))
                .hasMessage("DOCUMENT_INSTALLATION_CONFLICT");
        verify(repository, never()).candidate(any(), any(), any());
    }

    @Test void currentAdministratorWithoutOwnerPermissionCannotUseHistoricalPreparationFacts() {
        assertThatThrownBy(() -> service.describePreparation(caller(11L, 8L, 32L, 72L, Set.of()), owner, reference, identity))
                .hasMessage("DOCUMENT_OWNER_PERMISSION_DENIED");
        verify(repository, never()).candidate(any(), any(), any());
    }

    private static SecurityContext caller(Long app, Long tenant, Long actor, Long session, Set<String> permissions) {
        return new SecurityContext(new TenantContext(tenant, "tenant-" + tenant, "INTERNAL", "Tenant", 0),
                new AppContext(app, "app-" + app, "App", 0), new SecurityActor(PrincipalType.SYS_USER, actor, "Administrator", "INTERNAL"),
                Set.of(), permissions, List.of(), "document-authority").withSessionId(session);
    }

    private static final class LocalTransactionManager extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) { }
        @Override protected void doCommit(DefaultTransactionStatus status) { }
        @Override protected void doRollback(DefaultTransactionStatus status) { }
    }
}
