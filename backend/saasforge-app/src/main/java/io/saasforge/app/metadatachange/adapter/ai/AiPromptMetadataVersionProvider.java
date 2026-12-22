package io.saasforge.app.metadatachange.adapter.ai;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.resourceId;

public final class AiPromptMetadataVersionProvider implements MetadataVersionProvider {
    private final AiPromptTemplateRepository templates;
    private final AiUseCaseRepository useCases;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public AiPromptMetadataVersionProvider(AiPromptTemplateRepository templates, AiUseCaseRepository useCases, MetadataSnapshotCodec codec) {
        this.templates = templates;
        this.useCases = useCases;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_ALIAS, java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT), "PROMPT_ALIAS_AND_PINNED_VERSION", false, false, "PROMPT_ALIAS_IS_NATIVE_AUTHORITY", null);
    }
    @Override public String resourceType() { return "AI_PROMPT"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "ai:use-case:read");
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = templates.findExactById(identity.appId(), identity.tenantId(), identity.resourceKey(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = templates.pageExact(identity.appId(), identity.tenantId(), identity.resourceKey(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(), templates.countExact(identity.appId(), identity.tenantId(), identity.resourceKey()));
    }
    private AiUseCase parent(MetadataIdentity identity) {
        var parent = useCases.findByScope(identity.appId(), identity.tenantId(), identity.resourceKey()).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!identity.appId().equals(parent.appId()) || !Objects.equals(identity.tenantId(), parent.tenantId()) || !identity.resourceKey().equals(parent.useCaseCode())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, AiUseCase parent, AiPromptTemplate row) {
        var version = row;
        if (!identity.appId().equals(version.appId()) || !Objects.equals(identity.tenantId(), version.tenantId())
                || !identity.resourceKey().equals(version.useCaseCode())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("systemPromptTemplate", version.systemPromptTemplate());
        fields.put("userPromptTemplate", version.userPromptTemplate());
        fields.put("variableSchemaJson", codec.jsonValue(version.variableSchemaJson()));
        fields.put("outputJsonSchema", codec.jsonValue(version.outputJsonSchema()));
        fields.put("temperature", version.temperature());
        fields.put("maxOutputTokens", version.maxOutputTokens());
        return support.revision(identity, version.id(), version.templateVersion(), version.updatedBy(), version.updatedAt(),
                version.status().name(), parent.enabled() && version.isActive() && parent.activeTemplateVersion() == version.templateVersion(),
                version.id() + ":" + version.versionNo() + ":" + support.snapshot(1, fields).digest(), 1, fields);
    }
}
