package io.saasforge.messaging.core;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.service.MessagingConfigurationAccess;
import io.saasforge.messaging.core.config.service.MessagingConfigurationErrors;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.SystemMessageTargetCatalog;
import io.saasforge.security.ExecutionScope;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;

public class MessagingTargetResolver {
    private final MessagingConnectionRepository connections;
    private final MessagingBindingRepository bindings;
    private final SystemMessageTargetCatalog systemTargets;

    public MessagingTargetResolver(MessagingConnectionRepository connections, MessagingBindingRepository bindings) {
        this(connections,bindings,(context,owner,channel,connection) -> { throw MessagingConfigurationErrors.forbidden(); });
    }
    public MessagingTargetResolver(MessagingConnectionRepository connections, MessagingBindingRepository bindings, SystemMessageTargetCatalog systemTargets) {
        this.connections=Objects.requireNonNull(connections);
        this.bindings=Objects.requireNonNull(bindings);
        this.systemTargets=Objects.requireNonNull(systemTargets);
    }

    @Transactional
    public ResolvedMessageTarget resolve(MessagePublishCommand command, MessageTargetSelector selector) {
        return resolveCurrent(command, selector, true);
    }

    /** Inspection is not admission: writes revalidate under the target locks before retaining a reference. */
    @Transactional(readOnly = true)
    public ResolvedMessageTarget inspectNamed(MessagePublishCommand command, String code, io.saasforge.security.SecurityContext authority) {
        return resolveCurrent(command, MessageTargetSelector.named(code, authority), false);
    }

    private ResolvedMessageTarget resolveCurrent(MessagePublishCommand command, MessageTargetSelector selector, boolean lock) {
        Objects.requireNonNull(command,"command required");
        Objects.requireNonNull(selector,"target selector required");
        if (selector instanceof MessageTargetSelector.AdmittedTarget admitted) {
            var restored=restore(command.executionScope(),command.tenantId(),command.sourceAppId(),admitted.reference());
            if (!restored.channel().channelCode().equals(command.channelCode())) throw MessagingConfigurationErrors.forbidden();
            return restored;
        }
        MetadataOwner owner=command.executionScope()==ExecutionScope.APP?MetadataOwner.app(command.sourceAppId()):MetadataOwner.global();
        if (selector instanceof MessageTargetSelector.SystemGlobalTarget) owner=MetadataOwner.global();
        // The same channel lock is used by default changes, before connection -> binding root locks.
        if (lock) bindings.lockDefaultChannel(owner,command.channelCode());
        MessagingBinding root;
        if (selector instanceof MessageTargetSelector.NamedTarget named) {
            var authority=named.authority();
            MessagingConfigurationAccess.require(authority,owner,"binding","use");
            if (!authority.tenantId().equals(command.tenantId())) throw MessagingConfigurationErrors.forbidden();
            root=bindings.findByCode(owner,named.code()).orElseThrow(MessagingConfigurationErrors::unavailable);
        } else if (selector instanceof MessageTargetSelector.ConfiguredTarget configured) {
            if (command.executionScope() != ExecutionScope.APP) throw MessagingConfigurationErrors.forbidden();
            configured.authority().requireUse(command, configured.code());
            root = bindings.findByCode(owner, configured.code()).orElseThrow(MessagingConfigurationErrors::unavailable);
        } else if (selector instanceof MessageTargetSelector.SystemGlobalTarget global) {
            root=bindings.findByCode(owner,global.code()).orElseThrow(MessagingConfigurationErrors::unavailable);
        } else {
            root=bindings.findDefault(owner,command.channelCode()).orElseThrow(MessagingConfigurationErrors::unavailable);
        }
        if (root.status()!=MessagingConfigurationStatus.ACTIVE || !root.channelCode().equals(command.channelCode())) {
            throw MessagingConfigurationErrors.unavailable();
        }
        var revision=bindings.findRevision(owner,root.activeRevisionId()).filter(value -> value.bindingId().equals(root.id()))
                .orElseThrow(MessagingConfigurationErrors::unavailable);
        var reference=new MessageTargetReference(owner,revision.id(),revision.connectionId(),revision.connection().revisionId());
        var target=restore(command.executionScope(),command.tenantId(),command.sourceAppId(),reference,lock);
        var current=bindings.find(owner,root.id()).orElseThrow(MessagingConfigurationErrors::unavailable);
        if (!reference.bindingRevisionId().equals(current.activeRevisionId())) throw MessagingConfigurationErrors.conflict();
        return target;
    }

    @Transactional
    public ResolvedMessageTarget restore(ExecutionScope scope, Long tenantId, Long sourceAppId, MessageTargetReference reference) {
        return restore(scope, tenantId, sourceAppId, reference, true);
    }

    private ResolvedMessageTarget restore(ExecutionScope scope, Long tenantId, Long sourceAppId, MessageTargetReference reference, boolean lock) {
        Objects.requireNonNull(scope,"execution scope required").validate(tenantId,sourceAppId);
        if (reference==null) throw MessagingConfigurationErrors.unavailable();
        var owner=reference.bindingOwner();
        if ((scope==ExecutionScope.PLATFORM && owner.scope()!=MetadataScope.GLOBAL)
                || (owner.scope()==MetadataScope.APP && !owner.appId().equals(sourceAppId))) throw MessagingConfigurationErrors.forbidden();
        var selected=load(reference,lock);
        if (!selected.connection().owner().equals(owner)) {
            systemTargets.requireGlobalConnectionExecution(scope,tenantId,sourceAppId,selected.root().channelCode(),selected.connectionRoot());
        }
        if (scope==ExecutionScope.APP && owner.scope()==MetadataScope.GLOBAL) systemTargets.requireGlobalBindingExecution(tenantId,sourceAppId,selected.root());
        return selected.target();
    }
    /** PLATFORM metadata resolution for subscription startup, without inventing any message execution context. */
    @Transactional
    public ResolvedMessageTarget configurationTarget(MessagingNodeIdentity node,MetadataOwner owner,Long bindingRevisionId) {
        Objects.requireNonNull(node,"registered platform node required");
        io.saasforge.messaging.core.config.MessagingConfigValues.owner(owner);
        var binding=bindings.findRevision(owner,bindingRevisionId).orElseThrow(MessagingConfigurationErrors::unavailable);
        var reference=new MessageTargetReference(owner,binding.id(),binding.connectionId(),binding.connection().revisionId());
        var selected=load(reference);
        if (!selected.connection().owner().equals(owner)) {
            systemTargets.requireGlobalConnectionSubscription(node,owner,selected.root().channelCode(),selected.connectionRoot());
        }
        return selected.target();
    }

    private ConfigurationTarget load(MessageTargetReference reference) { return load(reference, true); }

    private ConfigurationTarget load(MessageTargetReference reference, boolean lock) {
        var owner=reference.bindingOwner();
        var revision=bindings.findRevision(owner,reference.bindingRevisionId()).orElseThrow(MessagingConfigurationErrors::unavailable);
        if (!revision.connectionId().equals(reference.connectionId()) || !revision.connection().revisionId().equals(reference.connectionRevisionId())) {
            throw MessagingConfigurationErrors.forbidden();
        }
        var connection=connections.findRevision(revision.connection().owner(),reference.connectionRevisionId())
                .filter(value -> value.connectionId().equals(reference.connectionId())).orElseThrow(MessagingConfigurationErrors::unavailable);
        var connectionRoot=(lock?connections.lock(connection.owner(),connection.connectionId()):connections.find(connection.owner(),connection.connectionId())).orElseThrow(MessagingConfigurationErrors::unavailable);
        var root=(lock?bindings.lock(owner,revision.bindingId()):bindings.find(owner,revision.bindingId())).orElseThrow(MessagingConfigurationErrors::unavailable);
        if (root.status()!=MessagingConfigurationStatus.ACTIVE || connectionRoot.status()!=MessagingConfigurationStatus.ACTIVE
                || (!revision.id().equals(root.activeRevisionId()) && !bindings.wasActivated(owner,root.id(),revision.id()))
                || (!connection.id().equals(connectionRoot.activeRevisionId()) && !connections.wasActivated(connection.owner(),connectionRoot.id(),connection.id()))) {
            throw MessagingConfigurationErrors.unavailable();
        }
        if (revision.brokerType()!=connection.settings().brokerType()) throw MessagingConfigurationErrors.unavailable();
        if (!connection.owner().equals(owner) && connection.owner().scope()!=MetadataScope.GLOBAL) throw MessagingConfigurationErrors.forbidden();
        var resolved=new ResolvedMessageTarget(reference,new MessageChannel(root.channelCode(),revision.brokerType(),revision.publishMode(),
                new MessageDestination(revision.destination().transportValues())),connection.owner(),connection.settings());
        return new ConfigurationTarget(root,connectionRoot,connection,resolved);
    }
    private record ConfigurationTarget(MessagingBinding root,io.saasforge.messaging.core.config.MessagingConnection connectionRoot,
            io.saasforge.messaging.core.config.MessagingConnectionRevision connection,ResolvedMessageTarget target) { }

}
