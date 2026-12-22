package io.saasforge.app.notification.file;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.AttachmentTransfer;
import io.saasforge.metadatarelease.core.model.TargetFileReference;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.application.email.EmailTemplateStaticResources;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.port.MessageInstallationRepository;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Native publication and immutable material qualification; never grants general File permissions. */
public final class MessageTemplateInstallationFileAuthority {
    public record QualifiedFile(EmailTemplateStaticResources.Resource resource, TargetFileReference file, AttachmentTransfer transfer) { }
    private final InstallationMaterialRepository materials;
    private final ReleaseAttachmentRepository transfers;
    private final MessageInstallationRepository publications;
    private final NotificationRepository templates;
    private final MetadataOwnerAuthorizationPort owners;
    private final EmailTemplateConfigurationParser email;
    public MessageTemplateInstallationFileAuthority(InstallationMaterialRepository materials, ReleaseAttachmentRepository transfers,
            MessageInstallationRepository publications, NotificationRepository templates, MetadataOwnerAuthorizationPort owners, EmailTemplateConfigurationParser email) {
        this.materials = Objects.requireNonNull(materials); this.transfers = Objects.requireNonNull(transfers);
        this.publications = Objects.requireNonNull(publications); this.templates = Objects.requireNonNull(templates);
        this.owners = Objects.requireNonNull(owners); this.email = Objects.requireNonNull(email);
    }
    public void validate(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, MessageTemplateDefinition definition) {
        resolve(original, owner, reference, definition);
    }
    public List<QualifiedFile> resolve(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, MessageTemplateDefinition definition) {
        requireOwner(original, owner);
        var resources = EmailTemplateStaticResources.collect(email.parse(definition.configPayload(), definition.variablesSchema()));
        if (resources.isEmpty()) return List.of();
        var scope = new InstallationMaterialRepository.Scope(original.appId(), original.tenantId(), reference.installationId(), reference.planRevision());
        var material = materials.findByNativeReference(scope, reference).orElseThrow(MessageTemplateInstallationFileAuthority::denied);
        if (!material.owner().equals(owner) || !material.nativeReference().equals(reference)
                || !InstallationMaterialRepository.Scope.of(material).equals(scope)
                || !material.artifact().ref().key().resourceType().equals("MESSAGE_TEMPLATE")
                || !material.artifact().ref().key().resourceCode().equals(definition.templateCode()) || material.files().size() != resources.size()) throw denied();
        var expected = new HashSet<>(resources); var actual = new HashSet<EmailTemplateStaticResources.Resource>();
        var result = new ArrayList<QualifiedFile>();
        for (var entry : material.files().entrySet()) {
            var file = entry.getValue();
            String role;
            try { role = EmailTemplateStaticResources.role(file.descriptor().purpose()); } catch (IllegalArgumentException invalid) { throw denied(); }
            var resource = new EmailTemplateStaticResources.Resource(role, file.fileCode());
            if (!expected.contains(resource) || !actual.add(resource) || !file.sourceAppId().equals(original.appId())) throw denied();
            var key = new AttachmentTransfer.Key(original.appId(), reference.installationId(), material.artifact().ref().portableDigest(), entry.getKey(),
                    AttachmentTransfer.Purpose.MATERIALIZED, owner);
            var transfer = transfers.find(key, TransactionSynchronizationManager.isActualTransactionActive()
                    && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()).orElseThrow(MessageTemplateInstallationFileAuthority::denied);
            if (!transfer.key().equals(key) || transfer.state() != AttachmentTransfer.State.AVAILABLE || !file.equals(transfer.file())) throw denied();
            result.add(new QualifiedFile(resource, file, transfer));
        }
        if (!actual.equals(expected)) throw denied();
        return List.copyOf(result);
    }
    public void requirePublication(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, MessageTemplate published) {
        requireOwner(original, owner);
        if (!published.appId().equals(owner.appId()) || !Objects.equals(published.tenantId(), owner.tenantId())
                || published.status() != MessageTemplateStatus.PUBLISHED || published.versionNo() != 0 || published.publishedAt() == null
                || !Objects.equals(published.publishedBy(), original.actor().actorId())) throw denied();
        var fact = publications.templatePublication(owner, published.templateCode(), published.id(), reference).orElseThrow(MessageTemplateInstallationFileAuthority::denied);
        if (!fact.owner().equals(owner) || !fact.preparation().equals(reference) || !fact.publishedId().equals(published.id())
                || !fact.actorId().equals(original.actor().actorId()) || !fact.entryAppId().equals(original.appId())
                || !fact.entryTenantId().equals(original.tenantId()) || !fact.at().equals(published.publishedAt())) throw denied();
        var nativeRow = templates.findExactTemplate(owner.appId(), owner.tenantId(), published.templateCode(), published.id()).orElseThrow(MessageTemplateInstallationFileAuthority::denied);
        if (!nativeRow.equals(published)) throw denied();
    }
    private void requireOwner(SecurityContext original, NativeMetadataOwner owner) {
        if (original == null || owner == null || original.actor().actorType() != PrincipalType.SYS_USER || original.authMethod() != AuthenticationMethod.BEARER
                || !Objects.equals(original.appId(), owner.appId()) || owner.scope().equals(MetadataScope.GLOBAL)) throw denied();
        var allowed = owners.requireAllowed(original, owner, "notification:message:manage");
        if (allowed == null || !allowed.owner().equals(owner)) throw denied();
    }
    private static FileAccessDeniedException denied() { return new FileAccessDeniedException("Exact native template publication material unavailable"); }
}
