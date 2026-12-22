package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class MybatisAgentPublicationSelectionPort implements AgentPublicationSelectionPort {
    private final AgentPublicationSelectionMapper mapper;
    private final Clock clock;
    public MybatisAgentPublicationSelectionPort(AgentPublicationSelectionMapper mapper, Clock clock) {
        this.mapper=Objects.requireNonNull(mapper); this.clock=Objects.requireNonNull(clock);
    }
    @Override public void lock(NativeInstallationJournal.Key key) {
        transaction(); requireKey(key);
        mapper.lock("native-installation:" + AgentCanonicalJson.canonicalValue(key));
    }
    @Override public boolean authorAbsent(NativeInstallationJournal.Key key, Long parentId) {
        requireKey(key); positive(parentId); return mapper.authorAbsent(key,parentId);
    }
    @Override public void select(SecurityContext original, NativeInstallationJournal.Key key, Long parentId, Long versionId, boolean authorAbsent) {
        lock(key); positive(parentId); if (versionId!=null) positive(versionId);
        if (original==null || original.actor()==null || original.actor().actorType()!=PrincipalType.SYS_USER
                || original.actor().actorId()==null || original.actor().actorId()<=0
                || original.authMethod()!=AuthenticationMethod.BEARER || original.sessionId()==null || original.sessionId()<=0
                || !Objects.equals(original.appId(),key.owner().appId())
                || authorAbsent && versionId!=null
                || !mapper.actualSelection(key,parentId,versionId)
                || mapper.select(key,parentId,versionId,authorAbsent,original.actor().actorId(),clock.instant())!=1) throw rejected();
    }
    @Override public void clearIfSelected(SecurityContext original, NativeInstallationJournal.Key key, Long parentId, Long retiredId) {
        lock(key); positive(parentId); positive(retiredId);
        if (retiredId.equals(mapper.selected(key,parentId))) select(original,key,parentId,null,authorAbsent(key,parentId));
    }
    @Override public void recordPublication(NativeInstallationJournal.Key key, NativeInstallationReference reference, Publication publication) {
        lock(key); Objects.requireNonNull(reference); Objects.requireNonNull(publication);
        if (mapper.recordPublication(key,reference,publication)!=1) throw rejected();
    }
    @Override public boolean qualifiesWithdrawalState(NativeInstallationJournal.Key key, NativeInstallationReference reference, String stateDigest) {
        requireKey(key); Objects.requireNonNull(reference);
        if (stateDigest==null || !stateDigest.matches("[0-9a-f]{64}")) throw rejected();
        return mapper.qualifiesWithdrawalState(key,reference,stateDigest);
    }
    @Override public Optional<Publication> publication(NativeInstallationJournal.Key key, NativeInstallationReference reference, Long versionId) {
        requireKey(key); Objects.requireNonNull(reference); positive(versionId); return Optional.ofNullable(mapper.publication(key,reference,versionId));
    }
    private static void requireKey(NativeInstallationJournal.Key key) {
        Objects.requireNonNull(key);
        if (!Set.of("AGENT_CAPABILITY","AGENT_SKILL_RELEASE","AGENT_RELEASE").contains(key.resourceType())
                || !java.util.Set.of(MetadataScope.APP,MetadataScope.TENANT).contains(key.owner().scope())) throw rejected();
    }
    private static void positive(Long value) { if (value==null || value<=0) throw rejected(); }
    private static void transaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw rejected();
    }
    private static IllegalStateException rejected() { return new IllegalStateException("AGENT_PUBLICATION_SELECTION_REJECTED"); }
}
