package io.saasforge.agent.support;

import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Controlled native port for owning-service lifecycle tests; database behavior is covered by PostgreSQL tests. */
public final class TestAgentPublicationSelectionPort implements AgentPublicationSelectionPort {
    private record Selection(Long parentId, Long selectedId, boolean authorAbsent) { }
    private record Reference(NativeInstallationJournal.Key key, NativeInstallationReference reference, Long versionId) { }
    private final Map<NativeInstallationJournal.Key, Selection> selections = new LinkedHashMap<>();
    private final Map<Reference, Publication> publications = new LinkedHashMap<>();
    @Override public void lock(NativeInstallationJournal.Key key) { }
    @Override public boolean authorAbsent(NativeInstallationJournal.Key key, Long parentId) {
        var selected = selections.get(key); return selected != null && selected.parentId().equals(parentId) && selected.authorAbsent();
    }
    @Override public void select(SecurityContext original, NativeInstallationJournal.Key key, Long parentId, Long versionId, boolean authorAbsent) {
        selections.put(key, new Selection(parentId, versionId, authorAbsent));
    }
    @Override public void clearIfSelected(SecurityContext original, NativeInstallationJournal.Key key, Long parentId, Long retiredId) {
        if (retiredId.equals(selectedId(key))) select(original,key,parentId,null,authorAbsent(key,parentId));
    }
    @Override public void recordPublication(NativeInstallationJournal.Key key, NativeInstallationReference reference, Publication publication) {
        if (publications.putIfAbsent(new Reference(key,reference,publication.versionId()),publication) != null) throw new IllegalStateException("DUPLICATE_PUBLICATION");
    }
    @Override public boolean qualifiesWithdrawalState(NativeInstallationJournal.Key key, NativeInstallationReference reference, String stateDigest) { return false; }
    @Override public Optional<Publication> publication(NativeInstallationJournal.Key key, NativeInstallationReference reference, Long versionId) {
        return Optional.ofNullable(publications.get(new Reference(key,reference,versionId)));
    }
    public Long selectedId(NativeInstallationJournal.Key key) {
        var selected = selections.get(key); return selected == null ? null : selected.selectedId();
    }
}
