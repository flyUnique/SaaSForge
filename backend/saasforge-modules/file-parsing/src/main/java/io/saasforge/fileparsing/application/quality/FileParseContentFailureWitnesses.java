package io.saasforge.fileparsing.application.quality;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.core.flow.FileParseContentFailureEvidence;
import io.saasforge.fileparsing.core.flow.FileParseContentFailureEvidence.ArtifactReference;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailure;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseUnitInputDigest;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Reloads authoritative artifact metadata; extractor claims cannot supply scope, leases, roles or checksums. */
final class FileParseContentFailureWitnesses {
    private final Supplier<FileParseArtifactRepository> artifacts;
    private final ObjectMapper mapper;
    FileParseContentFailureWitnesses(Supplier<FileParseArtifactRepository> artifacts, ObjectMapper mapper) {
        this.artifacts = Objects.requireNonNull(artifacts);
        this.mapper = Objects.requireNonNull(mapper);
    }

    FileParseUnitFailure capture(FileParseUnitSnapshot root, FileParseUnitSnapshot child, FileParseContentFailureException claim) {
        var metadata = metadata(root.scope());
        var decision = mapper.valueToTree(root.plan().parameters()).path("_fileParseDecision");
        if (!decision.isMissingNode()) verifyInput(root, decision.path("profileContentHash").asText(), metadata);
        if (!new HashSet<>(child.plan().artifactIds()).containsAll(claim.sourceArtifactIds()))
            throw new IllegalArgumentException("content failure source is outside its frozen root");
        var sources = references(root.scope(), child.plan().artifactIds(), metadata);
        var evidence = references(root.scope(), claim.evidenceArtifactIds(), metadata);
        requireAssociations(root.scope(), evidence, Set.copyOf(claim.sourceArtifactIds()), metadata);
        var facts = FileParseContentFailureEvidence.capture(root, child, claim.problems(), sources, evidence, claim.sourceArtifactIds(), mapper);
        return FileParseUnitFailure.content(claim.getMessage(), facts, mapper);
    }

    void verify(FileParseUnitSnapshot root, FileParseUnitSnapshot child) {
        var failure = child.contentFailure();
        if (child.state() != FileParseUnitSnapshot.State.FAILED || child.retryable() || failure == null)
            throw new IllegalArgumentException("content continuation requires a persisted terminal content failure");
        failure.verifyDigest(mapper);
        var facts = failure.evidence();
        facts.requireFor(child, mapper);
        facts.requireRoot(root, mapper, false);
        var metadata = metadata(root.scope());
        for (var reference : facts.sources()) requireUnchanged(root.scope(), reference, metadata);
        for (var reference : facts.evidence()) requireUnchanged(root.scope(), reference, metadata);
        // The claim may concern one page of a multi-page root. Recovered evidence must still refer only to that root.
        requireAssociations(root.scope(), facts.evidence(), Set.copyOf(facts.affectedSourceArtifactIds()), metadata);
    }

    void verifyInput(FileParseUnitSnapshot root, String profileHash) {
        verifyInput(root, profileHash, metadata(root.scope()));
    }
    private void verifyInput(FileParseUnitSnapshot root, String profileHash, Map<Long, FileParseArtifact> metadata) {
        var plan = root.plan();
        var sources = plan.artifactIds().stream().map(id -> new FileParseUnitInputDigest.Source(id,
                requireArtifact(root.scope(), id, metadata).checksumSha256())).toList();
        if (!plan.inputDigest().equals(FileParseUnitInputDigest.compute(plan.profileVersionId(), profileHash,
                plan.processorCode(), plan.processorVersion(), plan.parameters(), sources, mapper)))
            throw new IllegalArgumentException("strategy input sources changed after routing");
    }

    private List<ArtifactReference> references(FileParseExecutionScope scope, List<Long> ids, Map<Long, FileParseArtifact> metadata) {
        return ids.stream().map(id -> {
            var artifact = requireArtifact(scope, id, metadata);
            return new ArtifactReference(id, artifact.artifactRole(), artifact.checksumSha256());
        }).toList();
    }
    private void requireUnchanged(FileParseExecutionScope scope, ArtifactReference reference, Map<Long, FileParseArtifact> metadata) {
        var artifact = requireArtifact(scope, reference.artifactId(), metadata);
        if (artifact.artifactRole() != reference.role() || !artifact.checksumSha256().equals(reference.checksumSha256()))
            throw new IllegalArgumentException("content failure artifact identity changed");
    }
    private void requireAssociations(FileParseExecutionScope scope, List<ArtifactReference> evidence, Set<Long> claimed,
            Map<Long, FileParseArtifact> metadata) {
        if (!associations(scope, evidence, metadata).equals(claimed))
            throw new IllegalArgumentException("content failure evidence is not bound to its claimed sources");
    }
    private Set<Long> associations(FileParseExecutionScope scope, List<ArtifactReference> evidence, Map<Long, FileParseArtifact> metadata) {
        Set<Long> sources = new HashSet<>();
        for (var reference : evidence) {
            var artifact = requireArtifact(scope, reference.artifactId(), metadata);
            if (!artifact.restricted() || !"SYSTEM".equals(artifact.producedByType()) || artifact.stageReceiptId() == null)
                throw new IllegalArgumentException("content failure requires private processor evidence");
            var summary = artifact.safeSummary();
            if (summary.containsKey("sourceArtifactId") == summary.containsKey("sourceArtifactIds"))
                throw new IllegalArgumentException("content failure evidence requires an explicit source association");
            if (summary.containsKey("sourceArtifactId"))
                sources.add(LongValueContract.positiveString(summary.get("sourceArtifactId"), "sourceArtifactId"));
            else {
                Object value = summary.get("sourceArtifactIds");
                if (!(value instanceof List<?> ids) || ids.isEmpty() || ids.size() > 20_000)
                    throw new IllegalArgumentException("content failure source association is invalid");
                for (Object id : ids) sources.add(LongValueContract.positiveString(id, "sourceArtifactId"));
            }
        }
        return Set.copyOf(sources);
    }
    private FileParseArtifact requireArtifact(FileParseExecutionScope scope, Long id, Map<Long, FileParseArtifact> metadata) {
        var artifact = metadata.get(id);
        if (artifact == null || !scope.tenantId().equals(artifact.tenantId()) || !scope.sourceAppId().equals(artifact.sourceAppId())
                || !scope.requestId().equals(artifact.requestId())) throw new IllegalArgumentException("content failure artifact is unavailable in its scope");
        return artifact;
    }
    private Map<Long, FileParseArtifact> metadata(FileParseExecutionScope scope) {
        Map<Long, FileParseArtifact> result = new LinkedHashMap<>();
        for (var artifact : artifacts.get().findByRequestId(scope.tenantId(), scope.sourceAppId(), scope.requestId()))
            if (result.putIfAbsent(artifact.artifactId(), artifact) != null) throw new IllegalArgumentException("duplicate artifact identity");
        return result;
    }
}
