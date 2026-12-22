package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.ReleaseAttachmentContentPort;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.ByteArrayInputStream;
import java.io.InputStream;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class ReleaseBundleService {

    public static final int MAX_UNCOMPRESSED_BYTES = 16 * 1024 * 1024;
    public static final int SCHEMA_VERSION = 2;

    private final Map<String, MetadataContributor> contributors;
    private final MetadataTypeRegistry types;
    private final PortableArtifactJson json;
    private final ReleaseDependencyGraph dependencyGraph;
    private final int maxUncompressedBytes;
    private final ReleaseAttachmentLimits attachmentLimits;
    private final ReleaseAttachmentContentPort attachments;

    public ReleaseBundleService(Collection<? extends MetadataContributor> contributors) {
        this(contributors, new PortableArtifactJson(), new ReleaseDependencyGraph(), MAX_UNCOMPRESSED_BYTES);
    }

    public ReleaseBundleService(
            Collection<? extends MetadataContributor> contributors,
            PortableArtifactJson json,
            ReleaseDependencyGraph dependencyGraph
    ) {
        this(contributors, json, dependencyGraph, MAX_UNCOMPRESSED_BYTES);
    }

    ReleaseBundleService(
            Collection<? extends MetadataContributor> contributors,
            PortableArtifactJson json,
            ReleaseDependencyGraph dependencyGraph,
            int maxUncompressedBytes
    ) {
        this(contributors, json, dependencyGraph, maxUncompressedBytes, ReleaseAttachmentLimits.defaults(),
                ReleaseAttachmentContentPort.unavailable());
    }

    public ReleaseBundleService(Collection<? extends MetadataContributor> contributors, PortableArtifactJson json,
            ReleaseDependencyGraph dependencyGraph, ReleaseAttachmentLimits attachmentLimits, ReleaseAttachmentContentPort attachments) {
        this(contributors, json, dependencyGraph, MAX_UNCOMPRESSED_BYTES, attachmentLimits, attachments);
    }

    public ReleaseBundleService(Collection<? extends MetadataContributor> contributors, PortableArtifactJson json,
            ReleaseDependencyGraph dependencyGraph, int maxUncompressedBytes,
            ReleaseAttachmentLimits attachmentLimits, ReleaseAttachmentContentPort attachments) {
        Objects.requireNonNull(contributors, "contributors must not be null");
        this.json = Objects.requireNonNull(json, "json must not be null");
        this.dependencyGraph = Objects.requireNonNull(dependencyGraph, "dependencyGraph must not be null");
        if (maxUncompressedBytes <= 0 || maxUncompressedBytes > MAX_UNCOMPRESSED_BYTES) {
            throw new IllegalArgumentException("maxUncompressedBytes is out of range");
        }
        this.maxUncompressedBytes = maxUncompressedBytes;
        this.attachmentLimits = Objects.requireNonNull(attachmentLimits, "attachmentLimits must not be null");
        this.attachments = Objects.requireNonNull(attachments, "attachments must not be null");
        Map<String, MetadataContributor> indexed = new HashMap<>();
        for (MetadataContributor contributor : contributors) {
            Objects.requireNonNull(contributor, "contributor must not be null");
            String resourceType = requireText(contributor.resourceType(), "resourceType");
            if (indexed.putIfAbsent(resourceType, contributor) != null) {
                throw new IllegalArgumentException("DUPLICATE_METADATA_CONTRIBUTOR");
            }
        }
        this.contributors = Map.copyOf(indexed);
        this.types = new MetadataTypeRegistry(indexed.values().stream().map(MetadataContributor::descriptor).toList());
        indexed.forEach((type, contributor) -> {
            if (!type.equals(contributor.descriptor().resourceType())) {
                throw new IllegalArgumentException("RELEASE_CONTRIBUTOR_TYPE_MISMATCH");
            }
        });
    }

    public List<io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor> resourceTypes() {
        return types.descriptors();
    }

    public ReleaseBundle freeze(ReleaseAccess access, List<ExportRequest> requests) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("RELEASE_EXPORT_EXTERNAL_CHECK_IN_TRANSACTION");
        }
        Objects.requireNonNull(access, "access must not be null");
        List<ExportRequest> rootsRequested = List.copyOf(Objects.requireNonNull(requests, "requests must not be null"));
        if (rootsRequested.isEmpty()) {
            throw new IllegalArgumentException("RELEASE_ROOTS_EMPTY");
        }
        if (rootsRequested.size() > ReleaseDependencyGraph.MAX_ARTIFACTS) {
            throw new IllegalArgumentException("RELEASE_ARTIFACT_LIMIT_EXCEEDED");
        }

        LinkedHashMap<ArtifactRef, PortableArtifact> artifacts = new LinkedHashMap<>();
        List<ArtifactRef> roots = rootsRequested.stream().map(request -> {
            requireRequestApp(access, request);
            types.require(request.key());
            PortableArtifact artifact = contributor(request.key().resourceType()).export(access, request);
            if (!artifact.ref().key().equals(request.key())
                    || !artifact.ref().originDomain().equals(request.originDomain())) {
                throw new IllegalArgumentException("RELEASE_EXPORT_IDENTITY_MISMATCH");
            }
            addArtifact(artifacts, artifact);
            return artifact.ref();
        }).sorted(ArtifactRef.IDENTITY_COMPARATOR).distinct().toList();

        ArrayDeque<ArtifactRef> pending = new ArrayDeque<>();
        artifacts.values().forEach(artifact -> pending.addAll(artifact.dependencies()));
        while (!pending.isEmpty()) {
            ArtifactRef reference = pending.removeFirst();
            if (artifacts.containsKey(reference)) {
                continue;
            }
            if (artifacts.size() >= ReleaseDependencyGraph.MAX_ARTIFACTS) {
                throw new IllegalArgumentException("RELEASE_ARTIFACT_LIMIT_EXCEEDED");
            }
            requireReferenceApp(access, reference);
            requireSourceTenant(access, reference.key().metadataScope(), reference.key().tenantCode());
            types.require(reference.key());
            PortableArtifact dependency = contributor(reference.key().resourceType())
                    .exportDependency(access, reference);
            if (!dependency.ref().equals(reference)) {
                throw new IllegalArgumentException("RELEASE_EXPORT_IDENTITY_MISMATCH");
            }
            addArtifact(artifacts, dependency);
            pending.addAll(dependency.dependencies());
        }

        Map<ArtifactRef, List<ArtifactRef>> graph = new LinkedHashMap<>();
        artifacts.values().forEach(artifact -> graph.put(artifact.ref(), artifact.dependencies()));
        List<PortableArtifact> ordered = dependencyGraph.layers(graph).stream()
                .flatMap(Collection::stream)
                .map(artifacts::get)
                .toList();
        ordered.forEach(artifact -> {
            if (types.require(artifact.ref().key()).portableSchemaVersion() != artifact.schemaVersion()) {
                throw new IllegalArgumentException("RELEASE_ARTIFACT_SCHEMA_UNSUPPORTED");
            }
        });
        verifyArtifactDigests(ordered);
        attachmentLimits.validateArtifacts(ordered);
        verifySourceFiles(access, ordered);
        List<PortableArtifact> canonicalArtifacts = ordered.stream()
                .sorted(Comparator.comparing(PortableArtifact::ref, ArtifactRef.IDENTITY_COMPARATOR))
                .toList();

        String originBundleKey = json.digestValue(roots);
        Map<String, Object> body = Map.of(
                "schemaVersion", SCHEMA_VERSION,
                "originBundleKey", originBundleKey,
                "roots", roots,
                "artifacts", canonicalArtifacts
        );
        byte[] canonical = json.canonicalJson(body).getBytes(StandardCharsets.UTF_8);
        if (canonical.length > maxUncompressedBytes) {
            throw new IllegalArgumentException("RELEASE_BUNDLE_SIZE_EXCEEDED");
        }
        return new ReleaseBundle(
                SCHEMA_VERSION, originBundleKey, roots, canonicalArtifacts, json.digestValue(body));
    }

    public void verify(ReleaseAccess access, ReleaseBundle bundle) {
        Objects.requireNonNull(access, "access must not be null");
        Objects.requireNonNull(bundle, "bundle must not be null");
        if (bundle.schemaVersion() != SCHEMA_VERSION) {
            throw new IllegalArgumentException("RELEASE_BUNDLE_SCHEMA_UNSUPPORTED");
        }
        Map<ArtifactRef, PortableArtifact> artifacts = bundle.artifacts().stream()
                .collect(Collectors.toMap(
                        PortableArtifact::ref,
                        Function.identity(),
                        (left, right) -> {
                            if (!left.equals(right)) {
                                throw new IllegalArgumentException("RELEASE_VERSION_DIGEST_CONFLICT");
                            }
                            return left;
                        },
                        LinkedHashMap::new));
        Set<ArtifactRef> references = artifacts.keySet();
        if (!references.containsAll(bundle.roots())) {
            throw new IllegalArgumentException("RELEASE_ROOT_NOT_FOUND");
        }
        Map<ArtifactRef, List<ArtifactRef>> graph = artifacts.values().stream()
                .collect(Collectors.toMap(
                        PortableArtifact::ref,
                        PortableArtifact::dependencies,
                        (left, right) -> left,
                        LinkedHashMap::new));
        dependencyGraph.layers(graph);
        Set<ArtifactRef> reachable = new java.util.HashSet<>();
        ArrayDeque<ArtifactRef> pending = new ArrayDeque<>(bundle.roots());
        while (!pending.isEmpty()) {
            ArtifactRef reference = pending.removeFirst();
            if (reachable.add(reference)) pending.addAll(graph.get(reference));
        }
        if (reachable.size() != artifacts.size()) {
            throw new IllegalArgumentException("RELEASE_ARTIFACT_UNREACHABLE");
        }
        artifacts.keySet().forEach(reference -> requireReferenceApp(access, reference));
        artifacts.values().forEach(artifact -> {
            var descriptor = types.require(artifact.ref().key());
            if (descriptor.portableSchemaVersion() != artifact.schemaVersion()) {
                throw new IllegalArgumentException("RELEASE_ARTIFACT_SCHEMA_UNSUPPORTED");
            }
        });
        verifyArtifactDigests(bundle.artifacts());
        attachmentLimits.validateArtifacts(bundle.artifacts());
        Map<String, Object> body = Map.of(
                "schemaVersion", bundle.schemaVersion(),
                "originBundleKey", bundle.originBundleKey(),
                "roots", bundle.roots(),
                "artifacts", bundle.artifacts());
        byte[] canonical = json.canonicalJson(body).getBytes(StandardCharsets.UTF_8);
        if (canonical.length > maxUncompressedBytes) {
            throw new IllegalArgumentException("RELEASE_BUNDLE_SIZE_EXCEEDED");
        }
        if (!json.digestValue(body).equals(bundle.bundleDigest())) {
            throw new IllegalArgumentException("RELEASE_BUNDLE_DIGEST_MISMATCH");
        }
    }

    public void verifySource(ReleaseAccess access, ReleaseBundle bundle) {
        verify(access, bundle);
        bundle.artifacts().forEach(artifact -> requireSourceTenant(access,
                artifact.ref().key().metadataScope(), artifact.ref().key().tenantCode()));
    }

    private void addArtifact(Map<ArtifactRef, PortableArtifact> artifacts, PortableArtifact artifact) {
        Objects.requireNonNull(artifact, "exported artifact must not be null");
        PortableArtifact canonical = new PortableArtifact(
                artifact.ref(),
                artifact.schemaVersion(),
                json.canonicalize(artifact.payloadJson()),
                artifact.dependencies(),
                artifact.environmentRequirements(),
                artifact.capabilities(), artifact.attachments());
        PortableArtifact previous = artifacts.putIfAbsent(canonical.ref(), canonical);
        if (previous != null && !previous.equals(canonical)) {
            throw new IllegalArgumentException("RELEASE_VERSION_DIGEST_CONFLICT");
        }
    }

    private void verifyArtifactDigests(List<PortableArtifact> artifacts) {
        for (PortableArtifact artifact : artifacts) {
            ArtifactRef ref = artifact.ref();
            String calculated = json.artifactDigest(
                    ref.key(),
                    ref.originDomain(),
                    ref.version(),
                    artifact.schemaVersion(),
                    artifact.payloadJson(),
                    artifact.dependencies(),
                    artifact.environmentRequirements(),
                    artifact.capabilities(),
                    artifact.attachments()
            );
            if (!calculated.equals(ref.portableDigest())) {
                throw new IllegalArgumentException("RELEASE_ARTIFACT_DIGEST_MISMATCH");
            }
        }
    }

    private void verifySourceFiles(ReleaseAccess access, List<PortableArtifact> artifacts) {
        for (PortableArtifact artifact : artifacts) {
            for (var attachment : artifact.attachments()) {
                try (var ignored = openSourceAttachment(access, artifact, attachment)) {
                } catch (IOException failure) {
                    throw new IllegalStateException("RELEASE_ATTACHMENT_CONTENT_UNAVAILABLE");
                }
            }
        }
    }

    public int attachmentMaxBytes(PortableArtifact artifact) {
        return attachmentLimits.fileLimit(artifact.ref().key().resourceType());
    }

    /** Reauthorizes the exact frozen source before each transfer attempt; never follows a source URL. */
    public InputStream openSourceAttachment(ReleaseAccess access, PortableArtifact artifact, PortableAttachment attachment) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("RELEASE_EXPORT_EXTERNAL_CHECK_IN_TRANSACTION");
        }
        requireReferenceApp(access, artifact.ref());
        requireSourceTenant(access, artifact.ref().key().metadataScope(), artifact.ref().key().tenantCode());
        types.require(artifact.ref().key());
        if (!artifact.attachments().contains(attachment)) {
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_NOT_DECLARED");
        }
        attachmentLimits.validateArtifacts(List.of(artifact));
        requireSourceAttachmentUnchanged(access, artifact, attachment);
        byte[] bytes;
        try (var input = attachments.openSource(access, artifact.ref(), attachment, attachmentMaxBytes(artifact))) {
            bytes = ReleaseAttachmentStreams.readExact(input, attachment, attachmentMaxBytes(artifact));
        } catch (IOException failure) {
            throw new IllegalStateException("RELEASE_ATTACHMENT_CONTENT_UNAVAILABLE");
        }
        requireSourceAttachmentUnchanged(access, artifact, attachment);
        return new ByteArrayInputStream(bytes);
    }

    private void requireSourceAttachmentUnchanged(ReleaseAccess access, PortableArtifact artifact, PortableAttachment attachment) {
        if (!attachment.equals(attachments.describeSource(access, artifact.ref(), attachment.logicalKey()))) {
            throw new IllegalArgumentException("RELEASE_ATTACHMENT_SOURCE_CHANGED");
        }
    }

    private MetadataContributor contributor(String resourceType) {
        MetadataContributor contributor = contributors.get(resourceType);
        if (contributor == null) {
            throw new IllegalArgumentException("UNSUPPORTED_DEPENDENCY_TYPE");
        }
        return contributor;
    }

    private static void requireRequestApp(ReleaseAccess access, ExportRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        requireKeyApp(access, request.key().metadataScope(), request.key().appCode());
        requireSourceTenant(access, request.key().metadataScope(), request.key().tenantCode());
    }

    private static void requireSourceTenant(ReleaseAccess access, String scope, String tenantCode) {
        if ("TENANT".equals(scope)
                && !tenantCode.equals(access.securityContext().tenantContext().tenantCode())) {
            throw new IllegalArgumentException("RELEASE_TENANT_SCOPE_MISMATCH");
        }
    }

    private static void requireReferenceApp(ReleaseAccess access, ArtifactRef reference) {
        requireKeyApp(access, reference.key().metadataScope(), reference.key().appCode());
    }

    private static void requireKeyApp(ReleaseAccess access, String metadataScope, String appCode) {
        if (!"GLOBAL".equals(metadataScope) && !access.appCode().equals(appCode)) {
            throw new IllegalArgumentException("RELEASE_APP_SCOPE_MISMATCH");
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}
