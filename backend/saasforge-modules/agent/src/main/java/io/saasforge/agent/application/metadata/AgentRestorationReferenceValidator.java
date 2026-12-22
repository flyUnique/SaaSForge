package io.saasforge.agent.application.metadata;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.port.metadata.AgentActiveVersionReference;
import io.saasforge.agent.port.metadata.AgentPlannedVersionWithdrawal;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.security.SecurityContext;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Qualifies package consumers by native immutable facts and fresh owner authority, never by IDs alone. */
public final class AgentRestorationReferenceValidator {
    private AgentRestorationReferenceValidator() { }
    public static void requireWithdrawable(SecurityContext original, NativeInstallationReference installation,
            List<AgentActiveVersionReference> active, Collection<AgentPlannedVersionWithdrawal> planned,
            NativeInstallationJournal journal, MetadataOwnerAuthorizationPort authority) {
        if (active.size() > 1000 || planned.size() > 1000) throw referenced();
        var exact = new HashMap<AgentActiveVersionReference, AgentPlannedVersionWithdrawal>();
        for (var item : planned) {
            if (!item.installation().installationId().equals(installation.installationId())
                    || item.installation().planRevision() != installation.planRevision()
                    || !Objects.equals(item.consumer().appId(), original.appId())
                    || exact.putIfAbsent(item.consumer(), item) != null) throw referenced();
        }
        for (var consumer : active) {
            var proof = exact.get(consumer);
            if (proof == null) throw referenced();
            String permission = switch (consumer.resourceType()) {
                case "AGENT_CAPABILITY" -> "agent:capability:publish";
                case "AGENT_SKILL_RELEASE" -> "agent:skill:publish";
                case "AGENT_RELEASE" -> "agent:definition:publish";
                default -> throw referenced();
            };
            var key = consumer.key();
            var authorized = authority.requireAllowed(original, key.owner(), permission);
            if (!authorized.owner().equals(key.owner()) || key.owner().scope().equals(MetadataScope.APP) && !authorized.superAdministrator()) throw referenced();
            var fact = journal.findInstallation(key, proof.installation(), consumer.versionId()).orElseThrow(AgentRestorationReferenceValidator::referenced);
            if (!fact.key().equals(key) || !fact.reference().equals(proof.installation()) || !fact.versionId().equals(consumer.versionId())
                    || fact.action() != NativeInstallationJournal.Action.INSTALL || !fact.afterStateDigest().equals(proof.installedState().value())) throw referenced();
        }
    }
    private static IllegalStateException referenced() { return new IllegalStateException("AGENT_NATIVE_RESTORATION_REFERENCED"); }
}
