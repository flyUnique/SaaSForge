package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.release.ExchangeInstallationService;
import io.saasforge.dataexchange.application.release.ExchangePortableContent;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataSelection;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Complete owned export and dependency closure; original caller and source tenant provenance remain distinct. */
public final class ExchangePortableArtifactExporter {
    public static final int SCHEMA_VERSION = 1;
    private final ExchangeInstallationService service;
    private final PortableArtifactJson json;
    private final OwnedMetadataSourceOwnerResolver owners;

    public ExchangePortableArtifactExporter(ExchangeInstallationService service, PortableArtifactJson json,
            IamAuthenticationService authentication) {
        this.service = Objects.requireNonNull(service);
        this.json = Objects.requireNonNull(json);
        this.owners = new OwnedMetadataSourceOwnerResolver(authentication);
    }

    public PortableArtifact export(ReleaseAccess original, ExportRequest request) {
        var selection = new NativeMetadataSelection(sourceOwner(original, request.key()), request.key().resourceCode(), request.localVersionId());
        return artifact(original, request.key(), request.originDomain(), selection);
    }

    public PortableArtifact exportIdentity(ReleaseAccess original, ArtifactKey key, String originDomain, int ordinal) {
        var selection = service.resolveExactRevision(original.securityContext(), sourceOwner(original, key), type(key.resourceType()),
                key.resourceCode(), ordinal);
        return artifact(original, key, originDomain, selection);
    }

    public PortableArtifact exportDependency(ReleaseAccess original, ArtifactRef reference) {
        int ordinal = positiveOrdinal(reference.version());
        var result = exportIdentity(original, reference.key(), reference.originDomain(), ordinal);
        if (!result.ref().equals(reference)) throw new IllegalStateException("EXCHANGE_RELEASE_SOURCE_CHANGED");
        return result;
    }

    public ExchangeInstallationService.SourceWorkbook sourceWorkbook(ReleaseAccess original, ArtifactRef source) {
        if (type(source.key().resourceType()) != ExchangeResourceType.TEMPLATE) throw new IllegalArgumentException("EXCHANGE_RELEASE_SOURCE_TYPE_INVALID");
        exportDependency(original, source);
        var selection = service.resolveExactRevision(original.securityContext(), sourceOwner(original, source.key()), ExchangeResourceType.TEMPLATE,
                source.key().resourceCode(), positiveOrdinal(source.version()));
        return service.exportWorkbookExact(original.securityContext(), selection);
    }

    public static String resourceType(ExchangeResourceType type) {
        return switch (type) {
            case DATA_SOURCE -> "EXCHANGE_DATA_SOURCE";
            case QUERY -> "EXCHANGE_QUERY_VERSION";
            case TEMPLATE -> "EXCHANGE_TEMPLATE";
        };
    }

    public static ExchangeResourceType type(String resourceType) {
        return switch (resourceType) {
            case "EXCHANGE_DATA_SOURCE" -> ExchangeResourceType.DATA_SOURCE;
            case "EXCHANGE_QUERY_VERSION" -> ExchangeResourceType.QUERY;
            case "EXCHANGE_TEMPLATE" -> ExchangeResourceType.TEMPLATE;
            default -> throw new IllegalArgumentException("EXCHANGE_RELEASE_SOURCE_TYPE_INVALID");
        };
    }

    public static PortableAttachment workbookAttachment(ExchangeInstallationService.SourceWorkbook source) {
        var file = source.file();
        return new PortableAttachment("workbook", "SOURCE_WORKBOOK", file.filename(), file.contentType(), file.sizeBytes(), file.checksumSha256());
    }

    private PortableArtifact artifact(ReleaseAccess original, ArtifactKey key, String origin, NativeMetadataSelection selection) {
        Object content;
        String code;
        int ordinal;
        List<ExchangePortableContent.Reference> references;
        List<PortableAttachment> attachments = List.of();
        List<CapabilityRequirement> capabilities = List.of();
        var requirements = new ArrayList<EnvironmentRequirement>();
        if (key.metadataScope().equals("TENANT")) requirements.add(InstallationOwnerResolver.tenantRequirement(key));
        switch (type(key.resourceType())) {
            case DATA_SOURCE -> {
                var source = service.exportDataSourceExact(original.securityContext(), selection);
                content = source;
                code = source.parent().resourceCode();
                ordinal = source.sourceRevision();
                references = List.of();
                String contract = json.canonicalJson(Map.of("databaseType", source.databaseType()));
                requirements.add(new EnvironmentRequirement(configurationKey(key), "EXCHANGE_DATA_SOURCE", contract, json.digest(contract)));
            }
            case QUERY -> {
                var query = service.exportQueryExact(original.securityContext(), selection);
                content = query;
                code = query.parent().resourceCode();
                ordinal = query.sourceRevision();
                references = List.of(query.dataSource());
            }
            case TEMPLATE -> {
                var template = service.exportTemplateExact(original.securityContext(), selection);
                content = template;
                code = template.parent().resourceCode();
                ordinal = template.sourceRevision();
                references = template.query() == null ? List.of() : List.of(template.query());
                if (template.attachmentLogicalKey() != null)
                    attachments = List.of(workbookAttachment(service.exportWorkbookExact(original.securityContext(), selection)));
                if (template.importHandlerCode() != null) {
                    var handler = service.exportHandlerExact(original.securityContext(), selection);
                    capabilities = List.of(new CapabilityRequirement("EXCHANGE_IMPORT_HANDLER", handler.code(), handler.contractVersion(), handler.contractDigest()));
                }
            }
            default -> throw new IllegalArgumentException("EXCHANGE_RELEASE_SOURCE_TYPE_INVALID");
        }
        if (!code.equals(key.resourceCode())) throw new IllegalArgumentException("EXCHANGE_RELEASE_SOURCE_IDENTITY_INVALID");
        var dependencies = references.stream().map(reference -> exportIdentity(original,
                        new ArtifactKey(reference.resourceType(), reference.scope(), original.appCode(), reference.tenantCode(), reference.resourceCode()),
                        origin, reference.revisionNo()).ref()).sorted(ArtifactRef.IDENTITY_COMPARATOR).toList();
        var environments = requirements.stream().sorted(java.util.Comparator.comparing(EnvironmentRequirement::logicalKey)).toList();
        String payload = json.canonicalJson(content);
        String version = Integer.toString(ordinal);
        String digest = json.artifactDigest(key, origin, version, SCHEMA_VERSION, payload, dependencies, environments, capabilities, attachments);
        return new PortableArtifact(new ArtifactRef(key, origin, version, digest), SCHEMA_VERSION, payload, dependencies, environments, capabilities, attachments);
    }

    public String configurationKey(ArtifactKey key) { return "configuration:" + json.digestValue(key); }

    private NativeMetadataOwner sourceOwner(ReleaseAccess original, ArtifactKey key) {
        type(key.resourceType());
        var owner = owners.resolve(original, key);
        if (owner.scope().equals(MetadataScope.GLOBAL)) throw new IllegalArgumentException("EXCHANGE_RELEASE_SOURCE_OWNER_DENIED");
        return owner;
    }

    private static int positiveOrdinal(String value) {
        try {
            int ordinal = Integer.parseInt(value);
            if (ordinal > 0) return ordinal;
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException("EXCHANGE_RELEASE_SOURCE_VERSION_INVALID", failure);
        }
        throw new IllegalArgumentException("EXCHANGE_RELEASE_SOURCE_VERSION_INVALID");
    }
}
