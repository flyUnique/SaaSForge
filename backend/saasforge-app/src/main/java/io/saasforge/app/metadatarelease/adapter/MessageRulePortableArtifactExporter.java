package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.application.release.MessageRuleCapabilityCatalog;
import io.saasforge.notification.application.release.MessageRulePortableContent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Source publication is genuine; selected template dependencies are exported through their own native authority. */
public final class MessageRulePortableArtifactExporter {
    private final MessageEventRuleInstallationService rules;
    private final MessageTemplateInstallationService templates;
    private final MessageTemplatePortableArtifactExporter templateExporter;
    private final OwnedMetadataSourceOwnerResolver owners;
    private final MessageRulePortableContent codec;
    private final MessageRuleCapabilityCatalog capabilities;
    private final PortableArtifactJson json;
    public MessageRulePortableArtifactExporter(MessageEventRuleInstallationService rules, MessageTemplateInstallationService templates,
            MessageTemplatePortableArtifactExporter templateExporter, IamAuthenticationService authentication, MessageRulePortableContent codec,
            MessageRuleCapabilityCatalog capabilities, PortableArtifactJson json) {
        this.rules = Objects.requireNonNull(rules); this.templates = Objects.requireNonNull(templates); this.templateExporter = Objects.requireNonNull(templateExporter);
        this.owners = new OwnedMetadataSourceOwnerResolver(authentication); this.codec = Objects.requireNonNull(codec); this.capabilities = Objects.requireNonNull(capabilities); this.json = Objects.requireNonNull(json);
    }
    public PortableArtifact export(ReleaseAccess original, ExportRequest request) {
        requireType(request.key()); var owner = owners.resolve(original, request.key());
        var source = rules.export(original.securityContext(), owner, request.key().resourceCode(), request.localVersionId());
        rules.validateSource(original.securityContext(), owner, source);
        var content = codec.export(source.content()).content();
        var dependencies = new LinkedHashMap<String, ArtifactRef>();
        for (var dependency : content.templates()) {
            var selected = templates.exportSelected(original.securityContext(), owner, dependency.sourceCode(), dependency.channel()).template();
            var key = new ArtifactKey("MESSAGE_TEMPLATE", selected.tenantId() == null ? "APP" : "TENANT", original.appCode(),
                    selected.tenantId() == null ? null : request.key().tenantCode(), selected.templateCode());
            var artifact = templateExporter.export(original, new ExportRequest(key, selected.id(), request.originDomain()));
            dependencies.put(dependency.logicalKey(), artifact.ref());
        }
        var payload = new MessageRuleReleaseContent(content, source.enabled(), dependencies);
        String version = Long.toString(source.revision().versionNo());
        var requirements = requirements(request.key(), request.originDomain(), version, content);
        var nativeCapabilities = capabilities.require(source.content().triggerKey(), content);
        var refs = dependencies.values().stream().distinct().sorted(Comparator.comparing(json::canonicalJson)).toList();
        String serialized = json.canonicalJson(payload);
        var digest = json.artifactDigest(request.key(), request.originDomain(), version, 1, serialized, refs, requirements, nativeCapabilities, List.of());
        return new PortableArtifact(new ArtifactRef(request.key(), request.originDomain(), version, digest), 1, serialized, refs, requirements, nativeCapabilities, List.of());
    }
    public PortableArtifact exportDependency(ReleaseAccess original, ArtifactRef reference) {
        requireType(reference.key());
        final long version;
        try { if (!reference.version().matches("[1-9][0-9]{0,18}")) throw changed(); version = Long.parseLong(reference.version()); }
        catch (NumberFormatException failure) { throw changed(); }
        var source = rules.exportVersion(original.securityContext(), owners.resolve(original, reference.key()), reference.key().resourceCode(), version);
        var artifact = export(original, new ExportRequest(reference.key(), source.revision().id(), reference.originDomain()));
        if (!artifact.ref().equals(reference)) throw changed();
        return artifact;
    }
    public static List<EnvironmentRequirement> requirements(ArtifactKey key, String origin, String version, MessageRulePortableContent.Portable content) {
        var json = new PortableArtifactJson(); var requirements = new ArrayList<EnvironmentRequirement>();
        for (var reference : content.references()) {
            String contract = json.canonicalJson(Map.of("schemaVersion", 1, "namespace", reference.namespace(), "schemaDigest", json.digest(reference.contractJson())));
            requirements.add(new EnvironmentRequirement(bindingKey(key, origin, version, reference.logicalKey()), "BUSINESS_REFERENCE", contract, json.digest(contract)));
        }
        if (key.metadataScope().equals("TENANT")) requirements.add(InstallationOwnerResolver.tenantRequirement(key));
        return requirements.stream().sorted(Comparator.comparing(EnvironmentRequirement::logicalKey)).toList();
    }
    public static String bindingKey(ArtifactRef source, String localKey) { return bindingKey(source.key(), source.originDomain(), source.version(), localKey); }
    private static String bindingKey(ArtifactKey key, String origin, String version, String localKey) {
        if (!key.resourceType().equals("MESSAGE_EVENT_RULE") || origin == null || origin.isBlank() || version == null || !version.matches("[1-9][0-9]{0,18}")) throw changed();
        return io.saasforge.metadatarelease.core.ArtifactBindingKeys.logicalKey(key, origin, version, localKey);
    }
    private static void requireType(ArtifactKey key) { if (!key.resourceType().equals("MESSAGE_EVENT_RULE") || key.metadataScope().equals("GLOBAL")) throw changed(); }
    private static IllegalArgumentException changed() { return new IllegalArgumentException("MESSAGE_RULE_RELEASE_SOURCE_CHANGED"); }
}
