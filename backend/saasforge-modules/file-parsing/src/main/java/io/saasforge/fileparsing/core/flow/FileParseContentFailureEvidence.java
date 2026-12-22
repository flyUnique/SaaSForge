package io.saasforge.fileparsing.core.flow;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.quality.FileParseContentProblem;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Immutable technical failure witness. All identities come from the actual persisted leases. */
public record FileParseContentFailureEvidence(String version, Binding binding, UnitIdentity root, UnitIdentity child,
        List<FileParseContentProblem> problems, List<ArtifactReference> sources, List<ArtifactReference> evidence,
        List<Long> affectedSourceArtifactIds) {
    public static final int MAXIMUM_BYTES = 64 * 1024;
    private static final Set<FileParseArtifactRole> SOURCE_ROLES = Set.of(FileParseArtifactRole.INPUT,
            FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.NATIVE_TEXT);
    private static final Set<FileParseArtifactRole> EVIDENCE_ROLES = Set.of(FileParseArtifactRole.OCR_RAW,
            FileParseArtifactRole.AI_RAW, FileParseArtifactRole.EVIDENCE, FileParseArtifactRole.EXTRACTED_JSON);

    public FileParseContentFailureEvidence {
        if (!"1".equals(version) || binding == null || root == null || child == null
                || problems == null || problems.isEmpty() || problems.size() > 128
                || root.parentAttempt() != null || child.parentAttempt() == null
                || child.parentAttempt() != root.attempt() || child.generation() != root.generation()
                || root.unitId().equals(child.unitId()) || root.unitCode().equals(child.unitCode())) {
            throw new IllegalArgumentException("content failure requires its exact root and child lease facts");
        }
        problems = List.copyOf(problems);
        sources = references(sources, SOURCE_ROLES);
        evidence = references(evidence, EVIDENCE_ROLES);
        if (affectedSourceArtifactIds == null || affectedSourceArtifactIds.isEmpty()
                || affectedSourceArtifactIds.stream().anyMatch(id -> id == null || id < 1)
                || affectedSourceArtifactIds.stream().distinct().count() != affectedSourceArtifactIds.size()
                || !sources.stream().map(ArtifactReference::artifactId).toList().containsAll(affectedSourceArtifactIds))
            throw new IllegalArgumentException("content failure affected sources must belong to its frozen source set");
        affectedSourceArtifactIds = List.copyOf(affectedSourceArtifactIds);
    }

    public record Binding(FileParseExecutionScope scope, Long groupId, Long profileVersionId, String handlerCode, String inputDigest) {
        public Binding {
            if (scope == null || groupId == null || groupId < 1 || profileVersionId == null || profileVersionId < 1
                    || handlerCode == null || handlerCode.isBlank() || handlerCode.length() > 128
                    || !handlerCode.equals(handlerCode.trim()) || handlerCode.chars().anyMatch(Character::isISOControl)
                    || !sha(inputDigest)) throw new IllegalArgumentException("content failure binding is invalid");
        }
    }
    public record UnitIdentity(Long unitId, String unitCode, String planDigest, long generation, int attempt, Integer parentAttempt) {
        public UnitIdentity {
            if (unitId == null || unitId < 1 || unitCode == null || !unitCode.matches("[A-Za-z0-9_.:-]{1,160}")
                    || !sha(planDigest) || generation < 0 || attempt < 1 || parentAttempt != null && parentAttempt < 1)
                throw new IllegalArgumentException("content failure lease identity is invalid");
        }
    }
    public record ArtifactReference(Long artifactId, FileParseArtifactRole role, String checksumSha256) {
        public ArtifactReference {
            if (artifactId == null || artifactId < 1 || role == null || !sha(checksumSha256))
                throw new IllegalArgumentException("content failure artifact identity is invalid");
        }
    }

    public static FileParseContentFailureEvidence capture(FileParseUnitSnapshot root, FileParseUnitSnapshot child,
            List<FileParseContentProblem> problems, List<ArtifactReference> sources, List<ArtifactReference> evidence,
            List<Long> affectedSourceArtifactIds, ObjectMapper mapper) {
        if (root == null || child == null || root.plan().kind() != FileParseUnitKind.ROOT
                || root.state() != FileParseUnitSnapshot.State.RUNNING || child.state() != FileParseUnitSnapshot.State.RUNNING
                || !root.scope().equals(child.scope())
                || child.plan().derivedInputBinding() == null && !root.plan().artifactIds().equals(child.plan().artifactIds())
                || !root.plan().groupId().equals(child.plan().groupId()) || !root.plan().profileVersionId().equals(child.plan().profileVersionId())
                || !root.plan().businessHandlerCode().equals(child.plan().businessHandlerCode())
                || child.plan().derivedInputBinding() == null && !root.plan().inputDigest().equals(child.plan().inputDigest())
                || !root.plan().unitCode().equals(child.plan().parentUnitCode())) throw new IllegalArgumentException("content failure leases changed their binding");
        var plan = child.plan();
        var result = new FileParseContentFailureEvidence("1", new Binding(root.scope(), plan.groupId(), plan.profileVersionId(),
                plan.businessHandlerCode(), plan.inputDigest()), identity(root, mapper), identity(child, mapper), problems, sources, evidence, affectedSourceArtifactIds);
        result.requireFor(child, mapper);
        return result;
    }

    public Set<FileParseContentFailureReason> reasons() {
        return problems.stream().map(FileParseContentProblem::reason).collect(Collectors.toUnmodifiableSet());
    }

    public void requireFor(FileParseUnitSnapshot unit, ObjectMapper mapper) {
        if (unit == null || unit.plan().kind() != FileParseUnitKind.STRATEGY || !binding.scope().equals(unit.scope())
                || !child.equals(identity(unit, mapper)) || !root.unitCode().equals(unit.plan().parentUnitCode())
                || !binding.groupId().equals(unit.plan().groupId()) || !binding.profileVersionId().equals(unit.plan().profileVersionId())
                || !binding.handlerCode().equals(unit.plan().businessHandlerCode()) || !binding.inputDigest().equals(unit.plan().inputDigest())
                || !sources.stream().map(ArtifactReference::artifactId).toList().equals(unit.plan().artifactIds())) {
            throw new IllegalArgumentException("content failure does not belong to the exact child plan and lease");
        }
        requireBounded(mapper);
    }

    public void requireRoot(FileParseUnitSnapshot unit, ObjectMapper mapper, boolean activeCapture) {
        if (unit == null || unit.plan().kind() != FileParseUnitKind.ROOT || !binding.scope().equals(unit.scope())
                || !root.unitId().equals(unit.unitId()) || !root.unitCode().equals(unit.plan().unitCode())
                || !root.planDigest().equals(CanonicalJson.sha256Hex(mapper.valueToTree(unit.plan())))
                || !binding.groupId().equals(unit.plan().groupId()) || !binding.profileVersionId().equals(unit.plan().profileVersionId())
                || !binding.handlerCode().equals(unit.plan().businessHandlerCode())
                || activeCapture && (unit.state() != FileParseUnitSnapshot.State.RUNNING || root.generation() != unit.generation()
                        || root.attempt() != unit.attempt())) throw new IllegalArgumentException("content failure root source changed");
    }

    public void requireBounded(ObjectMapper mapper) {
        var node = mapper.valueToTree(this);
        QualityJsonBounds.requireBounded(node, 12, 20_000, MAXIMUM_BYTES);
        if (CanonicalJson.toCanonicalString(node).getBytes(StandardCharsets.UTF_8).length > MAXIMUM_BYTES)
            throw new IllegalArgumentException("content failure evidence exceeds its byte budget");
    }

    private static UnitIdentity identity(FileParseUnitSnapshot unit, ObjectMapper mapper) {
        return new UnitIdentity(unit.unitId(), unit.plan().unitCode(), CanonicalJson.sha256Hex(mapper.valueToTree(unit.plan())),
                unit.generation(), unit.attempt(), unit.parentAttempt());
    }
    private static List<ArtifactReference> references(List<ArtifactReference> values, Set<FileParseArtifactRole> allowed) {
        if (values == null || values.isEmpty() || values.size() > 20_000 || values.stream().anyMatch(Objects::isNull)
                || values.stream().anyMatch(value -> !allowed.contains(value.role()))
                || values.stream().map(ArtifactReference::artifactId).distinct().count() != values.size())
            throw new IllegalArgumentException("content failure artifact references are invalid");
        return List.copyOf(values);
    }
    private static boolean sha(String value) { return value != null && value.matches("[0-9a-f]{64}"); }
}
